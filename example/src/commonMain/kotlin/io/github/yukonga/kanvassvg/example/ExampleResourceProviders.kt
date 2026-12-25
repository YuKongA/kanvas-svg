package io.github.yukonga.kanvassvg.example

import io.github.yukonga.kanvassvg.SvgImageResolver
import io.github.yukonga.kanvassvg.SvgImageResource
import io.github.yukonga.kanvassvg.SvgStyleSheetLoader

internal const val SAMPLE_BADGE_URI = "sample://badge.svg"
internal const val SAMPLE_THEME_CSS_URI = "sample://theme.css"

private val sampleBadgeSvg = """
    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96" width="96" height="96">
      <defs>
        <linearGradient id="badgeBg" x1="0" y1="0" x2="1" y2="1">
          <stop offset="0%" stop-color="#0ea5e9"/>
          <stop offset="100%" stop-color="#6366f1"/>
        </linearGradient>
      </defs>
      <rect x="4" y="4" width="88" height="88" rx="22" fill="url(#badgeBg)"/>
      <circle cx="48" cy="48" r="26" fill="none" stroke="#ffffff" stroke-width="5" stroke-opacity="0.9"/>
      <path d="M36 49 L45 58 L62 39" fill="none" stroke="#ffffff" stroke-width="6" stroke-linecap="round" stroke-linejoin="round"/>
    </svg>
""".trimIndent().encodeToByteArray()

private val sampleThemeCss = """
    .ext-shell {
      fill: #f8fafc;
      stroke: #cbd5e1;
      stroke-width: 2;
    }
    .ext-title {
      fill: #0f172a;
      font-family: sans-serif;
      font-weight: 700;
      font-size: 18px;
    }
    .ext-subtitle {
      fill: #475569;
      font-family: sans-serif;
      font-size: 12px;
    }
    .ext-pill {
      fill: #e0f2fe;
      stroke: #38bdf8;
      stroke-width: 1.5;
    }
    .ext-pill-label {
      fill: #0369a1;
      font-family: monospace;
      font-size: 11px;
      font-weight: 600;
    }
    @media (prefers-color-scheme: dark) {
      .ext-shell {
        fill: #1e293b;
        stroke: #475569;
      }
      .ext-title {
        fill: #f8fafc;
      }
      .ext-subtitle {
        fill: #cbd5e1;
      }
      .ext-pill {
        fill: #0c4a6e;
        stroke: #38bdf8;
      }
      .ext-pill-label {
        fill: #bae6fd;
      }
    }
""".trimIndent()

internal val exampleImageResolver: SvgImageResolver = SvgImageResolver { href ->
    when (href) {
        SAMPLE_BADGE_URI -> SvgImageResource("image/svg+xml", sampleBadgeSvg)
        else -> null
    }
}

internal val exampleStyleSheetLoader: SvgStyleSheetLoader = SvgStyleSheetLoader { href ->
    when (href) {
        SAMPLE_THEME_CSS_URI -> sampleThemeCss
        else -> null
    }
}
