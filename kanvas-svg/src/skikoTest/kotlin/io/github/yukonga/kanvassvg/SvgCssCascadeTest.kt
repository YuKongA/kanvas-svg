package io.github.yukonga.kanvassvg

import kotlin.test.Test
import kotlin.test.assertEquals

class SvgCssCascadeTest {
    @Test
    fun namespaceSelectorsUseExpandedNamesAndOriginalAttributeValues() {
        val styled = ParsedStyles("""
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:l="http://www.w3.org/1999/xlink" xmlns:meta="urn:details">
                <style><![CDATA[
                    @namespace url(http://www.w3.org/2000/svg);
                    @namespace s "http://www.w3.org/2000/svg";
                    @namespace ref url("http://www.w3.org/1999/xlink");
                    @namespace d "urn:details";
                    @namespace empty "";
                    s|rect[ref|href="#legacy"] { fill: blue; }
                    rect[href] { fill: red; }
                    rect[|href="#plain"] { fill: cyan; }
                    rect[*|href="#metadata"] { stroke: orange; }
                    rect[d|kind=" wide "] { stroke-width: 3; }
                    rect[d|lang|=en] { color: purple; }
                    empty|rect { fill: lime; }
                    |rect { stroke: blue; }
                    .sample { opacity: .5; }
                    *|*:is(.sample) { stroke-linejoin: round; }
                    *|*:is(*.sample) { stroke-linecap: square; }
                    *|rect:where(unknown|rect, .sample) { visibility: hidden; }
                    s|rect, l|rect { stroke-dashoffset: 7; }
                    @supports selector(s|rect[ref|href]) { s|rect { fill-opacity: .7; } }
                ]]></style>
                <rect id="linked" l:href="#legacy" class="sample"/>
                <rect id="mixed" href="#plain" l:href="#legacy" meta:href="#metadata" meta:kind=" wide " meta:lang="en-GB"/>
                <rect xmlns="" id="bare" class="sample"/>
            </svg>
        """)
        val linked = styled["linked"]
        assertEquals("blue", linked["fill"])
        assertEquals(".5", linked["opacity"])
        assertEquals("square", linked["stroke-linecap"])
        assertEquals(".7", linked["fill-opacity"])
        assertEquals("0", linked["stroke-dashoffset"])

        val mixed = styled["mixed"]
        assertEquals("cyan", mixed["fill"])
        assertEquals("orange", mixed["stroke"])
        assertEquals("3", mixed["stroke-width"])
        assertEquals("purple", mixed["color"])

        val bare = styled["bare"]
        assertEquals("lime", bare["fill"])
        assertEquals("blue", bare["stroke"])
        assertEquals("1", bare["opacity"])
        assertEquals("round", bare["stroke-linejoin"])
        assertEquals("butt", bare["stroke-linecap"])
        assertEquals("hidden", bare["visibility"])
    }

    @Test
    fun namespaceDeclarationsStayInTheirStylesheetPreamble() {
        val requests = ArrayList<String>()
        val styled = ParsedStyles("""
            <svg xmlns="http://www.w3.org/2000/svg">
                <style><![CDATA[
                    @layer framework;
                    @import "child.css";
                    @namespace sheet "http://www.w3.org/2000/svg";
                    @layer theme;
                    @namespace late "http://www.w3.org/2000/svg";
                    @import "late.css";
                    sheet|rect { fill: blue; }
                    child|rect { stroke-linecap: square; }
                    late|rect { opacity: .1; }
                ]]></style>
                <style><![CDATA[
                    sheet|rect { fill: red; }
                    rect { color: purple; }
                    @namespace "http://wrong.example";
                    rect { stroke: orange; }
                ]]></style>
                <rect id="target"/>
            </svg>
        """, loader = { href ->
            requests.add(href)
            """
                @namespace child "http://www.w3.org/2000/svg";
                child|rect { stroke-width: 5; }
                sheet|rect { stroke-opacity: .1; }
            """
        })
        val style = styled["target"]
        assertEquals(listOf("child.css"), requests)
        assertEquals("blue", style["fill"])
        assertEquals("orange", style["stroke"])
        assertEquals("butt", style["stroke-linecap"])
        assertEquals("5", style["stroke-width"])
        assertEquals("1", style["stroke-opacity"])
        assertEquals("1", style["opacity"])
        assertEquals("purple", style["color"])
    }

