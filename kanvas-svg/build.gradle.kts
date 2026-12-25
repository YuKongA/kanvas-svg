plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    explicitApi()
    jvmToolchain(21)
    withSourcesJar(true)
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "io.github.yukonga.kanvassvg"
        compileSdk {
            version = release(37) {
                minorApiLevel = 2
            }
        }
        minSdk = 29
        androidResources { enable = true }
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
            api(libs.compose.graphics)
            implementation(libs.compose.runtime)
            implementation(libs.imagekodec)
        }
        val skikoMain = create("skikoMain") {
            dependsOn(commonMain.get())
            dependencies {
                implementation(libs.compose.skiko)
                implementation(libs.compose.text)
                implementation(libs.skiko)
                implementation(libs.xmlutil.core)
            }
        }
        val skikoTest = create("skikoTest") {
            dependsOn(commonTest.get())
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.coroutines.test)
            }
        }
        val skikoHostTest = create("skikoHostTest") { dependsOn(skikoTest) }
        named("webTest") { dependsOn(skikoTest) }

        named("desktopMain") { dependsOn(skikoMain) }
        named("appleMain") { dependsOn(skikoMain) }
        named("webMain") { dependsOn(skikoMain) }

        named("desktopTest") { dependsOn(skikoHostTest) }
        named("appleTest") { dependsOn(skikoHostTest) }

        named("androidDeviceTest") {
            dependencies {
                implementation(libs.androidx.test.runner)
                implementation(libs.junit)
            }
        }
    }
}

val desktopTests = tasks.named<Test>("desktopTest")
val referenceRoot = providers.gradleProperty("svgReferenceRoot")
val referencePlan = providers.gradleProperty("svgReferencePlan")
val referenceViewport = providers.gradleProperty("svgReferenceViewport")
val referenceCaptures = providers.gradleProperty("svgReferenceCaptures")
val rootDirLayout = rootProject.layout.projectDirectory
tasks.register<JavaExec>("svgReferenceAudit") {
    group = "verification"
    description = "Compares local WPT or W3C SVG reference pairs, optionally using browser PNGs named <reference path>.png."
    val audit = layout.buildDirectory.file("reports/svg-reference-audit/results.tsv")
    dependsOn("desktopTestClasses")
    classpath(desktopTests.map { it.testClassesDirs }, desktopTests.map { it.classpath })
    javaLauncher.set(desktopTests.flatMap { it.javaLauncher })
    mainClass.set("io.github.yukonga.kanvassvg.SvgReferenceAuditKt")
    doFirst {
        val root = referenceRoot.orNull ?: error("Set -PsvgReferenceRoot to the local suite root")
        val plan = referencePlan.orNull ?: error("Set -PsvgReferencePlan to the inventory's TSV comparison plan")
        args(rootDirLayout.file(root).asFile.absolutePath, rootDirLayout.file(plan).asFile.absolutePath, audit.get().asFile.absolutePath)
        val viewport = referenceViewport.orNull
        viewport?.let { args(it) }
        referenceCaptures.orNull?.let {
            requireNotNull(viewport) { "Set -PsvgReferenceViewport to the browser capture viewport" }
            args(rootDirLayout.file(it).asFile.absolutePath)
        }
    }
}
