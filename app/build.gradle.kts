plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.luinbytes.dynamicisland"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.luinbytes.dynamicisland"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.0"
    }

    // One debug key for every machine, so a build from CI or any computer installs over the last
    // one and keeps its settings. A debug key protects nothing; release signing stays separate.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric renders the scene on the JVM and needs the merged resources.
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // -Pisland.gallery writes PNGs of every sample state to build/island-gallery.
            test.systemProperty("island.gallery", providers.gradleProperty("island.gallery").isPresent.toString())
            test.systemProperty("island.gallery.dir", layout.buildDirectory.dir("island-gallery").get().asFile.path)
            // Optional comma separated preset names, to render part of the gallery.
            providers.gradleProperty("island.gallery.only").orNull?.let { test.systemProperty("island.gallery.only", it) }
            test.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            test.maxHeapSize = "1536m"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.02.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.foundation:foundation")

    testImplementation("junit:junit:4.13.2")
    testImplementation(composeBom)
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
}
