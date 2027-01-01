package io.github.yukonga.kanvassvg

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Drives the declarative timeline and pointer interaction of one [ParsedSvgDocument].
 *
 * The controller is a plain state machine with explicit time input: call [advance] once per frame with a monotonic
 * frame time, forward pointer input in CSS layout coordinates, and render with [renderOptions]. It keeps
 * two clocks: the document timeline (SMIL and CSS animations, controlled by [play], [pause], [seekTo], and [speed])
 * and an interaction clock that always advances, so CSS transitions finish while the timeline is paused.
 *
 * Public timeline properties ([currentTimeMillis], [isPlaying], [speed], [loop], [revision]) are backed by
 * Compose snapshot state so UI controls and [AnimatedSvgPainter] observe updates without polling.
 *
 * Not thread-safe; use it from one thread, such as the Compose UI thread.
 */
@Stable
public class SvgAnimationController(
    public val document: ParsedSvgDocument,
    autoPlay: Boolean = true,
) {
    /** Current document timeline position in milliseconds. */
    public var currentTimeMillis: Long by mutableLongStateOf(0L)
        private set

    private var playingState by mutableStateOf(autoPlay)

    /** True while [advance] moves the document timeline forward. */
    public var isPlaying: Boolean
        get() = playingState || (pendingTimelineChange && !userPaused && timelineActive())
        private set(value) { playingState = value }

    private var speedState: Float by mutableFloatStateOf(1f)

    /** Timeline speed multiplier. Zero freezes the timeline without pausing; must be finite and non-negative. */
    public var speed: Float
        get() = speedState
        set(value) {
            require(value.isFinite() && value >= 0f) { "speed must be finite and non-negative: $value" }
            if (speedState != value) {
                speedState = value
                changed(stateChanged = false)
            }
        }

    private var loopState: Boolean by mutableStateOf(false)

    /** Restarts a finite timeline from zero after it reaches [document]'s end. */
    public var loop: Boolean
        get() = loopState
        set(value) {
            if (loopState != value) {
                loopState = value
                changed(stateChanged = false)
            }
        }

    /** Increases whenever rendering may change, so UI layers can invalidate a frame. */
    public var revision: Long by mutableLongStateOf(0L)
        private set

    internal var frameDriverOwner: Any? by mutableStateOf(null)

    private val listenedSmilEvents: Set<String> by lazy {
        buildSet {
            for (spec in document.svgDocument.smilPlan.specs) {
                for (ts in spec.beginSpecs) if (ts is SmilTimeSpec.Event) add(ts.eventName)
                for (ts in spec.endSpecs) if (ts is SmilTimeSpec.Event) add(ts.eventName)
            }
        }
    }

    private var userPaused: Boolean = !autoPlay
    private var lastFrameNanos: Long? = null
    private var wallMillis = 0L
    private var wallNanosRemainder = 0L
    private var timelineRemainderMillis = 0.0
    private var hovered: List<SvgNode> = emptyList()
    private var active: List<SvgNode> = emptyList()
    private var pressedChain: List<SvgNode> = emptyList()
    private var events: List<SmilEventTrigger> = emptyList()
    private var pointerChanges: List<SvgPointerChange> = emptyList()
    private class PainterTimeline(val options: SvgRenderOptions, var endMillis: Long?, var dynamicReferences: Boolean = false) {
        var owners = 0
        var clocks: CssAnimationClocks? = null
        var transitions: List<CssTransitionRecord> = emptyList()
        var referenceChangeEndMillis = 0L
        var sheets: Map<String, String?> = emptyMap()
        var awaitingKeyframes = false
        // Time advancement reuses the last accepted CSS, never a fresh caller callback.
        val samplingOptions = if (options.styleSheetLoader == null) options else options.newBuilder().apply {
            styleSheetLoader = SvgStyleSheetLoader { sheets[it] }
        }.build()

        fun apply(sample: CssAnimationSample) {
            clocks = sample.clocks
            sheets = sample.loadedSheets
            awaitingKeyframes = sample.awaitingKeyframes
            dynamicReferences = sample.dynamicReferences
            referenceChangeEndMillis = sample.referenceChangeEndMillis
            endMillis = sample.endMillis
        }

        fun advanceTransitions(now: Long): Boolean {
            if (transitions.isEmpty()) return false
            if (transitions.any { it.endMillis <= now }) transitions = transitions.filter { it.endMillis > now }
            return true
        }
    }

    private val painters = ArrayList<PainterTimeline>()
    private val unbound = PainterTimeline(SvgRenderOptions.Default, document.cssDurationMillis, document.dynamicCssReferences)
    // Retain only the current direct input context, until the next context or a matching attachment.
    private var inputTimeline: PainterTimeline? = null
    private var smilEnd = smilActiveUntilMillis(document.svgDocument.smilPlan, events)
    private var timelineEnd = combinedAnimationEnd(smilEnd, unbound.endMillis)
    // A draw may discover different external CSS. Publish its bounds outside the draw snapshot.
    private val timelineChanges = MutableStateFlow(0L)
    private var publishedChange by mutableLongStateOf(0L)
    private val pendingTimelineChange: Boolean get() = timelineChanges.value != publishedChange
    private var snapshot: SvgInteractionState? = null

    init {
        if (unbound.dynamicReferences) refreshReferences(0L)
    }

    private fun hasTransitions(): Boolean = if (painters.isEmpty()) {
        (inputTimeline ?: unbound).transitions.isNotEmpty()
    } else painters.any { it.transitions.isNotEmpty() }

    /** The interaction snapshot to pass in [SvgRenderOptions.Builder.interactionState]. */
    public val interactionState: SvgInteractionState
        get() = snapshot ?: SvgInteractionState(
            hovered.toSet(), active.toSet(), events, (inputTimeline ?: unbound).transitions, wallMillis, (inputTimeline ?: unbound).clocks,
            pointerChanges = pointerChanges,
        ).also { snapshot = it }

    /** Returns [base] with this controller's timeline position and interaction state applied. */
    public fun renderOptions(base: SvgRenderOptions = SvgRenderOptions.Default): SvgRenderOptions =
        frameOptions(base, null)

    internal fun frameOptions(
        base: SvgRenderOptions, sample: CssAnimationSample?, loader: SvgStyleSheetLoader? = base.styleSheetLoader,
    ): SvgRenderOptions {
        val key = timelineOptions(base)
        val timeline = if (key === SvgRenderOptions.Default) unbound else painterForKey(key) ?: inputTimeline?.takeIf { it.options == key }
        val clocks = if (sample == null) timeline?.clocks else null
        return base.newBuilder().apply {
            sampleTimeMillis = currentTimeMillis
            styleSheetLoader = loader
            interactionState = this@SvgAnimationController.interactionState.withCss(clocks, sample, timeline?.transitions.orEmpty())
            if (sample != null) displayListCachePolicy = SvgDisplayListCachePolicy.Disabled
        }.build()
    }

    /**
     * True while another frame can change rendering: a playing timeline that has not ended,
     * or a running CSS transition. When false, the UI can stop requesting frames until the next input.
     */
    public val needsFrames: Boolean
        get() {
            // Subscribe Compose snapshot observers (e.g. derivedStateOf) to transition and event changes.
            @Suppress("UNUSED_EXPRESSION")
            revision
            @Suppress("UNUSED_EXPRESSION")
            publishedChange
            return hasTransitions() || isPlaying && speed > 0f && timelineActive()
        }

    /** Starts or resumes the document timeline. */
    public fun play() {
        publishTimelineChange()
        userPaused = false
        if (isPlaying) return
        var stateChanged = false
        if (!loop && timelineEnd?.let { currentTimeMillis >= it } == true) {
            currentTimeMillis = 0L
            if (pointerChanges.isNotEmpty()) {
                recordPointerChange(0L)
                stateChanged = true
            }
            if (events.isNotEmpty()) {
                replaceEvents(emptyList())
                stateChanged = true
            }
        }
        isPlaying = true
        if (!hasTransitions()) lastFrameNanos = null
        timelineRemainderMillis = 0.0
        changed(stateChanged = stateChanged)
    }

    /** Pauses the document timeline. CSS transitions keep running on the interaction clock. */
    public fun pause() {
        publishTimelineChange()
        userPaused = true
        if (!isPlaying) return
        isPlaying = false
        if (!hasTransitions()) lastFrameNanos = null
        timelineRemainderMillis = 0.0
        changed(stateChanged = false)
    }

    /**
     * Clears the recorded frame timestamp so the next [advance] call anchors the frame clock
     * instead of adding elapsed idle time. Call this when restarting a frame loop after stopping
     * while [needsFrames] was false.
     */
    public fun resetFrameClock() {
        lastFrameNanos = null
        wallNanosRemainder = 0L
        timelineRemainderMillis = 0.0
    }

    /** Moves the document timeline to [timeMillis]. Seeking discards past event triggers after the new time. */
    public fun seekTo(timeMillis: Long) {
        require(timeMillis >= 0L) { "timeMillis must be non-negative: $timeMillis" }
        val seconds = timeMillis / 1000.0
        val discard = events.any { it.timestampSeconds > seconds }
        if (discard && !replaceEvents(events.filter { it.timestampSeconds <= seconds })) return
        currentTimeMillis = timeMillis
        val rewind = pointerChanges.lastOrNull()?.let { it.timeMillis > timeMillis } == true
        if (rewind) recordPointerChange(timeMillis)
        if (discard || rewind) snapshot = null
        refreshReferences(timeMillis)
        syncPlayback()
        timelineRemainderMillis = 0.0
        changed(stateChanged = false)
    }

    /**
     * Advances both clocks to [frameTimeNanos], a monotonic frame timestamp such as Compose's `withFrameNanos`.
     * The first call after construction, [play], [pause], or [resetFrameClock] only records the timestamp.
     */
    public fun advance(frameTimeNanos: Long) {
        publishTimelineChange()
        val previous = lastFrameNanos
        lastFrameNanos = frameTimeNanos
        if (previous == null || frameTimeNanos <= previous) return
        val deltaNanos = frameTimeNanos - previous
        val totalWallNanos = wallNanosRemainder + deltaNanos
        wallMillis = addSaturatingMillis(wallMillis, totalWallNanos / 1_000_000L)
        wallNanosRemainder = totalWallNanos % 1_000_000L
        // All mounted styles sample the same wall clock, but each has its own transition origin.
        var stateChanged = unbound.advanceTransitions(wallMillis)
        if (inputTimeline?.advanceTransitions(wallMillis) == true) stateChanged = true
        for (painter in painters) {
            if (painter !== unbound && painter.advanceTransitions(wallMillis)) stateChanged = true
        }
        if (isPlaying && speed > 0f && (timelineEnd != 0L || document.svgDocument.smilPlan.isAnimated)) {
            val scaledDelta = (deltaNanos / 1_000_000.0) * speed.toDouble()
            if (scaledDelta.isFinite() && scaledDelta > 0.0) {
                timelineRemainderMillis += scaledDelta
                val stepMillis = if (timelineRemainderMillis >= MAX_TIMELINE_MILLIS.toDouble()) {
                    timelineRemainderMillis = 0.0
                    MAX_TIMELINE_MILLIS
                } else {
                    val whole = timelineRemainderMillis.toLong()
                    timelineRemainderMillis -= whole
                    whole
                }
                if (stepMillis > 0L) {
                    var next = addSaturatingMillis(currentTimeMillis, stepMillis)
                    // A terminal sample may freeze a different paint server. Resolve its dependencies
                    // before deciding to stop or wrap, even if frames were skipped between samples.
                    val priorEnd = timelineEnd
                    if (painters.isEmpty() || priorEnd != null && next >= priorEnd ||
                        smilEnd?.let { currentTimeMillis < it && next >= it } == true ||
                        painters.any { currentTimeMillis < it.referenceChangeEndMillis && next >= it.referenceChangeEndMillis }
                    ) refreshReferences(if (priorEnd == null) next else minOf(next, priorEnd))
                    val end = timelineEnd
                    if (end != null && end > 0L && next >= end) {
                        if (loop) {
                            next %= end
                            if (pointerChanges.isNotEmpty()) {
                                recordPointerChange(0L)
                                stateChanged = true
                            }
                            if (events.isNotEmpty()) {
                                replaceEvents(emptyList())
                                stateChanged = true
                            }
                        } else {
                            // Removing a longer painter or shortening CSS must not rewind the document.
                            next = maxOf(currentTimeMillis, end)
                            isPlaying = false
                            timelineRemainderMillis = 0.0
                        }
                    }
                    currentTimeMillis = next
                }
            }
        }
        changed(stateChanged)
    }

    private fun acceptsPointer(options: SvgRenderOptions): Boolean =
        document.input == SvgInput.Default &&
            (document.isInteractive || options.mayChangeSvgSelectors())

    /** Updates hover state for a pointer at ([x], [y]) in CSS layout coordinates of a render using [options]. */
    public fun pointerMove(x: Float, y: Float, options: SvgRenderOptions = SvgRenderOptions.Default) {
        if (!acceptsPointer(options)) return
        val loader = pointerLoader(options)
        val chain = hitChain(x, y, options, loader)
        if (chain.firstOrNull() === hovered.firstOrNull()) return
        updateState(options, loader) {
            emit("mouseout", hovered)
            hovered = chain
            emit("mouseover", chain)
        }
    }

    /** Presses the pointer at ([x], [y]), activating `:active` and SMIL `mousedown` timing. */
    public fun pointerDown(x: Float, y: Float, options: SvgRenderOptions = SvgRenderOptions.Default) {
        if (!acceptsPointer(options)) return
        val loader = pointerLoader(options)
        val chain = hitChain(x, y, options, loader)
        updateState(options, loader) {
            if (chain.firstOrNull() !== hovered.firstOrNull()) {
                emit("mouseout", hovered)
                hovered = chain
                emit("mouseover", chain)
            }
            active = chain
            pressedChain = chain
            emit("mousedown", chain)
        }
    }

    /** Releases the pointer at ([x], [y]). A release sharing an ancestor with the press target fires SMIL `click` timing. */
    public fun pointerUp(x: Float, y: Float, options: SvgRenderOptions = SvgRenderOptions.Default) {
        if (!acceptsPointer(options)) return
        val loader = pointerLoader(options)
        val chain = hitChain(x, y, options, loader)
        updateState(options, loader) {
            if (chain.firstOrNull() !== hovered.firstOrNull()) {
                emit("mouseout", hovered)
                hovered = chain
                emit("mouseover", chain)
            }
            emit("mouseup", chain)
            if (pressedChain.isNotEmpty() && chain.isNotEmpty()) {
                // DOM UI Events: click dispatches on the lowest common ancestor of mousedown and mouseup targets.
                val pressedSet = pressedChain.toSet()
                val lcaIndex = chain.indexOfFirst { it in pressedSet }
                if (lcaIndex >= 0) emit("click", chain.subList(lcaIndex, chain.size))
            }
            active = emptyList()
            pressedChain = emptyList()
        }
    }

    /** Clears hover and press state when the pointer leaves the rendered area. */
    public fun pointerExit(options: SvgRenderOptions = SvgRenderOptions.Default) {
        if (hovered.isEmpty() && active.isEmpty() && pressedChain.isEmpty()) return
        updateState(options) {
            emit("mouseout", hovered)
            hovered = emptyList()
            active = emptyList()
            pressedChain = emptyList()
        }
    }

    // Hit testing and the before/after styles must see the same sheets, including failed loads.
    private fun pointerLoader(options: SvgRenderOptions): SvgStyleSheetLoader? {
        val loader = options.styleSheetLoader ?: return null
        val sheets = SvgStyleSheets(emptyList(), loader::load, null, document.maxBytes)
        return SvgStyleSheetLoader { href ->
            var content: String? = null
            sheets.newPass()?.read(href, null) { css, _ -> content = css }
            content
        }
    }

    private fun hitChain(x: Float, y: Float, options: SvgRenderOptions, loader: SvgStyleSheetLoader?): List<SvgNode> =
        document.hitTestResult(x, y, frameOptions(options, null, loader)).getOrNull()?.chain.orEmpty()

    private inner class PointerUpdate {
        var hovered = this@SvgAnimationController.hovered
        var active = this@SvgAnimationController.active
        var pressedChain = this@SvgAnimationController.pressedChain
        var events = this@SvgAnimationController.events

        fun emit(name: String, chain: List<SvgNode>) {
            if (chain.isEmpty() || name !in listenedSmilEvents) return
            val time = currentTimeMillis / 1000.0
            // DOM events bubble, so each ancestor with an id is an event base (SMIL 3 §5.4.4).
            val added = chain.map { node -> SmilEventTrigger(node["id"] ?: node["xml:id"], node, name, time) }
            events = (events + added).takeLast(MAX_EVENT_TRIGGERS)
        }
    }

    private fun replaceEvents(next: List<SmilEventTrigger>): Boolean {
        // Test the complete prospective schedule before publishing any part of this pointer action.
        val end = try {
            smilActiveUntilMillis(document.svgDocument.smilPlan, next)
        } catch (_: IllegalArgumentException) {
            return false
        }
        events = next
        smilEnd = end
        updateTimelineEnd()
        return true
    }

    private fun recordPointerChange(timeMillis: Long) {
        // Coalesce changes at the same document time (including input while paused). Rewinding
        // discards the abandoned future but preserves the live pointer at the destination.
        val keep = pointerChanges.indexOfLast { it.timeMillis < timeMillis } + 1
        val prior = pointerChanges.getOrNull(keep - 1)
        val hover = hovered.toSet()
        val press = active.toSet()
        if (prior?.hovered.orEmpty() == hover && prior?.active.orEmpty() == press) {
            if (keep < pointerChanges.size) pointerChanges = pointerChanges.take(keep)
            return
        }
        pointerChanges = buildList {
            for (i in maxOf(0, keep - MAX_EVENT_TRIGGERS + 1) until keep) add(pointerChanges[i])
            add(SvgPointerChange(timeMillis, hover, press))
        }
    }

    private inline fun updateState(
        options: SvgRenderOptions, loader: SvgStyleSheetLoader? = options.styleSheetLoader, change: PointerUpdate.() -> Unit,
    ) {
        val before = interactionState
        val next = PointerUpdate().apply(change)
        if (next.events !== events && !replaceEvents(next.events)) return
        hovered = next.hovered
        active = next.active
        pressedChain = next.pressedChain
        if (document.svgDocument.smilPlan.isAnimated) recordPointerChange(currentTimeMillis)
        val after = SvgInteractionState(hovered.toSet(), active.toSet(), events, emptyList(), wallMillis, pointerChanges = pointerChanges)
        val key = timelineOptions(options)
        val target = painterForKey(key)
        val primary = when {
            target != null -> target
            key === SvgRenderOptions.Default -> unbound
            else -> inputTimeline?.takeIf { it.options == key } ?: PainterTimeline(key, 0L)
        }
        inputTimeline = primary.takeIf { it !== unbound && target == null }
        updateCss(primary, options, before, after, loader)
        for (painter in painters) {
            if (painter === target) continue
            val otherLoader = if (painter.options.styleSheetLoader === options.styleSheetLoader) loader else painter.options.styleSheetLoader
            updateCss(painter, painter.options, before, after, otherLoader)
        }
        if (primary !== unbound && unbound.owners == 0 && document.isInteractive) {
            updateCss(unbound, SvgRenderOptions.Default, before, after)
        }
        snapshot = null
        if (document.svgDocument.smilPlan.isAnimated) refreshReferences(currentTimeMillis)
        updateTimelineEnd()
        resumeIfActive()
        changed(stateChanged = true)
    }

    private fun updateCss(
        timeline: PainterTimeline, options: SvgRenderOptions, before: SvgInteractionState,
        after: SvgInteractionState, loader: SvgStyleSheetLoader? = options.styleSheetLoader,
    ) {
        val stripped = before.withCss(timeline.clocks, records = emptyList())
        try {
            val styles = SvgInteractionStyles(document, options, currentTimeMillis, stripped, loader)
            val existing = timeline.clocks ?: CssAnimationSample(null, currentTimeMillis).also { it.resolve(styles.current) }.clocks
            val sample = CssAnimationSample(existing, currentTimeMillis)
            val current = styles.styles(after.withCss(null, sample))
            sample.resolve(current)
            timeline.transitions = startCssTransitions(
                document.svgDocument.root, styles.current::resolve, current::resolve, timeline.transitions, wallMillis,
                styles.viewport, options.darkMode,
            )
            timeline.apply(sample)
        } catch (_: IllegalArgumentException) {
            // A rejected style sample cannot replace the last valid timing information.
            return
        }
    }

    private fun painterForKey(key: SvgRenderOptions): PainterTimeline? = painters.firstOrNull { it.options == key }

    // Do not retain image/font callbacks or caller interaction snapshots for clock bookkeeping.
    private fun timelineOptions(options: SvgRenderOptions): SvgRenderOptions = when {
        document.input == SvgInput.Readme || !options.mayChangeSvgSelectors() &&
            options.currentColor == SvgRenderOptions.Default.currentColor && options.defaultFontFamily == null -> SvgRenderOptions.Default
        options.imageResolver == null && options.fontResolver == null && options.interactionState == null &&
            options.sampleTimeMillis == 0L && options.maxRasterSide == SvgRenderOptions.DEFAULT_MAX_RASTER_SIDE &&
            options.maxRasterScale == SvgRenderOptions.DEFAULT_MAX_RASTER_SCALE && !options.softwareFiltering &&
            options.displayListCachePolicy == SvgDisplayListCachePolicy.Auto -> options
        else -> options.newBuilder().apply {
            imageResolver = null
            fontResolver = null
            interactionState = null
            sampleTimeMillis = 0L
            maxRasterSide = SvgRenderOptions.DEFAULT_MAX_RASTER_SIDE
            maxRasterScale = SvgRenderOptions.DEFAULT_MAX_RASTER_SCALE
            softwareFiltering = false
            displayListCachePolicy = SvgDisplayListCachePolicy.Auto
        }.build()
    }

    internal fun attachPainter(options: SvgRenderOptions): () -> Unit {
        val key = timelineOptions(options)
        val timeline = if (key === SvgRenderOptions.Default) unbound else painterForKey(key)
            ?: inputTimeline?.takeIf { it.options == key }
            ?: PainterTimeline(key, 0L).also { added ->
                val sample = CssAnimationSample(null, currentTimeMillis)
                try {
                    sample.resolve(SvgInteractionStyles(document, key, currentTimeMillis, interactionState.withCss(null, sample, emptyList())).current)
                    added.apply(sample)
                } catch (_: IllegalArgumentException) {
                    // A rejected initial style sample contributes no CSS frame requests.
                    return@also
                }
            }
        if (timeline.owners++ == 0) {
            val previous = hasTransitions()
            if (timeline === inputTimeline) {
                inputTimeline = null
                snapshot = null
            }
            painters.add(timeline)
            if (timeline !== unbound && document.svgDocument.smilPlan.isAnimated) refreshReferences(timeline, currentTimeMillis)
            painterTimelineChanged(previous)
        }
        return {
            if (--timeline.owners == 0) {
                val previous = hasTransitions()
                painters.remove(timeline)
                painterTimelineChanged(previous)
            }
        }
    }

    private fun refreshReferences(timeMillis: Long) {
        var changed = false
        if (painters.isEmpty()) {
            changed = refreshReferences(inputTimeline ?: unbound, timeMillis)
        } else for (timeline in painters) {
            if (refreshReferences(timeline, timeMillis)) changed = true
        }
        if (changed) updateTimelineEnd()
    }

    private fun refreshReferences(timeline: PainterTimeline, timeMillis: Long): Boolean {
        if (!timeline.dynamicReferences) return false
        val sample = CssAnimationSample(timeline.clocks, timeMillis, rebind = timeline.awaitingKeyframes)
        val state = interactionState.withCss(null, records = timeline.transitions)
        if (!sampleSvgCssTimeline(document, timeline.samplingOptions, timeMillis, state, sample)) return false
        val previous = timeline.endMillis
        timeline.apply(sample)
        if (timeline === (inputTimeline ?: unbound)) snapshot = null
        return previous != timeline.endMillis
    }

    internal fun drawSample(options: SvgRenderOptions): CssAnimationSample? {
        if (document.input == SvgInput.Readme) return null
        val painter = painterForKey(timelineOptions(options)) ?: return null
        if (options.styleSheetLoader == null && !painter.dynamicReferences) return null
        return CssAnimationSample(painter.clocks, currentTimeMillis, rebind = painter.awaitingKeyframes, previousSheets = painter.sheets)
    }

    internal fun acceptDrawSample(options: SvgRenderOptions, sample: CssAnimationSample) {
        val painter = painterForKey(timelineOptions(options)) ?: return
        val previous = timelineEnd
        painter.apply(sample)
        if (painter === unbound) snapshot = null
        updateTimelineEnd()
        if (previous != timelineEnd) timelineChanges.value++
    }

    internal suspend fun observeTimelineChanges() {
        timelineChanges.collect {
            // Even an immediate dispatcher must not write snapshot state back into the draw that sampled CSS.
            if (pendingTimelineChange) withFrameNanos { publishTimelineChange() }
        }
    }

    private fun publishTimelineChange() {
        if (!pendingTimelineChange) return
        publishedChange = timelineChanges.value
        syncPlayback()
    }

    private fun painterTimelineChanged(hadTransitions: Boolean) {
        val previous = timelineEnd
        updateTimelineEnd()
        if (previous != timelineEnd || hadTransitions != hasTransitions()) {
            syncPlayback()
            changed(stateChanged = false)
        }
    }

    private fun syncPlayback() {
        if (!timelineActive()) {
            isPlaying = false
            timelineRemainderMillis = 0.0
        } else resumeIfActive()
    }

    private fun resumeIfActive() {
        if (!userPaused && !isPlaying && timelineActive()) {
            isPlaying = true
            if (!hasTransitions()) lastFrameNanos = null
            timelineRemainderMillis = 0.0
        }
    }

    private fun updateTimelineEnd() {
        var end = smilEnd
        if (painters.isEmpty()) end = combinedAnimationEnd(end, (inputTimeline ?: unbound).endMillis)
        else for (painter in painters) end = combinedAnimationEnd(end, painter.endMillis)
        timelineEnd = end
    }

    private fun timelineActive(): Boolean {
        val end = timelineEnd ?: return true
        return loop && end > 0L || currentTimeMillis < end
    }

    private fun changed(stateChanged: Boolean) {
        if (stateChanged) snapshot = null
        revision++
    }

    private fun addSaturatingMillis(base: Long, delta: Long): Long {
        if (delta <= 0L) return base
        val remaining = MAX_TIMELINE_MILLIS - base
        return if (delta >= remaining) MAX_TIMELINE_MILLIS else base + delta
    }

    private companion object {
        const val MAX_EVENT_TRIGGERS = 256
        const val MAX_TIMELINE_MILLIS = Long.MAX_VALUE / 2L
    }
}

// A null end means an indefinite timeline.
internal fun combinedAnimationEnd(a: Long?, b: Long?): Long? = if (a == null || b == null) null else maxOf(a, b)
