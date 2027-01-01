plugins {
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
}

kotlin {
    explicitApi()
    jvmToolchain(21)
    withSourcesJar(true)
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "io.github.yukonga.kanvassvg.coil3.compose"
        compileSdk {
            version = release(37) {
                minorApiLevel = 2
            }
        }
        minSdk = 29
    }

    jvm("desktop")
    iosArm64()
    iosSimulatorArm64()
    macosArm64()
    js { browser() }
    wasmJs { browser() }

    sourceSets {
        commonMain.dependencies {
            api(project(":kanvas-svg-coil3"))
            api(libs.coil3.compose.core)
            implementation(libs.compose.runtime)
        }
        named("desktopTest") {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.compose.foundation)
                implementation(libs.coroutines.swing)
            }
        }
    }
}
