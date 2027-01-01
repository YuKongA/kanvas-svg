import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "io.github.yukonga.kanvassvg.example.shared"
        compileSdk {
            version = release(37) {
                minorApiLevel = 2
            }
        }
        minSdk = 29
    }

    jvm("desktop")

    js {
        outputModuleName = "kanvas-svg-example"
        browser {
            commonWebpackConfig {
                outputFileName = "example.js"
            }
        }
        binaries.executable()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName = "kanvas-svg-example"
        browser {
            commonWebpackConfig {
                outputFileName = "example.js"
            }
        }
        binaries.executable()
    }

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":kanvas-svg"))
            implementation(project(":kanvas-svg-coil3-compose"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.coroutines.core)
            implementation(libs.miuix.ui)
            implementation(libs.miuix.preference)
            implementation(libs.miuix.blur)
            implementation(libs.miuix.glass)
            implementation(libs.miuix.squircle)
            implementation(libs.miuix.icons.symbol)
        }

        named("desktopMain") {
            dependencies {
                implementation(libs.coroutines.swing)
            }
        }

        named("desktopTest") {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.coroutines.test)
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "io.github.yukonga.kanvassvg.example.MainKt"
        nativeDistributions {
            linux { iconFile.set(project.file("icons/kanvas.png")) }
            windows { iconFile.set(project.file("icons/kanvas.ico")) }
            macOS { iconFile.set(project.file("icons/kanvas.icns")) }
        }
    }
}