    @Test
    fun layerOrderPrecedesSpecificityAndReversesForImportantRules() {
        val style = ParsedStyles("""
            <svg>
                <style>
                    @layer early, late;
                    rect { stroke: red !important; opacity: .6; color: red !important; }
                    @layer late.parts { #item { stroke-width: 3; visibility: hidden !important; } }
                    @layer late {
                        rect { fill: blue; stroke: blue !important; color: blue !important; stroke-width: 7; visibility: visible !important; }
                    }
                    @layer early {
                        #item { fill: red; stroke: lime !important; opacity: .4; stroke-width: 4; color: lime !important; }
                    }
                    @layer { #item { fill-opacity: .2; stroke-opacity: .3 !important; } }
                    @layer { rect { fill-opacity: .4; stroke-opacity: .5 !important; } }
                    @layer invalid.2 { #item { display: none !important; } }
                </style>
                <rect id="item" fill="yellow" style="color: purple !important"/>
            </svg>
        """)["item"]
        assertEquals("blue", style["fill"])
        assertEquals("lime", style["stroke"])
        assertEquals("purple", style["color"])
        assertEquals("7", style["stroke-width"])
        assertEquals("hidden", style["visibility"])
        assertEquals(".6", style["opacity"])
        assertEquals(".4", style["fill-opacity"])
        assertEquals(".3", style["stroke-opacity"])
        assertEquals("inline", style["display"])
    }

    @Test
    fun importLayersReserveOrderEvenWhenLoadingFails() {
        val requests = ArrayList<String>()
        val styled = ParsedStyles("""
            <svg>
                <style>
                    @layer base, theme;
                    @import "styles/theme.css" layer(theme) supports(display: flex) screen;
                    @import "anonymous.css" layer;
                    @import "print.css" layer(printing) print;
                    @import "unsupported.css" layer(unsupported) supports(not (display: flex));
                    @import "missing.css" layer(missing);
                    @media print { @layer printing; }
                    @supports (display: flex) { @layer following; }
                    @layer base { #item { fill: red; opacity: .8; } }
                    @layer following { rect { stroke: blue; color: red; } }
                    @layer missing { #item { stroke: red; } }
                    @layer printing { rect { color: lime; } }
                    @layer theme { rect { fill-opacity: .6; } }
                </style>
                <rect id="item"/>
            </svg>
        """, loader = { href ->
            requests.add(href)
            when (href) {
                "styles/theme.css" -> """
                    @import "nested.css" layer(children);
                    rect { fill: blue; fill-opacity: .4; }
                    @layer children { rect { stroke-width: 5; fill-opacity: .2; } }
                """
                "styles/nested.css" -> "rect { stroke-dashoffset: 4; }"
                "anonymous.css" -> "rect { opacity: .3; }"
                else -> null
            }
        })
        val style = styled["item"]
        assertEquals(listOf("styles/theme.css", "styles/nested.css", "anonymous.css", "missing.css"), requests)
        assertEquals("blue", style["fill"])
        assertEquals("blue", style["stroke"])
        assertEquals("lime", style["color"])
        assertEquals(".6", style["fill-opacity"])
        assertEquals(".3", style["opacity"])
        assertEquals("5", style["stroke-width"])
        assertEquals("4", style["stroke-dashoffset"])
    }

    @Test
    fun revertLayerRollsBackShorthandsVariablesAndImportantDeclarations() {
        val styled = ParsedStyles("""
            <svg>
                <style>
                    @layer first, middle, last;
                    @layer first {
                        rect { fill: blue; stroke: lime; --tone: cyan; --dynamic: purple; --cycle: var(--cycle); color: red; }
                    }
                    @layer middle {
                        rect {
                            fill: red;
                            fill: revert-layer;
                            stroke: red;
                            stroke: revert-layer !important;
                            --tone: red;
                            --tone: revert-layer;
                            --dynamic: var(--missing, revert-layer);
                            --cycle: revert-layer;
                            color: var(--missing, revert-layer);
                        }
                    }
                    @layer last { rect { stroke: purple !important; } }
                    #target {
                        fill: red;
                        fill: revert-layer;
                        opacity: revert-layer;
                        flood-color: var(--tone);
                        stop-color: var(--dynamic);
                        stroke-width: var(--cycle, 8);
                    }
                    #reset { all: revert-layer; }
                    #inline { fill: orange !important; }
                </style>
                <rect id="target" opacity=".8"/>
                <rect id="reset"/>
                <rect id="inline" style="fill: pink; fill: revert-layer !important"/>
            </svg>
        """)
        val target = styled["target"]
        assertEquals("blue", target["fill"])
        assertEquals("lime", target["stroke"])
        assertEquals(".8", target["opacity"])
        assertEquals("cyan", target["flood-color"])
        assertEquals("purple", target["stop-color"])
        assertEquals("8", target["stroke-width"])
        assertEquals("red", target["color"])
        assertEquals("blue", styled["reset"]["fill"])
        assertEquals("orange", styled["inline"]["fill"])
    }

    private class ParsedStyles(svg: String, loader: ((String) -> String?)? = null) {
        private val document = parseSvg(svg.trimIndent().encodeToByteArray(), SvgInput.Static)
        private val styles = SvgStyles(document.root, styleSheets = SvgStyleSheets(document.styleSheetLinks, loader, null, 4096))

        operator fun get(id: String): SvgStyle = styles.resolve(document.ids.getValue(id))
    }
}
