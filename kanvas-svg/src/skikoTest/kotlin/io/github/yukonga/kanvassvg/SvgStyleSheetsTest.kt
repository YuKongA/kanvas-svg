package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SvgStyleSheetsTest {
    @Test
    fun linkedImportedAndSuppliedCssShareCascadeAndViewport() = svgRasterTest {
        val svg = """
            <?xml-stylesheet
                href='styles/main.css?theme=blue&amp;v=1' type='text/css' media='screen'?>
            <?xml-stylesheet href='print.css' media='print'?>
            <?xml-stylesheet href='alternate.css' alternate='yes' title='Alternate'?>
            <?xml-stylesheet href='theme.xsl' type='text/xsl'?>
            <svg width='20' height='8'>
                <?xml-stylesheet href='in-body.css'?>
                <style>
                    #document { fill: lime; }
                    #supplied { fill: purple; }
                    @media screen { @import 'in-group.css'; }
                    @import 'after-rule.css';
                </style>
                <rect id='imported' width='6' height='8' fill='red'/>
                <rect id='wide' x='6' width='6' height='8' fill='red'/>
                <rect id='document' x='12' width='6' height='8'/>
                <rect id='supplied' x='18' width='6' height='8'/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val sheets = mapOf(
            "styles/main.css?theme=blue&v=1" to """
                /* Palette */ @import url(../palette/base.css#ignored);
                @import 'wide.css' (min-width: 24px);
                @import 'missing.css';
                @import url("./missing.css");
                @import 'print-import.css' print;
                #document { fill: yellow; }
            """.trimIndent(),
            "palette/base.css" to """
                @import '../styles/./main.css?theme=blue&v=1';
                #imported { fill: blue; }
            """.trimIndent(),
            "styles/wide.css" to "#wide { fill: cyan; }",
            "supplement.css" to "#supplied { fill: yellow; }",
        )
        val calls = mutableListOf<String>()
        val options = SvgRenderOptions {
            maxLayoutSide = 64
            maxRasterSide = 24
            styleSheetLoader = SvgStyleSheetLoader { href ->
                calls.add(href)
                sheets[href]
            }
            additionalCss = "@import 'supplement.css'; svg { width: 24px; }"
        }
        val raster = assertNotNull(renderSvgImage(svg, SvgParseOptions { maxBytes = 4096 }, options))
        assertEquals(24, raster.width)
        val pixels = raster.bitmap.toPixelMap()
        assertEquals(Color.Blue, pixels[2, 4])
        assertEquals(Color.Cyan, pixels[8, 4])
        assertEquals(Color.Green, pixels[14, 4])
        assertEquals(Color.Yellow, pixels[20, 4])
        assertEquals(
            listOf("styles/main.css?theme=blue&v=1", "palette/base.css", "styles/missing.css", "supplement.css", "styles/wide.css"),
            calls,
        )
    }

    @Test
    fun htmlStylesheetLinksRespectBaseMediaAndDocumentOrder() = svgRasterTest {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:h="http://www.w3.org/1999/xhtml" width="24" height="8">
                <style>#first, #second { fill: red; }</style>
                <metadata xml:base="styles/">
                    <h:link rel="stylesheet" href="theme.css" media="screen"/>
                    <h:link rel="stylesheet" href="print.css" media="print"/>
                    <h:link rel="alternate stylesheet" href="alternate.css" title="Alternate"/>
                    <h:link rel="stylesheet" href="disabled.css" disabled="disabled"/>
                    <link rel="stylesheet" href="wrong-namespace.css"/>
                </metadata>
                <style>#second { fill: lime; }</style>
                <rect id="first" width="12" height="8"/>
                <rect id="second" x="12" width="12" height="8"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val requests = mutableListOf<String>()
        val options = SvgRenderOptions {
            maxLayoutSide = 24
            maxRasterSide = 24
            styleSheetLoader = SvgStyleSheetLoader { path ->
                requests.add(path)
                "#first, #second { fill: blue; }"
            }
        }
        val image = assertNotNull(renderSvgImage(svg, SvgParseOptions { maxBytes = 4096 }, options)).bitmap.toPixelMap()
        assertEquals(listOf("styles/theme.css"), requests)
        assertEquals(Color.Blue, image[6, 4])
        assertEquals(Color.Green, image[18, 4])
    }

    @Test
    fun stylesheetCallbacksAndSuppliedCssStayInTheStaticRootDocument() = svgRasterTest {
        val tile = SvgImageResource("image/svg+xml", """
            <?xml-stylesheet href='tile.css'?>
            <svg width='8' height='8'>
                <style>@import 'nested.css';</style>
                <rect width='8' height='8' fill='red'/>
            </svg>
        """.trimIndent().encodeToByteArray())
        val svg = """<svg width='24' height='8'>
            <rect width='8' height='8' fill='red'/>
            <use href='tile.svg' x='8'/>
            <image href='tile.svg' x='16' width='8' height='8'/>
        </svg>""".encodeToByteArray()
        val calls = mutableListOf<String>()
        val loader = SvgStyleSheetLoader { href ->
            calls.add(href)
            "rect { fill: blue; }"
        }
        val options = SvgRenderOptions {
            maxLayoutSide = 64
            maxRasterSide = 24
            imageResolver = SvgImageResolver { if (it == "tile.svg") tile else null }
            styleSheetLoader = loader
            additionalCss = "@import 'root.css'; rect { fill: lime; }"
        }
        val pixels = assertNotNull(renderSvgImage(svg, SvgParseOptions { maxBytes = 4096 }, options)).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Red, pixels[12, 4])
        assertEquals(Color.Red, pixels[20, 4])
        assertEquals(listOf("root.css"), calls)

        calls.clear()
        val readme = "<svg width='8' height='8'><rect width='8' height='8' fill='red'/></svg>"
        val readmeParseOptions = SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 }
        val parsed = assertNotNull(parseSvgDocument(readme.encodeToByteArray(), readmeParseOptions))
        val readmePixels = assertNotNull(parsed.render(SvgRenderOptions {
            maxLayoutSide = 64
            maxRasterSide = 8
            styleSheetLoader = loader
            additionalCss = "@import 'readme.css'; rect { fill: lime; }"
        })).bitmap.toPixelMap()
        assertEquals(Color.Red, readmePixels[4, 4])
        assertNull(parseSvgDocument("<?xml-stylesheet href='readme.css'?>$readme".encodeToByteArray(), readmeParseOptions))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun stylesheetByteBudgetIncludesUtf8AndAdditionalCss() = svgRasterTest {
        val svg = """<svg width='8' height='8'><style>@import 'large.css'; @import 'fits.css'; @import 'late.css';</style><rect width='8' height='8'/></svg>""".encodeToByteArray()
        val options = SvgRenderOptions {
            maxLayoutSide = 64
            maxRasterSide = 8
            styleSheetLoader = SvgStyleSheetLoader { href ->
                when (href) {
                    "large.css" -> "/*${"é".repeat(90)}*/ rect { fill: red !important; }"
                    "fits.css" -> "/*${" ".repeat(122)}*/ rect { fill: blue; }"
                    "late.css" -> "/*${" ".repeat(22)}*/ rect { fill: red !important; }"
                    else -> null
                }
            }
            additionalCss = "svg { color: currentColor; }"
        }
        val pixels = assertNotNull(renderSvgImage(svg, SvgParseOptions { maxBytes = 192 }, options)).bitmap.toPixelMap()
        assertEquals(Color.Blue, pixels[4, 4])
    }

    @Test
    fun repeatedCachedImportsStillCountTowardExpansionWork() = svgRasterTest {
        val svg = """<svg width='8' height='8'>
            <style>
                @import 'large.css';
                @import './large.css';
                @import 'choice.css';
                @import 'large.css';
            </style>
            <rect width='8' height='8'/>
        </svg>""".encodeToByteArray()
        val options = SvgRenderOptions {
            maxLayoutSide = 64
            maxRasterSide = 8
            styleSheetLoader = SvgStyleSheetLoader { href ->
                when (href) {
                    "large.css" -> "/*${" ".repeat(700)}*/ rect { fill: red; }"
                    "choice.css" -> "rect { fill: blue; }"
                    else -> null
                }
            }
        }
        val pixels = assertNotNull(renderSvgImage(svg, SvgParseOptions { maxBytes = 1000 }, options)).bitmap.toPixelMap()
        assertEquals(Color.Blue, pixels[4, 4])
    }

    @Test
    fun anOverdeepImportDoesNotPreventASiblingFromApplying() = svgRasterTest {
        val svg = """<svg width='8' height='8'><style>@import 'chain/0.css'; @import 'sibling.css';</style><rect width='8' height='8'/></svg>""".encodeToByteArray()
        val options = SvgRenderOptions {
            maxLayoutSide = 64
            maxRasterSide = 8
            styleSheetLoader = SvgStyleSheetLoader { href ->
                if (href == "sibling.css") {
                    "rect { fill: blue; }"
                } else {
                    val step = href.removePrefix("chain/").removeSuffix(".css").toInt()
                    if (step == 40) "rect { fill: red !important; }" else "@import '${step + 1}.css';"
                }
            }
        }
        val pixels = assertNotNull(renderSvgImage(svg, SvgParseOptions { maxBytes = 4096 }, options)).bitmap.toPixelMap()
        assertEquals(Color.Blue, pixels[4, 4])
    }

    @Test
    fun repeatedAllShorthandDeduplicatesAndEnforcesSelectorWorkBudget() = svgRasterTest {
        val svg = """<svg width='8' height='8'><rect width='8' height='8' fill='red'/></svg>""".encodeToByteArray()
        val deduplicated = assertNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 64
                maxRasterSide = 8
                additionalCss = "rect { ${"all:initial;".repeat(20)} width: 8px; height: 8px; fill: lime; }"
            },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, deduplicated[4, 4])

        val excessive = renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 512_000 },
            SvgRenderOptions {
                maxLayoutSide = 64
                maxRasterSide = 8
                additionalCss = "rect { ${"all:initial;".repeat(30_000)} fill: lime; }"
            },
        )
        kotlin.test.assertNull(excessive)
    }

    @Test
    fun emptyAndParameterizedStyleTypeAttributesApplyCss() = svgRasterTest {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="16" height="8">
                <style type="">#a { fill: lime; }</style>
                <style type="text/css; charset=utf-8">#b { fill: blue; }</style>
                <rect id="a" width="8" height="8" fill="red"/>
                <rect id="b" x="8" width="8" height="8" fill="red"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Blue, pixels[12, 4])
    }
}
