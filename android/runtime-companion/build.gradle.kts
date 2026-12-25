plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "cz.trety.seed.probe"
    compileSdk = 36
    defaultConfig { applicationId = "cz.trety.seed.runtime"; minSdk = 26; targetSdk = 36; versionCode = 1; versionName = "0.1-probe"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging.jniLibs.useLegacyPackaging = true
    androidResources.noCompress += listOf("linux/rootfs.tar", "linux/seed_version.json")
    sourceSets.getByName("debug").apply {
        java.srcDir(layout.buildDirectory.dir("probeSources"))
        assets.srcDir("../app/src/main/assets")
        jniLibs.srcDir("../app/src/main/jniLibs")
    }
}
// Exact allowlist: no RuntimeService, settings, backend startup or production migration.
val probeSources by tasks.registering(Sync::class) {
    from("../app/src/main/java") {
        include(listOf("NativeProot.kt", "ProotCommand.kt", "ProotEnvironment.kt", "RuntimeExtractor.kt", "RuntimeFilePermissions.kt", "AssetSource.kt", "AndroidAssetSource.kt", "ExtractionProgress.kt").map { "cz/trety/seed/runtime/$it" })
    }
    into(layout.buildDirectory.dir("probeSources"))
}
tasks.matching { it.name == "compileDebugKotlin" }.configureEach { dependsOn(probeSources) }
dependencies {
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.1")
    add("debugImplementation", project(":companion-bridge"))
    add("debugImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    add("debugImplementation", "org.apache.commons:commons-compress:1.27.1")
}
