package io.github.yukonga.kanvassvg

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SvgWoff2Test {
    @Test
    fun usesDirectorySizesWhenTheAdvisorySfntSizeUnderstatesExpansion() {
        val bytes = Base64.decode(squarePeriodWoff2).apply { fill(0, 16, 20) }
        assertNull(svgWebFontBytes(bytes, 512) { error("An oversized font must be rejected before charging") })
        assertNotNull(svgWebFontBytes(bytes, 4096) {})
    }

    @Test
    fun rejectsInvalidBase128TableLengthBeforePassingTheFontToTheBackend() {
        val bytes = Base64.decode(squarePeriodWoff2).apply { this[49] = 0x80.toByte() }
        assertNull(svgWebFontBytes(bytes, 4096) { error("An invalid directory must be rejected before charging") })
    }
}

// The TrueType fixture in SvgFontResolverTest compressed with the reference WOFF2 encoder.
internal val squarePeriodWoff2 = """
    d09GMgABAAAAAAE4AAoAAAAAAtwAAADwAAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAABmAANAocNgsGAAE2AiQDBgQg
    BYFSByAbOwIALgpsY8boxyPYrNlbQWg8izD+FA/x9/3O3Jm/rrxV+EEDiyTgBwABBvaodv6D55biqXXR31Ijyu7+
    dF/jaYQHyFL5P42jk+OIogOnLYYc4kA0S8Pmgec5/PAopezYRpl9hCriAD23AdyYZPeAPPkBACcADYk9LLBHnACl
    BG53HmsBoIFCoDAAFCBqNlhV9+EDCARv719n9g/OHgBAB+Rrg9RA8IPsdb4crAYie3QgmhKgAQBg6AUWNRGOQEez
    dER6onRh4Mj/y9CDXKCwehUuTKxxuYUancescO4ixttU43QZbFaMx3D3DkvnsQAA
""".filterNot(Char::isWhitespace)
