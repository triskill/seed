import groovy.json.JsonSlurper

// App module: the only module in Phase 5. We keep it
// monolithic on purpose — multi-module Android projects
// pay a meaningful build-time tax for module boundaries
// and the app is too small to need them. When (if) the
// app grows past ~50 KLOC or the build time becomes a
// real bottleneck, the natural split is
// `:core:chat:api` / `:core:webview:api` / `:feature:app`
// / `:feature:chat` / `:feature:shell` / `:feature:settings`.

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Public generated metadata pairs the guest rootfs with exactly one host ABI.
// Filter dependencies too: Termux's AAR otherwise contributes unrelated ABIs.
val runtimeMetadata = try {
    JsonSlurper().parse(file("src/main/assets/linux/seed_version.json")) as? Map<*, *>
        ?: throw GradleException("Runtime metadata must be a JSON object")
} catch (error: Exception) {
    throw GradleException("Cannot read native runtime metadata: src/main/assets/linux/seed_version.json", error)
}
if (runtimeMetadata["runtime_format"] != "native") {
    throw GradleException("Runtime metadata runtime_format must be native")
}
val packagedRuntimeAbi = when (val arch = runtimeMetadata["native_arch"]) {
    "arm64" -> "arm64-v8a"
    "x86_64" -> "x86_64"
    else -> throw GradleException("Unsupported runtime native_arch '$arch'; expected arm64 or x86_64")
}

val originalEmulatorAar = configurations.create("originalEmulatorAar") {
    isCanBeResolved = true
    isCanBeConsumed = false
    isTransitive = false
}
val termuxNdkVersion = "28.2.13676358"
// AGP resolves local.properties and standard environment SDK locations.
// Use its lazy provider; do not require SDK environment variables or download an NDK.
val termuxNdk = androidComponents.sdkComponents.sdkDirectory
    .map { it.asFile.resolve("ndk/$termuxNdkVersion") }
val termuxOutput = layout.buildDirectory.dir("generated/termux-native")
val rebuildTermuxAar by tasks.registering(Exec::class) {
    inputs.files(originalEmulatorAar)
    inputs.dir(rootProject.file("../third_party/termux-native"))
    inputs.file(rootProject.file("../scripts/rebuild-termux-aar.py"))
    inputs.file(termuxNdk.map { it.resolve("source.properties") })
    outputs.file(termuxOutput.map { it.file("terminal-emulator-0.118.3.aar") })
    outputs.file(termuxOutput.map { it.file("provenance.json") })
    doFirst {
        commandLine("python3", rootProject.file("../scripts/rebuild-termux-aar.py"),
            "--input-aar", originalEmulatorAar.singleFile,
            "--output-dir", termuxOutput.get().asFile,
            "--ndk-dir", termuxNdk.get())
    }
}

val noticeAssets = layout.buildDirectory.dir("generated/notice-assets")
val stageNotices by tasks.registering(Sync::class) {
    val licenses = listOf(
        "LICENSE",
        "third_party/termux-native/LICENSE.md",
        "third_party/termux-native/Apache-2.0.txt",
        "third_party/notices/fd-MIT.txt",
        "third_party/notices/ripgrep-MIT.txt",
    ).map { rootProject.file("../$it") }
    // Required inputs: a missing notice must fail the build, not silently disappear.
    licenses.forEach { inputs.file(it) }
    from(licenses) { into("notices") }
    into(noticeAssets)
}
tasks.named("preBuild").configure { dependsOn(stageNotices) }

