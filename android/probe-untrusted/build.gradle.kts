plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
val fixtureKey = layout.buildDirectory.file("fixture-signing/outsider.jks")
val generateFixtureKey by tasks.registering(Exec::class) {
    outputs.file(fixtureKey)
    // Build-script edits invalidate Gradle task history; never replace an installed fixture's signer.
    onlyIf { !fixtureKey.get().asFile.exists() }
    doFirst {
        fixtureKey.get().asFile.parentFile.mkdirs()
        commandLine("keytool", "-genkeypair", "-keystore", fixtureKey.get().asFile, "-storepass", "android", "-keypass", "android", "-alias", "outsider", "-dname", "CN=Seed unrelated test fixture", "-keyalg", "RSA", "-validity", "3650", "-noprompt")
    }
}
android {
    namespace = "cz.trety.seed.outsider"
    compileSdk = 36
    defaultConfig { applicationId = "cz.trety.seed.probe.outsider"; minSdk = 26; targetSdk = 36; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    signingConfigs.create("outsider") { storeFile = fixtureKey.get().asFile; storePassword = "android"; keyAlias = "outsider"; keyPassword = "android" }
    buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("outsider")
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
tasks.matching { it.name.startsWith("validateSigning") }.configureEach { dependsOn(generateFixtureKey) }
dependencies { debugImplementation(project(":runtime-contract")); androidTestImplementation("androidx.test.ext:junit:1.2.1"); androidTestImplementation("androidx.test:runner:1.6.1") }
