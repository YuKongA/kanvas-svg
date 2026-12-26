package io.github.yukonga.kanvassvg.example

import io.github.yukonga.kanvassvg.SvgInput

internal data class CssPreset(
    val label: String,
    val css: String,
)

internal data class SvgSample(
    val id: String,
    val title: String,
    val category: String,
    val description: String,
    val svg: String,
    val suggestedFragments: List<String> = emptyList(),
    val suggestedCssPresets: List<CssPreset> = emptyList(),
    val defaultInput: SvgInput = SvgInput.Static,
    val defaultDarkMode: Boolean = false,
)

internal object SvgSampleCatalog {
    val samples: List<SvgSample> = listOf(
        SvgSample(
            id = "shapes-gradients",
            title = "Gradients & Paths",
            category = "Painting",
            description = "Linear and radial gradients, cubic Bezier paths, dashed strokes, and alpha layering.",
            suggestedCssPresets = listOf(
                CssPreset("Warm Accent", ".accent-ring { stroke: #f59e0b; }"),
                CssPreset("Wireframe", "path, circle { fill-opacity: 0.15; stroke: #38bdf8; stroke-width: 2; }"),
            ),
            svg = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 360 240" width="360" height="240">
                  <defs>
                    <linearGradient id="bgGrad" x1="0%" y1="0%" x2="100%" y2="100%">
                      <stop offset="0%" stop-color="#0f172a"/>
                      <stop offset="55%" stop-color="#1e293b"/>
                      <stop offset="100%" stop-color="#312e81"/>
                    </linearGradient>
                    <linearGradient id="ribbonGrad" x1="0%" y1="0%" x2="100%" y2="0%">
                      <stop offset="0%" stop-color="#38bdf8"/>
                      <stop offset="50%" stop-color="#818cf8"/>
                      <stop offset="100%" stop-color="#f472b6"/>
                    </linearGradient>
                    <radialGradient id="orbGlow" cx="35%" cy="35%" r="65%">
                      <stop offset="0%" stop-color="#fef08a"/>
                      <stop offset="45%" stop-color="#fb923c"/>
                      <stop offset="100%" stop-color="#ec4899" stop-opacity="0.15"/>
                    </radialGradient>
                    <clipPath id="cardClip">
                      <rect width="360" height="240" rx="20"/>
                    </clipPath>
                  </defs>
                  <g clip-path="url(#cardClip)">
                    <rect width="360" height="240" fill="url(#bgGrad)"/>
                    <circle cx="268" cy="78" r="56" fill="url(#orbGlow)"/>
                    <circle class="accent-ring" cx="268" cy="78" r="68" fill="none" stroke="#94a3b8" stroke-width="2" stroke-dasharray="6 6" stroke-opacity="0.6"/>
                    <path d="M0 182 C76 92, 148 210, 224 128 C268 80, 314 96, 360 152 L360 240 L0 240 Z" fill="url(#ribbonGrad)" fill-opacity="0.9"/>
                    <path d="M0 166 C78 76, 150 194, 226 112 C270 64, 316 80, 360 136" fill="none" stroke="#ffffff" stroke-width="3" stroke-linecap="round" stroke-opacity="0.85"/>
                    <rect x="28" y="28" width="124" height="34" rx="17" fill="#ffffff" fill-opacity="0.12" stroke="#ffffff" stroke-opacity="0.22"/>
                    <text x="90" y="50" text-anchor="middle" fill="#f8fafc" font-family="sans-serif" font-size="14" font-weight="700">KanvasSVG</text>
                  </g>
                </svg>
            """.trimIndent(),
        ),
        SvgSample(
            id = "dark-mode-css",
            title = "Dark Mode & CSS",
            category = "Styling",
            description = "Responds to prefers-color-scheme media queries and CSS custom properties when toggling Dark Mode.",
            suggestedCssPresets = listOf(
                CssPreset("Force Emerald", ":root { --accent: #10b981; --accent-soft: #064e3b; }"),
                CssPreset("High Contrast", ".card { stroke-width: 4; }"),
            ),
            svg = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 360 220" width="360" height="220">
                  <style>
                    :root {
                      --surface: #ffffff;
                      --border: #cbd5e1;
                      --ink: #0f172a;
                      --muted: #475569;
                      --accent: #2563eb;
                      --accent-soft: #dbeafe;
                      --sky: #e0f2fe;
                      --celestial: #f59e0b;
                    }
                    @media (prefers-color-scheme: dark) {
                      :root {
                        --surface: #0f172a;
                        --border: #334155;
                        --ink: #f8fafc;
                        --muted: #94a3b8;
                        --accent: #38bdf8;
                        --accent-soft: #0c4a6e;
                        --sky: #1e293b;
                        --celestial: #fde047;
                      }
                    }
                    .card { fill: var(--surface); stroke: var(--border); stroke-width: 2; }
                    .sky { fill: var(--sky); }
                    .title { fill: var(--ink); font-family: sans-serif; font-size: 20px; font-weight: 700; }
                    .sub { fill: var(--muted); font-family: sans-serif; font-size: 13px; }
                    .chip { fill: var(--accent-soft); }
                    .chip-text { fill: var(--accent); font-family: monospace; font-size: 12px; font-weight: 700; }
                  </style>
                  <rect class="card" x="8" y="8" width="344" height="204" rx="20"/>
                  <rect class="sky" x="28" y="28" width="112" height="112" rx="18"/>
                  <circle cx="84" cy="84" r="30" fill="var(--celestial)"/>
                  <circle cx="98" cy="74" r="24" fill="var(--sky)" opacity="0.28"/>
                  <text class="title" x="160" y="66">Adaptive Theme</text>
                  <text class="sub" x="160" y="92">Toggle "SVG Dark Mode" below</text>
                  <text class="sub" x="160" y="112">the preview to test CSS.</text>
                  <rect class="chip" x="160" y="132" width="168" height="30" rx="15"/>
                  <text class="chip-text" x="244" y="151" text-anchor="middle">prefers-color-scheme</text>
                  <line x1="28" y1="176" x2="332" y2="176" stroke="var(--border)" stroke-width="1.5"/>
                  <text class="sub" x="28" y="198">Uses CSS variables + media query cascade</text>
                </svg>
            """.trimIndent(),
        ),
        SvgSample(
            id = "filters-effects",
            title = "Filters & Shadows",
            category = "Effects",
            description = "SVG filter primitives including feDropShadow, feGaussianBlur, and feMerge.",
            svg = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 360 220" width="360" height="220">
                  <defs>
                    <linearGradient id="stage" x1="0" y1="0" x2="1" y2="1">
                      <stop offset="0%" stop-color="#111827"/>
                      <stop offset="100%" stop-color="#1f2937"/>
                    </linearGradient>
                    <filter id="cardShadow" x="-20%" y="-20%" width="140%" height="150%">
                      <feDropShadow dx="0" dy="10" stdDeviation="10" flood-color="#000000" flood-opacity="0.45"/>
                    </filter>
                    <filter id="neonGlow" x="-40%" y="-40%" width="180%" height="180%">
                      <feGaussianBlur stdDeviation="8" result="blur"/>
                      <feMerge>
                        <feMergeNode in="blur"/>
                        <feMergeNode in="SourceGraphic"/>
                      </feMerge>
                    </filter>
                  </defs>
                  <rect width="360" height="220" rx="18" fill="url(#stage)"/>
                  <circle cx="92" cy="110" r="42" fill="#22d3ee" filter="url(#neonGlow)"/>
                  <circle cx="92" cy="110" r="20" fill="#ecfeff"/>
                  <g filter="url(#cardShadow)">
                    <rect x="164" y="42" width="166" height="136" rx="16" fill="#334155" stroke="#64748b" stroke-width="1.5"/>
                    <rect x="182" y="64" width="68" height="12" rx="6" fill="#38bdf8"/>
                    <rect x="182" y="88" width="130" height="10" rx="5" fill="#cbd5e1" fill-opacity="0.7"/>
                    <rect x="182" y="108" width="108" height="10" rx="5" fill="#cbd5e1" fill-opacity="0.45"/>
                    <rect x="182" y="136" width="84" height="24" rx="12" fill="#818cf8"/>
                    <text x="224" y="152" text-anchor="middle" fill="#ffffff" font-family="sans-serif" font-size="11" font-weight="700">feDropShadow</text>
                  </g>
                </svg>
            """.trimIndent(),
        ),
        SvgSample(
            id = "clip-mask-pattern",
            title = "Clip, Mask & Pattern",
            category = "Compositing",
            description = "Repeating pattern tile, clipPath window, luminance mask gradient, and <use> instances.",
            svg = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 360 220" width="360" height="220">
                  <defs>
                    <pattern id="grid" width="20" height="20" patternUnits="userSpaceOnUse">
                      <rect width="20" height="20" fill="#0b1120"/>
                      <path d="M 20 0 L 0 0 0 20" fill="none" stroke="#1e293b" stroke-width="1"/>
                    </pattern>
                    <clipPath id="windowClip">
                      <rect x="20" y="20" width="320" height="180" rx="22"/>
                    </clipPath>
                    <radialGradient id="spotGrad" cx="50%" cy="50%" r="50%">
                      <stop offset="0%" stop-color="#ffffff"/>
                      <stop offset="70%" stop-color="#aaaaaa"/>
                      <stop offset="100%" stop-color="#000000"/>
                    </radialGradient>
                    <mask id="spotMask">
                      <rect width="360" height="220" fill="url(#spotGrad)"/>
                    </mask>
                    <g id="hexTile">
                      <polygon points="0,-24 21,-12 21,12 0,24 -21,12 -21,-12" fill="#38bdf8" fill-opacity="0.28" stroke="#7dd3fc" stroke-width="2"/>
                    </g>
                  </defs>
                  <g clip-path="url(#windowClip)">
                    <rect width="360" height="220" fill="url(#grid)"/>
                    <g mask="url(#spotMask)">
                      <use href="#hexTile" x="112" y="86"/>
                      <use href="#hexTile" x="158" y="86"/>
                      <use href="#hexTile" x="204" y="86"/>
                      <use href="#hexTile" x="250" y="86"/>
                      <use href="#hexTile" x="135" y="126"/>
                      <use href="#hexTile" x="181" y="126"/>
                      <use href="#hexTile" x="227" y="126"/>
                    </g>
                  </g>
                  <rect x="20" y="20" width="320" height="180" rx="22" fill="none" stroke="#38bdf8" stroke-width="2" stroke-opacity="0.6"/>
                </svg>
            """.trimIndent(),
        ),
        SvgSample(
            id = "typography",
            title = "Typography & Text",
            category = "Text",
            description = "Text anchors, tspan styling, decorations, and textPath curved layout.",
            svg = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 360 220" width="360" height="220">
                  <defs>
                    <path id="textArc" d="M 42 150 Q 180 62 318 150"/>
                  </defs>
                  <rect width="360" height="220" rx="18" fill="#fefce8" stroke="#fde047" stroke-width="2"/>
                  <text x="180" y="46" text-anchor="middle" font-family="sans-serif" font-size="22" font-weight="700" fill="#1e293b">
                    SVG <tspan fill="#dc2626" text-decoration="underline">Text</tspan> &amp; <tspan fill="#2563eb" font-style="italic">Spans</tspan>
                  </text>
                  <path d="M 42 150 Q 180 62 318 150" fill="none" stroke="#cbd5e1" stroke-width="1.5" stroke-dasharray="4 4"/>
                  <text font-family="sans-serif" font-size="16" font-weight="600" fill="#0f766e" letter-spacing="1.5">
                    <textPath href="#textArc" startOffset="50%" text-anchor="middle">CURVED TEXT ALONG A BEZIER PATH</textPath>
                  </text>
                  <text x="180" y="192" text-anchor="middle" font-family="monospace" font-size="12" fill="#475569">
                    anchor=middle • weight=700 • letter-spacing=1.5
                  </text>
                </svg>
            """.trimIndent(),
        ),
        SvgSample(
            id = "fragments",
            title = "ViewBox & Fragments",
            category = "Linking",
            description = "Named <view> fragments and svgView(...) viewport expressions inside a single sprite SVG.",
            suggestedFragments = listOf("", "icon-sun", "icon-moon", "icon-star", "svgView(viewBox(120,0,120,120))"),
            svg = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 360 120" width="360" height="120">
                  <view id="icon-sun" viewBox="0 0 120 120"/>
                  <view id="icon-moon" viewBox="120 0 120 120"/>
                  <view id="icon-star" viewBox="240 0 120 120"/>

                  <rect x="4" y="4" width="112" height="112" rx="18" fill="#fef3c7" stroke="#f59e0b" stroke-width="2"/>
                  <circle cx="60" cy="60" r="24" fill="#f59e0b"/>
                  <g stroke="#d97706" stroke-width="4" stroke-linecap="round">
                    <line x1="60" y1="18" x2="60" y2="28"/>
                    <line x1="60" y1="92" x2="60" y2="102"/>
                    <line x1="18" y1="60" x2="28" y2="60"/>
                    <line x1="92" y1="60" x2="102" y2="60"/>
                  </g>

                  <rect x="124" y="4" width="112" height="112" rx="18" fill="#e0e7ff" stroke="#6366f1" stroke-width="2"/>
                  <path d="M196 34 A28 28 0 1 0 196 86 A21 21 0 1 1 196 34 Z" fill="#4f46e5"/>

                  <rect x="244" y="4" width="112" height="112" rx="18" fill="#dcfce7" stroke="#22c55e" stroke-width="2"/>
                  <polygon points="300,24 310,48 336,50 316,66 322,92 300,78 278,92 284,66 264,50 290,48" fill="#16a34a"/>
                </svg>
            """.trimIndent(),
        ),
        SvgSample(
            id = "external-resources",
            title = "External Assets",
            category = "Resolvers",
            description = "Loads sample://theme.css via SvgStyleSheetLoader and sample://badge.svg via SvgImageResolver.",
            svg = """
                <?xml-stylesheet type="text/css" href="$SAMPLE_THEME_CSS_URI"?>
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 360 160" width="360" height="160">
                  <rect class="ext-shell" x="8" y="8" width="344" height="144" rx="18"/>
                  <image href="$SAMPLE_BADGE_URI" x="26" y="32" width="96" height="96"/>
                  <text class="ext-title" x="142" y="64">Caller-Supplied I/O</text>
                  <text class="ext-subtitle" x="142" y="88">Resolved in memory without network</text>
                  <rect class="ext-pill" x="142" y="102" width="184" height="28" rx="14"/>
                  <text class="ext-pill-label" x="234" y="120" text-anchor="middle">sample://theme.css</text>
                </svg>
            """.trimIndent(),
        ),
        SvgSample(
            id = "readme-restricted",
            title = "Static vs Readme",
            category = "Modes",
            description = "Uses <style> and <foreignObject>: valid in SvgInput.Static, rejected with InvalidInput in SvgInput.Readme.",
            svg = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 360 160" width="360" height="160">
                  <style>
                    .frame { fill: #f1f5f9; stroke: #64748b; stroke-width: 2; }
                  </style>
                  <rect class="frame" x="8" y="8" width="344" height="144" rx="16"/>
                  <foreignObject x="24" y="24" width="312" height="112">
                    <div xmlns="http://www.w3.org/1999/xhtml" style="font-family: sans-serif; color: #0f172a; padding: 8px;">
                      <div style="font-size: 16px; font-weight: 700; margin-bottom: 6px;">Static Mode Only</div>
                      <div style="font-size: 13px; color: #475569;">
                        Switch Input Mode to <b>Readme</b> to inspect SvgResult.Failure(InvalidInput).
                      </div>
                    </div>
                  </foreignObject>
                </svg>
            """.trimIndent(),
        ),
    )

    val defaultSample: SvgSample get() = samples.first()
}
