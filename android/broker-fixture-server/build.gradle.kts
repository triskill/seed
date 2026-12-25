plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "cz.trety.seed.fixture.server"
    compileSdk = 36
    defaultConfig {
        applicationId = "cz.trety.seed.fixture.server"
        versionCode = 1
        minSdk = 30
        targetSdk = 36
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

tasks.withType<Test>().configureEach {
    // Never start external Pi code in the ordinary Android JVM suite.
    if (gradle.startParameter.projectProperties["pinnedBrokerExchange"] == "true") {
        outputs.upToDateWhen { false }
        environment("SEED_PI_PACKAGE", requireNotNull(System.getenv("SEED_PI_PACKAGE")))
        environment("SEED_TEST_NODE", requireNotNull(System.getenv("SEED_TEST_NODE")))
        systemProperty("seed.adapter", rootProject.file("../runtime/provider-broker/test").absolutePath)
    } else exclude("**/PinnedExchangeTest.class")
}
androidComponents.beforeVariants(androidComponents.selector().withBuildType("release")) { it.enable = false }

// Compile the actual broker, not a second implementation or the personal app APK.
kotlin.sourceSets.getByName("debug").kotlin {
    srcDir("../app/src/main/java/cz/trety/seed/broker")
    exclude("BrokerTransport.kt") // The app's production identity and credential composition.
}

dependencies {
    implementation(project(":runtime-contract"))
    implementation(project(":credential-core"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.moshi:moshi:1.15.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation(project(":companion-bridge"))
}
