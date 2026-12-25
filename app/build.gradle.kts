import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Jetpack Ink's native part for the JVM tests (testDebugUnitTest); there is one for Linux only.
val linux = System.getProperty("os.name") == "Linux"
val inkJvm: Configuration by configurations.creating { isTransitive = false }
val inkForJvm = tasks.register<Sync>("inkForJvm") {
    from({ inkJvm.map { zipTree(it) } }) {
        include("linux-x86_64/libink.so")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("ink-jvm"))
}

android {
    namespace = "com.tabpdf"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "io.github.itic1721.everyviewer"
        minSdk = 26
        targetSdk = 37
        versionCode = 24
        versionName = "1.2.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing from keystore.properties at the project root (never committed; see
    // keystore.properties.example). Without it, release builds are unsigned.
    val keystore = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
        Properties().apply { file.inputStream().use { load(it) } }
    }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "2g"
                test.maxParallelForks = providers.gradleProperty("jvmForks").getOrElse("4").toInt()
                test.useJUnit {
                    excludeCategories("com.tabpdf.NeedsDevice")
                    if (!linux) excludeCategories("com.tabpdf.NeedsInk")
                }
                if (linux) {
                    test.dependsOn(inkForJvm)
                    test.systemProperty("java.library.path", inkForJvm.get().destinationDir.path)
                }
                test.systemProperty("robolectric.graphicsMode", "NATIVE")
                // The test on a thread of its own beside the main one, as on a device.
                test.systemProperty("robolectric.looperMode", "INSTRUMENTATION_TEST")
                test.systemProperty("robolectric.enabledSdks", providers.gradleProperty("jvmSdk").getOrElse("35"))
                test.testLogging { events("passed", "skipped", "failed") }
            }
        }
    }
    sourceSets.getByName("test") {
        kotlin.srcDir("src/androidTest/java")
        java.srcDir("src/androidTest/java")
    }
    // Measuring device of .delusional/html-fidelity, compiled into the test APK only when asked for.
    if (providers.gradleProperty("htmlBench").isPresent) {
        sourceSets.getByName("androidTest").kotlin.srcDir("../.delusional/html-fidelity/bench/android")
        // Open time is measured on the release build.
        if (providers.gradleProperty("benchRelease").isPresent) testBuildType = "release"
        providers.gradleProperty("benchTiming").orNull?.let { sourceSets.getByName("androidTest").assets.srcDir(it) }
    }
}

ksp {
    // Schema snapshots per DB version, committed so future migrations can be verified.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.juniversalchardet)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.commonmark.ext.task.list.items)
    implementation(libs.commonmark.ext.autolink)
    implementation(libs.jsoup)
    implementation(libs.androidx.webkit)
    implementation(libs.hwplib)
    implementation(libs.androidsvg)
    implementation(libs.androidx.ink.authoring)
    implementation(libs.androidx.ink.brush)
    implementation(libs.androidx.ink.geometry)
    implementation(libs.androidx.ink.rendering)
    implementation(libs.androidx.ink.strokes)
    implementation(libs.androidx.ink.storage)
    debugImplementation(libs.androidx.compose.ui.tooling)
    inkJvm(libs.androidx.ink.nativeloader.jvm)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.runner)
    testImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