android {
    sourceSets.getByName("main").assets.srcDir(noticeAssets)
    namespace = "cz.trety.seed"
    compileSdk = 36

    defaultConfig {
        applicationId = "cz.trety.seed"
        // 26 = Android 8.0 Oreo. Aligns with the plan's
        // minSdk (also lets us rely on adaptive icons,
        // notification channels, and the modern JobScheduler
        // API without compat shims).
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Runtime generation publishes exactly one direct-native ABI at a time:
        // x86_64 for the local AVD or arm64-v8a for a physical phone. Filter
        // all native libraries (including transitive AARs) to the ABI paired
        // with the generated rootfs, without hardcoding the Play/phone ABI.
        ndk {
            abiFilters += packagedRuntimeAbi
        }
        // FastAPI and the generated Flask app are separate local services.
        // Flask owns port 7778 so its development reloader can make worker
        // edits live; FastAPI and the agent API remain on port 7777.
        buildConfigField("String", "WEBAPP_DEV_URL", "\"http://127.0.0.1:7778/\"")
        buildConfigField("String", "BACKEND_DEV_URL", "\"http://127.0.0.1:7777/\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            // Uses the embedded loopback URLs from
            // BuildConfig above.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        // The Compose compiler is shipped as a separate
        // artifact and its version is pinned to match the
        // Kotlin version (1.9.24 here). See
        // https://developer.android.com/jetpack/androidx/releases/compose-kotlin
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // The runtime data assets (rootfs tarball and
    // seed_version.json) are read by AssetManager.openFd
    // — see AndroidAssetSource.entries(). openFd throws
    // FileNotFoundException on compressed entries, so we
    // have to keep these uncompressed in the APK. The
    // rootfs is already gzipped, so storing it
    // uncompressed in the APK costs no extra space and
    // extraction is faster (no deflate at install time).
    // The patterns are matched against paths under
    // `assets/` (not the full APK path), so the
    // `linux/` prefix is what AAPT actually sees.
    //
    // Naming trap: the source asset is `rootfs.tar.gz`,
    // but the Android Gradle Plugin's CompressAssetsTask
    // auto-decompresses `.gz` files in `assets/` and
    // strips the extension, so the merged asset on disk
    // (and inside the APK) is `rootfs.tar`. The pattern
    // must match the merged name, not the source name —
    // using `linux/rootfs.tar.gz` here would let the
    // 348 MB tarball slip through DEFLATE compression
    // and crash the app on first launch with "This file
    // can not be opened as a file descriptor; it is
    // probably compressed".
    androidResources {
        noCompress += listOf(
            "linux/seed_version.json",
            "linux/rootfs.tar",
        )
    }
}

dependencies {
    // Core / lifecycle
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.activity:activity-compose:1.9.0")

    // Compose BOM keeps every Compose artifact in sync.
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Navigation (Task 5.2)
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // WebView is in the platform android.webkit; the
    // androidx.webkit:webkit artifact provides
    // compatibility shims and the new
    // `WebViewCompat` / `WebViewFeature` APIs we'll use
    // in Phase 5.3.
    implementation("androidx.webkit:webkit:1.11.0")

    // SwipeRefreshLayout for the App tab's
    // pull-to-refresh (Phase 5.3). Compose's
    // `PullToRefreshBox` is only in material3 1.3+,
    // and our Compose BOM (2024.06.00) ships
    // material3 1.2.1. SwipeRefreshLayout is the
    // stable, well-known option and matches the
    // plan's suggestion. We wrap it in `AndroidView`
    // alongside the WebView.
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // DataStore-Preferences (Phase 5.7) — the
    // non-secret fields of the Settings form
    // (provider, model, ports, log level) are
    // stored here. Typed key access
    // (stringPreferencesKey / intPreferencesKey) +
    // a coroutine-friendly read/write API. The
    // Credentials live in the backend, not in DataStore.
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // Security-Crypto is retained solely to read and clear credentials
    // from older installs. New installs never open the encrypted store.
    implementation("androidx.security:security-crypto:1.1.0")

    // Phase 6.1: Retrofit + OkHttp + Moshi — the
    // HTTP client the Android app uses to talk to
    // the FastAPI backend. Retrofit 2.11.0 has
    // first-class `suspend` support (so the
    // [BackendApi] interface is plain `suspend fun`
    // declarations, no Call<...> wrapping). OkHttp
    // 4.12.0 is the latest stable in the 4.x line
    // (5.x is still alpha as of 2024). The logging
    // interceptor is wired only in debug builds
    // (see [ApiModule]) so release APKs don't
    // leak request/response bodies to logcat.
    //
    // Moshi 1.15.1 + moshi-kotlin + kotlin-reflect:
    // we use Moshi's `KotlinJsonAdapterFactory` to
    // deserialize the DTOs in [BackendApi]. This
    // requires `kotlin-reflect` at runtime; the
    // alternative (Moshi codegen via KSP) needs a
    // build plugin and is overkill for ~3 DTOs.
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-moshi:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.squareup.moshi:moshi:1.15.1")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.1")
    implementation("org.jetbrains.kotlin:kotlin-reflect:1.9.24")

    // Embedded-runtime extraction: the APK asset is an uncompressed TAR at
    // runtime (AGP strips the source .gz suffix). Commons Compress provides
    // TAR entry parsing, including Alpine's symbolic and hard links.
    implementation("org.apache.commons:commons-compress:1.27.1")

    // Termux terminal libraries (Apache 2.0 — see SKILL.md for licensing notes).
    // terminal-view transitively depends on terminal-emulator via `api` dep.
    // Do not replace androidx.concurrent's ListenableFuture API with Guava's
    // deliberately empty conflict artifact: ProfileInstaller needs the real API.
    add(originalEmulatorAar.name, "com.github.termux.termux-app:terminal-emulator:0.118.3@aar")
    implementation("com.github.termux.termux-app:terminal-view:0.118.3") {
        exclude(group = "com.github.termux.termux-app", module = "terminal-emulator")
    }
    implementation(files(termuxOutput.map { it.file("terminal-emulator-0.118.3.aar") }).builtBy(rebuildTermuxAar))

    // Debug / tooling (not packaged in release builds).
    implementation(project(":runtime-contract"))
    // Additive only: legacy OpenRouter routing remains unchanged until atomic cutover.
    implementation(project(":credential-core"))
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Unit tests (run on JVM, no emulator).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    // Phase 6.1: MockWebServer for the [BackendApi]
    // contract tests. Lives in OkHttp's test artifact
    // (not the main one) so it doesn't end up in
    // production APKs.
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")

    // Instrumented tests (require emulator / device).
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}

// Keep role instructions current on existing installations without replacing
// the runtime image or the user's generated app. Only these two files ship.
val generatedAgentPromptAssets = layout.buildDirectory.dir("generated/agentPromptAssets")
val bundleAgentPrompts by tasks.registering(Sync::class) {
    from(rootProject.file("../backend/prompts")) {
        include("worker.md", "middleman.md")
        into("agent-prompts")
    }
    into(generatedAgentPromptAssets)
}
android.sourceSets.getByName("main").assets.srcDir(generatedAgentPromptAssets)
tasks.named("preBuild").configure { dependsOn(bundleAgentPrompts) }

val generatedBackendPatchAssets = layout.buildDirectory.dir("generated/backendPatchAssets")
val bundleBackendPatches by tasks.registering(Sync::class) {
    from(rootProject.file("../backend/seed_backend")) {
        include("orchestrator.py", "pi_runner.py", "chat.py")
        into("backend-patches")
    }
    into(generatedBackendPatchAssets)
}
android.sourceSets.getByName("main").assets.srcDir(generatedBackendPatchAssets)
tasks.named("preBuild").configure { dependsOn(bundleBackendPatches) }
