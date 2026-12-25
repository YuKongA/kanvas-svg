package io.github.yukonga.kanvassvg

import kotlin.js.ExperimentalWasmJsInterop
import kotlinx.coroutines.await
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import org.jetbrains.skiko.InternalSkikoApi
import org.jetbrains.skiko.wasm.awaitSkiko

@OptIn(InternalSkikoApi::class, ExperimentalWasmJsInterop::class)
internal actual fun svgRasterTest(block: () -> Unit): TestResult = runTest {
    awaitSkiko.await()
    block()
}
