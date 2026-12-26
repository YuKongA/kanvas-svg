package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SvgForeignObjectRasterTest {
    private fun pixels(body: String, viewBox: String = "0 0 64 40"): PixelMap = assertNotNull(renderSvgImage(
        """<svg xmlns="http://www.w3.org/2000/svg" width="64" height="40" viewBox="$viewBox">$body</svg>""".encodeToByteArray(),
        SvgParseOptions { maxBytes = 16_384 },
        SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 64 },
    )).bitmap.toPixelMap()

    @Test
    fun xhtmlImagesFitAndAlignWithinTheirContentBoxes() = svgRasterTest {
        val src = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAIAAAB7QOjdAAAADUlEQVR4nGP4zwAE/wEHAAH/4iOeWQAAAABJRU5ErkJggg=="
        val image = pixels("""
            <foreignObject width="64" height="20">
                <div xmlns="http://www.w3.org/1999/xhtml" style="position:relative">
                    <img src="$src" style="position:absolute;left:0;top:0;width:16px;height:16px;object-fit:contain;object-position:bottom;image-rendering:pixelated"/>
                    <img src="$src" style="position:absolute;left:24px;top:0;width:16px;height:16px;object-fit:cover;object-position:right;image-rendering:pixelated"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0, image[4, 4].toArgb())
        assertEquals(0xffff0000.toInt(), image[4, 12].toArgb())
        assertEquals(0xff0000ff.toInt(), image[12, 12].toArgb())
        assertEquals(0, image[23, 8].toArgb())
        assertEquals(0xff0000ff.toInt(), image[25, 8].toArgb())
    }

    @Test
    fun cssImagesKeepTheEmbeddedSvgRootAlignment() = svgRasterTest {
        val src = "data:image/svg+xml,%3Csvg width='8' height='8' viewBox='0 0 4 2'%3E%3Crect width='4' height='2' fill='lime'/%3E%3C/svg%3E"
        val image = pixels("""
            <image width="8" height="8" href="$src"/>
            <foreignObject x="12" width="12" height="12">
                <img xmlns="http://www.w3.org/1999/xhtml" src="$src" width="8" height="8"/>
            </foreignObject>
        """)
        assertEquals(0xff00ff00.toInt(), image[4, 1].toArgb())
        assertEquals(0, image[16, 1].toArgb())
        assertEquals(0xff00ff00.toInt(), image[16, 4].toArgb())
        assertEquals(0, image[16, 7].toArgb())
    }

    @Test
    fun urlBackgroundPositionsAndRepeatsWithinTheBox() = svgRasterTest {
        val src = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAIAAAB7QOjdAAAADUlEQVR4nGP4zwAE/wEHAAH/4iOeWQAAAABJRU5ErkJggg=="
        val image = pixels("""
            <foreignObject width="32" height="16">
                <div xmlns="http://www.w3.org/1999/xhtml" style="width:32px;height:16px;
                    background:lime url('$src') left bottom / 8px 4px repeat-x;image-rendering:pixelated"/>
            </foreignObject>
        """)
        assertEquals(0xff00ff00.toInt(), image[2, 10].toArgb())
        assertEquals(0xffff0000.toInt(), image[2, 14].toArgb())
        assertEquals(0xff0000ff.toInt(), image[6, 14].toArgb())
        assertEquals(0xffff0000.toInt(), image[10, 14].toArgb())
        assertEquals(0, image[32, 14].toArgb())
    }

    @Test
    fun backgroundLayersPaintFirstImageOnTopAndRepeatShortPropertyLists() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="32" height="16">
                <div xmlns="http://www.w3.org/1999/xhtml" style="width:32px;height:16px;
                    background:linear-gradient(red,red) left top / 8px 4px no-repeat,
                        lime linear-gradient(blue,blue) left top / 16px 8px no-repeat;
                    background-position:right bottom"/>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[27, 14].toArgb())
        assertEquals(0xff0000ff.toInt(), image[19, 10].toArgb())
        assertEquals(0xff00ff00.toInt(), image[4, 4].toArgb())
    }

    @Test
    fun backgroundUsesSeparatePositioningAndPaintingBoxes() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="32" height="16">
                <div xmlns="http://www.w3.org/1999/xhtml" style="width:16px;height:8px;padding:3px;border:1px solid blue;
                    background:lime linear-gradient(red,red) left top / 5px 5px no-repeat padding-box content-box"/>
            </foreignObject>
        """)
        assertEquals(0xff0000ff.toInt(), image[0, 4].toArgb())
        assertEquals(0, image[2, 4].toArgb())
        assertEquals(0xffff0000.toInt(), image[4, 4].toArgb())
        assertEquals(0xff00ff00.toInt(), image[6, 4].toArgb())
    }

    @Test
    fun percentageGeometryTransformsAndClipsPrefixedXhtml() = svgRasterTest {
        val image = pixels("""
            <foreignObject xmlns:h="http://www.w3.org/1999/xhtml" transform="translate(2 1)"
                           style="x:25%;y:10%;width:50%;height:40%">
                <rect width="40" height="40" fill="red"/>
                <h:div style="background:lime;width:150%;height:100%"/>
            </foreignObject>
            <foreignObject width="0" height="20" overflow="visible">
                <div xmlns="http://www.w3.org/1999/xhtml" style="background:red;width:20px;height:20px"/>
            </foreignObject>
        """, viewBox = "0 0 32 20")
        assertEquals(0xff00ff00.toInt(), image[22, 8].toArgb())
        assertEquals(0xff00ff00.toInt(), image[51, 21].toArgb())
        assertEquals(0, image[52, 20].toArgb())
        assertEquals(0, image[22, 22].toArgb())
        assertEquals(0, image[3, 3].toArgb())
    }

    @Test
    fun positioningRectangleDefinesTransformOriginAndObjectBoundingBoxClip() = svgRasterTest {
        val image = pixels("""
            <defs><clipPath id="half" clipPathUnits="objectBoundingBox"><rect width=".5" height="1"/></clipPath></defs>
            <foreignObject x="10" y="2" width="20" height="10" clip-path="url(#half)"
                           style="transform-origin:center;transform-box:fill-box;transform:scale(2)">
                <div xmlns="http://www.w3.org/1999/xhtml" style="height:100%;background:lime"/>
            </foreignObject>
            <g opacity=".5">
                <foreignObject x="20" y="20" width="12" height="10" overflow="visible">
                    <div xmlns="http://www.w3.org/1999/xhtml" style="width:200%;height:100%;background:blue"/>
                </foreignObject>
            </g>
        """)
        assertEquals(0xff00ff00.toInt(), image[4, 4].toArgb())
        assertEquals(0xff00ff00.toInt(), image[18, 15].toArgb())
        assertEquals(0, image[22, 4].toArgb())
        val overflow = image[38, 24].toArgb()
        assertTrue(overflow ushr 24 in 127..128)
        assertEquals(0xff, overflow and 0xffffff)
        assertEquals(0, image[45, 24].toArgb())
    }

    @Test
    fun xhtmlCascadePositionsBoxesAndEmbeddedSvg() = svgRasterTest {
        val image = pixels("""
            <style>
                .panel { position:relative; box-sizing:border-box; width:24px; height:20px;
                         padding:2px; border:2px solid blue; background-color:lime }
                #anchored { position:absolute; right:3px; bottom:2px; width:8px; height:5px; background:red }
            </style>
            <foreignObject x="8" y="4" width="32" height="25">
                <div xmlns="http://www.w3.org/1999/xhtml" class="panel">
                    <svg xmlns="http://www.w3.org/2000/svg" width="5" height="5" viewBox="0 0 1 1">
                        <rect width="1" height="1" fill="yellow"/>
                    </svg>
                    <div id="anchored"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xff0000ff.toInt(), image[8, 7].toArgb())
        assertEquals(0xffffff00.toInt(), image[13, 9].toArgb())
        assertEquals(0xff00ff00.toInt(), image[18, 9].toArgb())
        assertEquals(0xffff0000.toInt(), image[20, 16].toArgb())
        assertEquals(0, image[33, 16].toArgb())
    }

    @Test
    fun inlineStylingWrapAndBreaksContributeToBlockHeight() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="24" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="width:16px;font:8px/10px monospace;color:blue">AA <span style="color:red">BBB</span><br/>CCC</div>
                <div xmlns="http://www.w3.org/1999/xhtml" style="height:3px;background:lime"/>
            </foreignObject>
        """)
        fun hasInk(top: Int, bottom: Int, rgb: Int) = (top until bottom).any { y ->
            (0 until 16).any { x ->
                val pixel = image[x, y].toArgb()
                pixel ushr 24 > 100 && (pixel and 0xffffff) == rgb
            }
        }
        assertTrue(hasInk(0, 10, 0x0000ff))
        assertTrue(hasInk(10, 20, 0xff0000))
        assertTrue(hasInk(20, 30, 0x0000ff))
        assertEquals(0xff00ff00.toInt(), image[20, 31].toArgb())
        assertEquals(0, image[20, 33].toArgb())
    }

    @Test
    fun flexRowsWrapWithIndependentGapsAndAlignment() = svgRasterTest {
        val image = pixels("""
            <style>
                @supports (display: flex) and (gap: 3px 4px) {
                    .row { display:flex; flex-flow:row wrap; width:34px; height:28px; padding:2px;
                           gap:3px 4px; justify-content:space-between; align-items:center; align-content:space-between }
                }
            </style>
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" class="row">
                    <span style="width:10px;height:6px;background:red"/>
                    <span style="width:12px;height:10px;background:lime"/>
                    <span style="width:10px;height:6px;background:blue"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[3, 5].toArgb())
        assertEquals(0, image[3, 3].toArgb())
        assertEquals(0xff00ff00.toInt(), image[25, 3].toArgb())
        assertEquals(0, image[15, 5].toArgb())
        assertEquals(0, image[3, 23].toArgb())
        assertEquals(0xff0000ff.toInt(), image[3, 25].toArgb())
    }

    @Test
    fun reversedFlexColumnsWrapFromTheCrossEnd() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml"
                     style="display:flex;width:24px;height:26px;flex-flow:wrap-reverse column-reverse;gap:2px 3px;
                            justify-content:flex-end;align-content:flex-start;align-items:flex-end">
                    <span style="width:8px;height:10px;background:red"/>
                    <span style="width:4px;height:10px;background:lime"/>
                    <span style="width:8px;height:10px;background:blue"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[21, 15].toArgb())
        assertEquals(0, image[17, 11].toArgb())
        assertEquals(0xff00ff00.toInt(), image[17, 4].toArgb())
        assertEquals(0, image[21, 4].toArgb())
        assertEquals(0xff0000ff.toInt(), image[7, 4].toArgb())
        assertEquals(0, image[14, 4].toArgb())
    }

    @Test
    fun inlineFlexUsesItsContentWidthAndKeepsPositionedDescendantsAnchored() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="position:relative">
                    <span style="display:inline-flex;height:12px;gap:4px;justify-content:center">
                        <span style="display:none;width:24px;height:24px;background:purple"/>
                        <span style="width:6px;background:red"/>
                        <span style="width:8px;background:blue">
                            <span style="position:absolute;left:2px;top:14px;width:3px;height:3px;background:lime"/>
                        </span>
                    </span><span style="display:inline-block;width:4px;height:4px;background:yellow"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[3, 10].toArgb())
        assertEquals(0, image[7, 10].toArgb())
        assertEquals(0xff0000ff.toInt(), image[13, 10].toArgb())
        assertTrue((0 until 12).any { image[19, it].toArgb() == 0xffffff00.toInt() })
        assertEquals(0xff00ff00.toInt(), image[3, 15].toArgb())
        assertEquals(0, image[13, 15].toArgb())
    }

    @Test
    fun flexFreeSpaceResizesItemsBeforePlacement() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="display:flex;width:30px;height:6px;gap:2px">
                    <span style="width:8px;flex-grow:1;background:red"/>
                    <span style="width:8px;flex-grow:2;background:blue"/>
                </div>
                <div xmlns="http://www.w3.org/1999/xhtml" style="display:flex;width:26px;height:6px;gap:2px">
                    <span style="width:16px;min-width:14px;background:lime"/>
                    <span style="width:16px;background:yellow"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[11, 3].toArgb())
        assertEquals(0, image[12, 3].toArgb())
        assertEquals(0xff0000ff.toInt(), image[14, 3].toArgb())
        assertEquals(0xff0000ff.toInt(), image[29, 3].toArgb())
        assertEquals(0xff00ff00.toInt(), image[13, 9].toArgb())
        assertEquals(0, image[15, 9].toArgb())
        assertEquals(0xffffff00.toInt(), image[16, 9].toArgb())
        assertEquals(0, image[26, 9].toArgb())
    }

    @Test
    fun flexIncludesAnonymousTextAndAlignsAnItemWithAnAutoMargin() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml"
                     style="display:flex;width:30px;height:12px;font:8px/10px monospace;color:red;align-items:center">AA<span style="display:contents">
                    <span style="width:6px;height:4px;align-self:flex-end;margin-left:auto;background:blue"/>
                </span></div>
            </foreignObject>
        """)
        assertTrue((1 until 11).any { y -> (0 until 12).any { x ->
            val color = image[x, y].toArgb()
            color ushr 24 > 100 && (color and 0xffffff) == 0xff0000
        } })
        assertEquals(0, image[23, 9].toArgb())
        assertEquals(0, image[25, 7].toArgb())
        assertEquals(0xff0000ff.toInt(), image[25, 9].toArgb())
    }

    @Test
    fun gridSizesTracksAndPlacesSpansBeforeAutoPlacedItems() = svgRasterTest {
        val image = pixels("""
            <style>
                @supports (display: grid) and (grid-template-columns: minmax(10px, 10px) 1fr 2fr) {
                    .grid { display:grid; position:relative; width:54px; height:24px;
                            grid-template-columns:minmax(10px, 10px) 1fr 2fr; grid-template-rows:8px 1fr; gap:2px 4px }
                }
            </style>
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" class="grid">
                    <span style="background:blue"/>
                    <span style="grid-column:-2 / -1;grid-row:1 / 3;background:red"/>
                    <span style="grid-column:1 / span 2;grid-row:1;background:lime"/>
                    <span style="float:right;background:yellow"/>
                    <span style="position:absolute;grid-area:2 / 2 / 3 / 3;left:1px;top:2px;width:2px;height:3px;background:white"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xff00ff00.toInt(), image[12, 4].toArgb())
        assertEquals(0xffff0000.toInt(), image[36, 9].toArgb())
        assertEquals(0, image[8, 9].toArgb())
        assertEquals(0, image[27, 14].toArgb())
        assertEquals(0xff0000ff.toInt(), image[8, 14].toArgb())
        assertEquals(0xffffff00.toInt(), image[21, 14].toArgb())
        assertEquals(0xffffffff.toInt(), image[15, 13].toArgb())
    }

    @Test
    fun denseGridBackfillsHolesAndCyclesImplicitRowSizes() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="display:grid;grid-template-columns:repeat(3, 8px);
                    grid-auto-rows:5px 7px;grid-auto-rows:2px -1px;grid-auto-flow:dense;gap:1px">
                    <span style="grid-column:span 2;background:red"/>
                    <span style="background:yellow;order:2"/>
                    <span style="grid-column:span 2;background:blue"/>
                    <span style="background:lime"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[8, 3].toArgb())
        assertEquals(0xff00ff00.toInt(), image[21, 3].toArgb())
        assertEquals(0, image[3, 5].toArgb())
        assertEquals(0xff0000ff.toInt(), image[9, 11].toArgb())
        assertEquals(0xffffff00.toInt(), image[21, 11].toArgb())
        assertEquals(0, image[21, 13].toArgb())
    }

    @Test
    fun inlineGridUsesNamedAreasAndAlignsItemsInRtl() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml">
                    <span style="display:inline-grid;direction:rtl;
                        grid-template:'title title' 6px 'nav .' 8px / [leading] 8px [divider] 12px [trailing]">
                        <span style="grid-area:title;background:red"/>
                        <span style="grid-area:nav;background:blue"/>
                        <span style="grid-column:divider / trailing;grid-row:-2;place-self:center end;
                                     width:4px;height:4px;background:lime"/>
                    </span><span style="display:inline-block;width:4px;height:4px;background:yellow"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[18, 3].toArgb())
        assertEquals(0xff0000ff.toInt(), image[14, 9].toArgb())
        assertEquals(0xff00ff00.toInt(), image[2, 9].toArgb())
        assertEquals(0, image[6, 9].toArgb())
        assertEquals(0, image[2, 7].toArgb())
        assertTrue((0 until 14).any { image[22, it].toArgb() == 0xffffff00.toInt() })
    }

    @Test
    fun columnGridFillsTheLeadingImplicitTrackBeforeMovingToTheNextColumn() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="display:grid;grid:auto-flow / 8px;
                    grid-template-rows:6px 6px;grid-auto-columns:4px 6px;grid-auto-flow:column">
                    <span style="grid-column:-3 / -2;grid-row:1;background:red"/>
                    <span style="background:blue"/>
                    <span style="background:lime"/>
                    <span style="background:yellow"/>
                    <span style="background:purple"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[5, 3].toArgb())
        assertEquals(0xff0000ff.toInt(), image[5, 9].toArgb())
        assertEquals(0xff00ff00.toInt(), image[7, 3].toArgb())
        assertEquals(0xffffff00.toInt(), image[7, 9].toArgb())
        assertEquals(0xff800080.toInt(), image[16, 3].toArgb())
        assertEquals(0, image[19, 3].toArgb())
    }

    @Test
    fun floatsShortenLinesAndIndependentBlocksUntilClearance() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="display:flow-root;width:36px">
                    <span style="float:left;width:12px;height:12px;margin:0 2px 2px;background:red"/>
                    <span style="float:right;width:10px;height:6px;margin-right:2px;background:blue"/>
                    <div style="display:flow-root;height:4px;background:lime"/>
                    <span style="display:inline-block;width:10px;height:3px;background:yellow"/>
                    <p style="clear:left;margin:1px 0 0;height:3px;background:purple"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[4, 3].toArgb())
        assertEquals(0, image[15, 3].toArgb())
        assertEquals(0xff00ff00.toInt(), image[20, 2].toArgb())
        assertEquals(0xff0000ff.toInt(), image[31, 3].toArgb())
        assertEquals(0, image[20, 5].toArgb())
        assertEquals(0xffffff00.toInt(), image[24, 7].toArgb())
        assertEquals(0, image[20, 13].toArgb())
        assertEquals(0xff800080.toInt(), image[4, 15].toArgb())
    }

    @Test
    fun floatShortensTheFirstTextLineAndTheNextLineReclaimsItsWidth() = svgRasterTest {
        val image = pixels("""
            <defs>
                <font horiz-adv-x="10">
                    <font-face font-family="FloatFixture" units-per-em="10" ascent="8" descent="2"/>
                    <glyph unicode="A" d="M0 0H8V6H0Z"/>
                    <glyph unicode=" " horiz-adv-x="4"/>
                </font>
            </defs>
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="width:44px;font:10px/10px FloatFixture"><span
                    style="float:left;width:22px;height:10px;background:red"/>A A A A</div>
            </foreignObject>
        """)
        fun black(left: Int, right: Int, top: Int, bottom: Int) = (top until bottom).any { y ->
            (left until right).any { x ->
                val color = image[x, y].toArgb()
                color != 0 && color and 0xffffff == 0
            }
        }
        assertTrue(black(22, 33, 0, 10))
        assertTrue(black(0, 10, 10, 20))
        assertTrue(black(32, 44, 10, 20))
        assertTrue(!black(0, 44, 20, 40))
    }

    @Test
    fun floatsShareNormalBlockContextAndStayInsideFlowRoot() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="display:flow-root;width:30px;background:lime">
                    <span style="float:left;width:18px;height:6px;background:red"/>
                    <span style="float:right;width:16px;height:4px;background:blue"/>
                    <div><span style="float:left;clear:both;width:8px;height:3px;background:purple"/></div>
                </div>
                <div xmlns="http://www.w3.org/1999/xhtml" style="width:30px;height:4px;background:yellow"/>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[2, 3].toArgb())
        assertEquals(0xff00ff00.toInt(), image[24, 3].toArgb())
        assertEquals(0xff0000ff.toInt(), image[24, 8].toArgb())
        assertEquals(0xff800080.toInt(), image[2, 11].toArgb())
        assertEquals(0xffffff00.toInt(), image[2, 14].toArgb())
    }

    @Test
    fun doubleBordersExposeBackgroundBetweenTheTwoBands() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml"
                    style="width:20px;height:10px;border:6px double red;background:lime"/>
            </foreignObject>
        """)
        for (y in listOf(1, 5)) assertEquals(0xffff0000.toInt(), image[16, y].toArgb())
        assertEquals(0xff00ff00.toInt(), image[16, 3].toArgb())
        for (x in listOf(1, 5, 26, 30)) assertEquals(0xffff0000.toInt(), image[x, 10].toArgb())
        for (x in listOf(3, 28)) assertEquals(0xff00ff00.toInt(), image[x, 10].toArgb())
        assertEquals(0, image[32, 10].toArgb())
    }

    @Test
    fun patternedBordersKeepTheirGapsAndRoundDots() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="width:32px;height:10px;background:lime;
                    border-top:2px dashed red;border-bottom:4px dotted blue"/>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[2, 0].toArgb())
        assertEquals(0xff00ff00.toInt(), image[9, 0].toArgb())
        assertEquals(0xffff0000.toInt(), image[13, 0].toArgb())
        assertEquals(0xff0000ff.toInt(), image[2, 13].toArgb())
        assertEquals(0xff00ff00.toInt(), image[6, 13].toArgb())
        assertTrue(image[0, 12].toArgb() != 0xff0000ff.toInt())
    }

    @Test
    fun collapsedDashedBorderBeatsEqualDottedAndDoesNotRestartAtEachColumn() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <table xmlns="http://www.w3.org/1999/xhtml"
                    style="width:32px;table-layout:fixed;border-collapse:collapse;background:yellow">
                    <col width="16"/><col width="16"/>
                    <tr height="8" style="border-bottom:2px dashed red"><td style="border-bottom:2px dotted blue"/><td/></tr>
                    <tr height="8"><td/><td/></tr>
                </table>
            </foreignObject>
        """)
        for (x in listOf(2, 12, 16, 24, 29)) assertEquals(0xffff0000.toInt(), image[x, 7].toArgb())
        for (x in listOf(9, 21)) assertEquals(0xffffff00.toInt(), image[x, 7].toArgb())
    }

    @Test
    fun collapsedDoubleBeatsEqualSolidButLosesToWiderSolid() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <table xmlns="http://www.w3.org/1999/xhtml"
                    style="width:32px;table-layout:fixed;border-collapse:collapse;background:yellow">
                    <col width="16"/><col width="16"/>
                    <tr height="8"><td style="border-right:6px solid blue"/><td style="border-left:6px double red"/></tr>
                    <tr height="8"><td style="border-right:8px solid lime"/><td style="border-left:6px double red"/></tr>
                </table>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[13, 4].toArgb())
        assertEquals(0xffffff00.toInt(), image[16, 4].toArgb())
        assertEquals(0xffff0000.toInt(), image[18, 4].toArgb())
        for (x in 12..19) assertEquals(0xff00ff00.toInt(), image[x, 12].toArgb())
        assertEquals(0xffffff00.toInt(), image[20, 12].toArgb())
    }

    @Test
    fun reliefBordersShadeOppositeSidesWithoutChangingTheirAlpha() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="width:16px;height:8px;
                    border:6px groove rgba(120,120,120,.5);border-left-style:outset;border-right-style:inset"/>
            </foreignObject>
        """)
        val dark = 0x80505050.toInt()
        val light = 0x80a5a5a5.toInt()
        assertEquals(dark, image[14, 1].toArgb())
        assertEquals(light, image[14, 4].toArgb())
        assertEquals(light, image[14, 18].toArgb())
        assertEquals(dark, image[14, 15].toArgb())
        assertEquals(light, image[1, 10].toArgb())
        assertEquals(light, image[26, 10].toArgb())
    }

    @Test
    fun collapsedOutsetAndInsetUseGrooveAndRidgeShadingAfterConflictResolution() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <table xmlns="http://www.w3.org/1999/xhtml" style="width:32px;table-layout:fixed;border-collapse:collapse">
                    <col width="16"/><col width="16"/>
                    <tr height="8"><td style="border-right:6px groove red"/><td style="border-left:6px outset rgb(120,120,120)"/></tr>
                    <tr height="8"><td style="border-right:6px inset rgb(120,120,120)"/><td/></tr>
                </table>
            </foreignObject>
        """)
        val dark = 0xff505050.toInt()
        val light = 0xffa5a5a5.toInt()
        assertEquals(dark, image[14, 4].toArgb())
        assertEquals(light, image[17, 4].toArgb())
        assertEquals(light, image[14, 12].toArgb())
        assertEquals(dark, image[17, 12].toArgb())
    }

    @Test
    fun collapsedBordersShareSpaceAndKeepTheWiderBorder() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="border-collapse:collapse">
                    <table style="width:32px;height:14px;table-layout:fixed;border-spacing:9px;border:2px solid black">
                        <col width="15"/><col width="15"/>
                        <tr><td style="padding:0;border-right:2px solid red;background:yellow"/>
                            <td style="padding:0;border-left:4px solid blue;background:aqua;alignment-baseline:baseline">
                                <div style="width:2px;height:3px;background:lime"/>
                            </td></tr>
                    </table>
                </div>
            </foreignObject>
        """)
        assertEquals(0xff000000.toInt(), image[0, 0].toArgb())
        assertEquals(0xffffff00.toInt(), image[13, 6].toArgb())
        assertEquals(0xff0000ff.toInt(), image[14, 6].toArgb())
        assertEquals(0xff0000ff.toInt(), image[17, 6].toArgb())
        assertEquals(0xff00ff00.toInt(), image[18, 2].toArgb())
        assertEquals(0xff00ffff.toInt(), image[20, 6].toArgb())
        assertEquals(0, image[32, 6].toArgb())
    }

    @Test
    fun translucentCollapsedBordersKeepOneAlphaAtJunctions() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <table xmlns="http://www.w3.org/1999/xhtml" style="width:32px;table-layout:fixed;border-collapse:collapse">
                    <col style="width:16px;border-right:4px solid rgba(255,0,0,.5)"/><col width="16"/>
                    <tr height="8" style="border-bottom:4px solid rgba(255,0,0,.5)"><td/><td/></tr>
                    <tr height="8"><td/><td/></tr>
                </table>
            </foreignObject>
        """)
        assertEquals(0x80ff0000.toInt(), image[16, 4].toArgb())
        assertEquals(0x80ff0000.toInt(), image[6, 7].toArgb())
        assertEquals(0x80ff0000.toInt(), image[16, 7].toArgb())
    }

    @Test
    fun collapsedBordersHonorSpansHiddenEdgesAndRtlTies() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <table xmlns="http://www.w3.org/1999/xhtml" dir="rtl"
                       style="width:32px;table-layout:fixed;border-collapse:collapse;background:white">
                    <col style="width:16px;border-left:4px solid red"/><col width="16"/>
                    <tr height="8"><td colspan="2" style="padding:0;background:yellow"/></tr>
                    <tr height="8"><td style="padding:0;border-left:hidden"/><td style="padding:0;border-right:6px solid green"/></tr>
                    <tr height="8"><td style="padding:0;border-left:4px solid blue"/><td style="padding:0;border-right:4px solid lime"/></tr>
                </table>
            </foreignObject>
        """)
        assertEquals(0xffffff00.toInt(), image[16, 4].toArgb())
        assertEquals(0xffffffff.toInt(), image[16, 12].toArgb())
        assertEquals(0xff0000ff.toInt(), image[16, 20].toArgb())
        assertEquals(0xff0000ff.toInt(), image[14, 20].toArgb())
        assertEquals(0xffffffff.toInt(), image[13, 20].toArgb())
    }

    @Test
    fun captionsFlowOutsideTheTableBackgroundBorderAndClip() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml">
                    <table style="width:28px;height:16px;caption-side:bottom;border:2px solid red;
                            border-spacing:0;overflow:hidden;background:lime">
                        <caption style="height:5px;background:blue"/>
                        <caption style="height:4px;caption-side:top"/>
                        <tr><td style="padding:0"/></tr>
                        <caption style="height:3px"/>
                    </table>
                    <div style="height:3px;background:yellow"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0, image[0, 2].toArgb())
        assertEquals(0xffff0000.toInt(), image[0, 5].toArgb())
        assertEquals(0xff00ff00.toInt(), image[8, 10].toArgb())
        assertEquals(0xffff0000.toInt(), image[31, 22].toArgb())
        assertEquals(0xff0000ff.toInt(), image[31, 25].toArgb())
        assertEquals(0, image[31, 30].toArgb())
        assertEquals(0xffffff00.toInt(), image[31, 33].toArgb())
    }

    @Test
    fun cellsAlignContentAtTheTopMiddleAndBottom() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <table xmlns="http://www.w3.org/1999/xhtml" style="width:24px;table-layout:fixed;border-spacing:0">
                    <col width="8"/><col width="8"/><col width="8"/>
                    <tr height="12">
                        <td style="padding:0;vertical-align:top"><div style="height:2px;background:red"/></td>
                        <td style="padding:0;vertical-align:bottom;vertical-align:middle"><div style="height:2px;background:lime"/></td>
                        <td style="padding:0;vertical-align:var(--at);--at:bottom"><div style="height:2px;background:blue"/></td>
                    </tr>
                </table>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[4, 1].toArgb())
        assertEquals(0, image[4, 5].toArgb())
        assertEquals(0xff00ff00.toInt(), image[12, 5].toArgb())
        assertEquals(0, image[12, 10].toArgb())
        assertEquals(0xff0000ff.toInt(), image[20, 10].toArgb())
        assertEquals(0, image[20, 5].toArgb())
    }

    @Test
    fun tableUsesColumnWidthsAndKeepsCaptionsAndSectionsInFlow() = svgRasterTest {
        val image = pixels("""
            <style>td, th { padding:0 }</style>
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml">
                    <table width="52" style="width:40px;border-spacing:2px 3px;background:yellow">
                        <caption style="height:4px;background:black"/>
                        <colgroup><col width="10"/><col style="width:12px"/><col/></colgroup>
                        <tfoot><tr height="4"><td colspan="3" style="background:blue"/></tr></tfoot>
                        <tbody>
                            <tr style="height:6px">
                                <td style="background:red"/><td style="background:lime"/><td style="background:aqua"/>
                            </tr>
                        </tbody>
                        <thead><tr height="3"><th colspan="3" style="background:fuchsia"/></tr></thead>
                    </table>
                    <div style="height:3px;background:silver"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xff000000.toInt(), image[20, 1].toArgb())
        assertEquals(0xffff00ff.toInt(), image[20, 8].toArgb())
        assertEquals(0xffffff00.toInt(), image[6, 11].toArgb())
        assertEquals(0xffff0000.toInt(), image[11, 15].toArgb())
        assertEquals(0xffffff00.toInt(), image[12, 15].toArgb())
        assertEquals(0xff00ff00.toInt(), image[25, 15].toArgb())
        assertEquals(0xff00ffff.toInt(), image[28, 15].toArgb())
        assertEquals(0, image[40, 15].toArgb())
        assertEquals(0xff0000ff.toInt(), image[20, 24].toArgb())
        assertEquals(0xffc0c0c0.toInt(), image[48, 30].toArgb())
    }

    @Test
    fun rowAndColumnSpansShareTracksAndStopAtRowGroupBoundaries() = svgRasterTest {
        val image = pixels("""
            <style>td { padding:0 }</style>
            <foreignObject width="64" height="40">
                <table xmlns="http://www.w3.org/1999/xhtml" style="width:36px;border-spacing:0">
                    <colgroup span="3" width="12"/>
                    <tbody>
                        <tr style="height:6px">
                            <td rowspan="0" style="background:red">
                                <div style="width:4px;height:4px;background:white"/>
                            </td>
                            <td colspan="2" style="background:lime"/>
                        </tr>
                        <tr style="height:6px;background:fuchsia">
                            <td hidden="hidden" style="background:black"/>
                            <td style="background:blue"/><td style="background:yellow"/>
                        </tr>
                    </tbody>
                    <tbody><tr style="height:4px"><td colspan="3" style="background:aqua"/></tr></tbody>
                </table>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[1, 3].toArgb())
        assertEquals(0xffffffff.toInt(), image[1, 5].toArgb())
        assertEquals(0xff00ff00.toInt(), image[12, 3].toArgb())
        assertEquals(0xff00ff00.toInt(), image[35, 3].toArgb())
        assertEquals(0xffff0000.toInt(), image[11, 9].toArgb())
        assertEquals(0xff0000ff.toInt(), image[12, 9].toArgb())
        assertEquals(0xffffff00.toInt(), image[24, 9].toArgb())
        assertEquals(0xff00ffff.toInt(), image[1, 13].toArgb())
        assertEquals(0, image[36, 13].toArgb())
    }

    @Test
    fun inlineTableFitsCellContentAndPlacesRtlColumns() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml">
                    <span style="display:inline-block;width:4px;height:4px;background:lime"/>
                    <table dir="rtl" style="display:inline-table;border-spacing:0">
                        <tr>
                            <td style="padding:0"><div style="width:9px;height:5px;background:red"/></td>
                            <td style="padding:0;width:7px;background:blue"/>
                        </tr>
                    </table>
                    <span style="display:inline-block;width:4px;height:4px;background:yellow"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xff00ff00.toInt(), image[3, 2].toArgb())
        assertEquals(0xff0000ff.toInt(), image[4, 2].toArgb())
        assertEquals(0xff0000ff.toInt(), image[10, 2].toArgb())
        assertEquals(0xffff0000.toInt(), image[11, 2].toArgb())
        assertEquals(0xffff0000.toInt(), image[19, 2].toArgb())
        assertEquals(0xffffff00.toInt(), image[20, 2].toArgb())
    }

    @Test
    fun autoTablePreservesMinimumContentWidthsWhenRequestedWidthIsTooSmall() = svgRasterTest {
        val image = pixels("""
            <style>td { padding:0 }</style>
            <foreignObject width="64" height="40">
                <table xmlns="http://www.w3.org/1999/xhtml" style="width:20px;border-spacing:0">
                    <tr>
                        <td style="background:red"><div style="width:18px;height:6px"/></td>
                        <td style="background:blue"><div style="width:12px;height:6px"/></td>
                    </tr>
                </table>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[17, 2].toArgb())
        assertEquals(0xff0000ff.toInt(), image[18, 2].toArgb())
        assertEquals(0xff0000ff.toInt(), image[29, 2].toArgb())
        assertEquals(0, image[30, 2].toArgb())
    }

    @Test
    fun fixedTableUsesColumnHintsThenFirstRowWidths() = svgRasterTest {
        val image = pixels("""
            <style>td { padding:0 }</style>
            <foreignObject width="64" height="40">
                <table xmlns="http://www.w3.org/1999/xhtml" style="table-layout:fixed;width:40px;border-spacing:0">
                    <colgroup><col style="width:25%"/><col/><col/></colgroup>
                    <tr height="5">
                        <td style="width:20px;background:red"/>
                        <td style="width:14px;background:lime"/>
                        <td style="background:blue"/>
                    </tr>
                    <tr height="5">
                        <td style="background:yellow"/>
                        <td style="width:50px;background:fuchsia"/>
                        <td style="background:aqua"/>
                    </tr>
                </table>
            </foreignObject>
        """)
        assertEquals(0xffff0000.toInt(), image[9, 2].toArgb())
        assertEquals(0xff00ff00.toInt(), image[10, 2].toArgb())
        assertEquals(0xff0000ff.toInt(), image[24, 2].toArgb())
        assertEquals(0xffffff00.toInt(), image[9, 7].toArgb())
        assertEquals(0xffff00ff.toInt(), image[23, 7].toArgb())
        assertEquals(0xff00ffff.toInt(), image[24, 7].toArgb())
        assertEquals(0, image[40, 7].toArgb())
    }

    @Test
    fun cssGradientAndDataImagePaintInTheSameForeignViewport() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="20" height="20" requiredExtensions="http://www.w3.org/1999/xhtml">
                <div xmlns="http://www.w3.org/1999/xhtml" style="height:6px;background:linear-gradient(90deg in srgb-linear, red, black)"/>
                <img xmlns="http://www.w3.org/1999/xhtml" width="5" height="5" src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC"/>
            </foreignObject>
        """)
        val midpoint = image[9, 3].toArgb()
        assertTrue((midpoint ushr 16 and 0xff) in 188..195)
        assertEquals(0xffff0000.toInt(), image[2, 8].toArgb())
    }

    @Test
    fun renderingSkipsInertForeignSubtreesAndPreservesSwitchFallback() = svgRasterTest {
        val image = pixels("""
            <switch>
                <foreignObject width="10" height="10" requiredExtensions="http://example.org/unsupported">
                    <div xmlns="http://www.w3.org/1999/xhtml" style="height:100%;background:red"/>
                </foreignObject>
                <rect width="10" height="10" fill="green"/>
            </switch>
            <switch>
                <foreignObject x="12" width="10" height="10" requiredExtensions="http://www.w3.org/1999/xhtml">
                    <div xmlns="http://www.w3.org/1999/xhtml" style="height:100%;background:blue">
                        <script style="display:block;height:100%;background:red">script</script>
                        <iframe style="display:block;height:100%;background:red"/>
                    </div>
                </foreignObject>
                <rect x="12" width="10" height="10" fill="red"/>
            </switch>
        """)
        assertEquals(0xff008000.toInt(), image[4, 4].toArgb())
        assertEquals(0xff0000ff.toInt(), image[16, 4].toArgb())
    }

    @Test
    fun xhtmlRemainsSubjectToAdmissionAndXmlWorkCaps() {
        fun parse(content: String, mode: SvgInput = SvgInput.Static): SvgDocument? {
            val bytes = """<svg xmlns="http://www.w3.org/2000/svg"><foreignObject width="20" height="20">
                <div xmlns="http://www.w3.org/1999/xhtml">$content</div>
            </foreignObject></svg>""".encodeToByteArray()
            return parseSvgInput(bytes, bytes.size, mode)
        }
        assertNotNull(parse("<span>content</span>"))
        assertNull(parse("<span>content</span>", SvgInput.Readme))
        val ignoredEvent = assertNotNull(parse("<span onclick='event'>content</span>"))
        val span = ignoredEvent.root.children.first { it.name == "foreignObject" }
            .children.first { it.name == "div" }
            .children.first { it.name == "span" }
        assertNull(span["onclick"])
        assertNull(parse("<span onclick='event'>content</span>", SvgInput.Readme))
        assertNull(parse("<span/>".repeat(2_046)))
    }

    @Test
    fun flexRespectsOrderAndStaticZIndex() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="display:flex;width:20px;height:8px">
                    <span style="order:2;width:10px;height:8px;background:red"/>
                    <span style="order:1;width:10px;height:8px;background:lime"/>
                </div>
                <div xmlns="http://www.w3.org/1999/xhtml" style="display:flex;width:20px;height:8px">
                    <span style="z-index:2;width:10px;height:8px;background:blue"/>
                    <span style="margin-left:-10px;width:10px;height:8px;background:yellow"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0xff00ff00.toInt(), image[4, 4].toArgb())
        assertEquals(0xffff0000.toInt(), image[14, 4].toArgb())
        assertEquals(0xff0000ff.toInt(), image[4, 12].toArgb())
    }

    @Test
    fun inlineElementsPaintBackgroundBorderAndPaddingWhileIgnoringWidthHeight() = svgRasterTest {
        val image = pixels("""
            <defs>
                <font horiz-adv-x="8">
                    <font-face font-family="InlineFixture" units-per-em="8" ascent="6" descent="2"/>
                    <glyph unicode="A" d="M1 0H7V6H1Z"/>
                </font>
            </defs>
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="font:8px/8px InlineFixture">
                    <mark>A</mark><span style="background:lime;border:2px solid red;padding:2px;width:40px;height:30px">A</span>
                </div>
            </foreignObject>
        """)
        assertEquals(0xffffff00.toInt(), image[0, 4].toArgb())
        assertEquals(0xffff0000.toInt(), image[9, 4].toArgb())
        assertEquals(0xff00ff00.toInt(), image[11, 4].toArgb())
        assertEquals(0, image[35, 4].toArgb())
        assertEquals(0, image[11, 20].toArgb())
    }

    @Test
    fun absolutePositionedElementCentersHorizontallyWithMarginAuto() = svgRasterTest {
        val image = pixels("""
            <foreignObject width="64" height="40">
                <div xmlns="http://www.w3.org/1999/xhtml" style="position:relative;width:30px;height:20px">
                    <div style="position:absolute;left:0;right:0;top:2px;width:10px;height:10px;margin:auto;background:lime"/>
                </div>
            </foreignObject>
        """)
        assertEquals(0, image[5, 6].toArgb())
        assertEquals(0xff00ff00.toInt(), image[15, 6].toArgb())
        assertEquals(0, image[25, 6].toArgb())
    }
}
