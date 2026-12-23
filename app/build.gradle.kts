plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.fusioncam"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.fusioncam"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    val camerax = "1.6.2"
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.camera:camera-extensions:$camerax")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    testImplementation("junit:junit:4.13.2")
}

// Keep the packaged app offline: verify the *merged* debug manifest so a
// future library cannot silently add INTERNET permission through manifest
// merging. This check is part of the normal Gradle "check" lifecycle.
val verifyOfflineManifest by tasks.registering {
    group = "verification"
    description = "Verifies FusionCam's merged debug manifest does not request internet access."
    dependsOn("processDebugMainManifest")

    val mergedManifestDirectory =
        layout.buildDirectory.dir("intermediates/merged_manifest/debug")
    inputs.dir(mergedManifestDirectory)

    doLast {
        val root = mergedManifestDirectory.get().asFile
        val manifests = root.walkTopDown()
            .filter { it.isFile && it.name == "AndroidManifest.xml" }
            .toList()

        check(manifests.isNotEmpty()) {
            "Could not find the merged debug AndroidManifest.xml. Offline verification cannot be skipped."
        }

        val internetPermission = Regex(
            """<uses-permission(?:-sdk-23)?\\b[^>]*android:name\\s*=\\s*["']android\\.permission\\.INTERNET["']"""
        )
        val offenders = manifests.filter { manifest ->
            internetPermission.containsMatchIn(manifest.readText())
        }

        check(offenders.isEmpty()) {
            "FusionCam must remain offline. INTERNET permission was merged from: " +
                offenders.joinToString { it.relativeTo(root).path }
        }

        logger.lifecycle(
            "Offline manifest verification passed: no merged INTERNET permission."
        )
    }
}

tasks.named("check") {
    dependsOn(verifyOfflineManifest)
}
