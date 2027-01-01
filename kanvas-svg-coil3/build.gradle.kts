plugins {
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
        namespace = "io.github.yukonga.kanvassvg.coil3"
        compileSdk {
            version = release(37) {
                minorApiLevel = 2
            }
        }
        minSdk = 29
        withDeviceTestBuilder {}.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }

    jvm("desktop")
    iosArm64()
    iosSimulatorArm64()
    macosArm64()
    js {
        browser { testTask { useKarma { useChromeHeadless() } } }
    }
    wasmJs {
        browser { testTask { useKarma { useChromeHeadless() } } }
    }
    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            api(project(":kanvas-svg"))
            api(libs.coil3.core)
            implementation(libs.coroutines.core)
        }
        val skikoMain = create("skikoMain") {
            dependsOn(commonMain.get())
            dependencies { implementation(libs.skiko) }
        }
        named("desktopMain") { dependsOn(skikoMain) }
        named("appleMain") { dependsOn(skikoMain) }
        named("webMain") { dependsOn(skikoMain) }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
        named("desktopTest") {
            kotlin.srcDir("src/jvmDecoderTest/kotlin")
            dependencies { implementation(libs.compose.skiko) }
        }
        named("androidDeviceTest") {
            kotlin.srcDir("src/jvmDecoderTest/kotlin")
            dependencies {
                implementation(kotlin("test-junit"))
                implementation(libs.coroutines.test)
                implementation(libs.androidx.test.runner)
                implementation(libs.junit)
            }
        }
    }
}
