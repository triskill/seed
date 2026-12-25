plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Compile the fixed PRoot mapping test only on explicit request. No service, legacy
// launcher, backend startup, personal application ID or general command interface.
val guestProbe = gradle.startParameter.projectProperties["fixtureGuest"] == "true"
val guestSources by tasks.registering(Sync::class) {
    from("../app/src/main/java") {
        include(listOf("NativeProot", "RuntimeExtractor", "RuntimeFilePermissions", "AssetSource",
            "AndroidAssetSource", "ExtractionProgress").map { "cz/trety/seed/runtime/$it.kt" })
    }
    from("../runtime-companion/src/debug/java") {
        include("cz/trety/seed/probe/ProtectedGuest.kt", "cz/trety/seed/probe/ProbeProcessRunner.kt")
    }
    into(layout.buildDirectory.dir("guestSources"))
}

android {
    namespace = "cz.trety.seed.fixture.client"
    compileSdk = 36
    defaultConfig {
        applicationId = "cz.trety.seed.fixture.client"
        versionCode = 1
        minSdk = 30
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    if (guestProbe) {
        packaging.jniLibs.useLegacyPackaging = true
        androidResources.noCompress += listOf("linux/rootfs.tar", "linux/seed_version.json")
        sourceSets.getByName("debug").apply {
            assets.srcDir("../app/src/main/assets")
            jniLibs.srcDir("../app/src/main/jniLibs")
        }
        sourceSets.getByName("androidTest").apply {
            java.srcDir(layout.buildDirectory.dir("guestSources"))
            java.srcDir("src/guestTest/java")
            assets.srcDir("src/guestTest/assets")
        }
    }
}
if (guestProbe) {
    tasks.matching { it.name == "preDebugAndroidTestBuild" }.configureEach { dependsOn(guestSources) }
}
androidComponents.beforeVariants(androidComponents.selector().withBuildType("release")) { it.enable = false }

dependencies {
    if (guestProbe) {
        androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
        androidTestImplementation("org.apache.commons:commons-compress:1.27.1")
    }
    implementation(project(":companion-bridge"))
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
