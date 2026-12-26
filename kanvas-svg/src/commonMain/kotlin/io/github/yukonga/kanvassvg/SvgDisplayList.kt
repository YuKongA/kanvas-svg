package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import io.github.yukonga.kanvassvg.graphics.Canvas
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

private const val MAX_DISPLAY_LIST_CACHE_ENTRIES = 4

internal expect class SvgDisplayList {
    val width: Float
    val height: Float
    fun isValid(): Boolean
    fun replay(composeCanvas: ComposeCanvas, targetWidth: Float, targetHeight: Float): Boolean
    fun dispose()
}

/**
 * Records SVG vector/filter drawing commands into a reusable platform display list
 * (Skia `Picture` on Skiko, `RenderNode` on Android hardware canvases).
 * Returns `null` if the target canvas does not support display-list recording (e.g. Android software canvas).
 */
internal expect fun recordSvgDisplayList(
    composeCanvas: ComposeCanvas,
    recordWidth: Float,
    recordHeight: Float,
    draw: (Canvas) -> Unit,
): SvgDisplayList?

internal data class DisplayListCacheKey(
    val options: SvgRenderOptions,
    val targetWidthBits: Int,
    val targetHeightBits: Int,
)

@OptIn(ExperimentalAtomicApi::class)
internal class CachedDisplayList(
    val key: DisplayListCacheKey,
    val displayList: SvgDisplayList,
    val linkRegions: List<SvgLinkRegion>,
) {
    // Starts at 1 for cache ownership; borrows increment while replaying so eviction never causes use-after-free.
    private val refCount = AtomicInt(1)

    fun tryAcquire(): Boolean {
        while (true) {
            val current = refCount.load()
            if (current <= 0) return false
            if (refCount.compareAndSet(current, current + 1)) return true
        }
    }

    fun release() {
        if (refCount.addAndFetch(-1) == 0) {
            displayList.dispose()
        }
    }
}

/**
 * Small bounded, lock-free reference-counted cache of recorded [SvgDisplayList] entries owned by a [ParsedSvgDocument].
 */
@OptIn(ExperimentalAtomicApi::class)
internal class SvgDisplayListCache {
    private val entries = AtomicReference<List<CachedDisplayList>>(emptyList())

    private val hits = AtomicInt(0)
    internal val hitCount: Int get() = hits.load()

    fun tryReplay(
        key: DisplayListCacheKey,
        composeCanvas: ComposeCanvas,
        targetWidth: Float,
        targetHeight: Float,
    ): List<SvgLinkRegion>? {
        val snapshot = entries.load()
        val match = snapshot.firstOrNull { it.key == key } ?: return null
        if (!match.tryAcquire()) return null
        var replayed = false
        try {
            if (!match.displayList.isValid()) return null
            replayed = match.displayList.replay(composeCanvas, targetWidth, targetHeight)
        } finally {
            match.release()
        }
        if (!replayed) {
            evict(match)
            return null
        }
        if (hits.addAndFetch(1) < 0) hits.store(0)
        return match.linkRegions
    }

    fun put(entry: CachedDisplayList) {
        while (true) {
            val current = entries.load()
            val evicted = ArrayList<CachedDisplayList>(2)
            val next = ArrayList<CachedDisplayList>(MAX_DISPLAY_LIST_CACHE_ENTRIES)
            next.add(entry)
            for (existing in current) {
                if (existing.key == entry.key || !existing.displayList.isValid()) {
                    evicted.add(existing)
                } else if (next.size < MAX_DISPLAY_LIST_CACHE_ENTRIES) {
                    next.add(existing)
                } else {
                    evicted.add(existing)
                }
            }
            if (entries.compareAndSet(current, next)) {
                for (old in evicted) old.release()
                return
            }
        }
    }

    private fun evict(target: CachedDisplayList) {
        while (true) {
            val current = entries.load()
            if (target !in current) return
            val next = current.filter { it !== target }
            if (entries.compareAndSet(current, next)) {
                target.release()
                return
            }
        }
    }

    fun clear() {
        val old = entries.exchange(emptyList())
        for (entry in old) entry.release()
    }
}
