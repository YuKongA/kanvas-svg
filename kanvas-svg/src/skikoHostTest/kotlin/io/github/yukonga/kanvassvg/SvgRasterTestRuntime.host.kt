package io.github.yukonga.kanvassvg

import kotlinx.coroutines.test.TestResult

internal actual fun svgRasterTest(block: () -> Unit): TestResult = block()
