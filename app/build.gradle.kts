plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    // Build-time bytecode fix for the Android 15 removeFirst()/removeLast() crash (see build-logic).
    id("buildlogic.removefirstlast-fix")
}

import java.util.Properties
import java.util.zip.ZipFile

val sherpaAar = layout.projectDirectory.file("libs/sherpa-onnx-2.0.3.aar")
val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("local.properties")
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(keystorePropertiesFile.reader())
}

android {
    namespace = "com.newoether.agora"
    testOptions.unitTests.isIncludeAndroidResources = true
    // Robolectric installs Conscrypt as the first security provider for the whole test JVM;
    // on JDK 17+ its TLS server needs reflective access to java.net (InetAddress.holder).
    testOptions.unitTests.all {
        it.jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED")
        // Reuse each worker for a bounded batch instead of restarting it for every class.
        it.forkEvery = 16
        it.maxParallelForks = 2
        it.maxHeapSize = "1g"
    }
    compileSdk {
        version = release(36)
    }

    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.newoether.agora"
        minSdk = 26
        targetSdk = 36
        versionCode = 44
        versionName = "2.4.2"


        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += listOf("-DANDROID_STL=c++_shared")
                targets += listOf("agora_llama", "agora_proot")
            }
        }
    }

    signingConfigs {
        create("release") {
            storeFile = file(keystoreProperties.getProperty("storeFile", "."))
            storePassword = keystoreProperties.getProperty("storePassword", "")
            keyAlias = keystoreProperties.getProperty("keyAlias", "")
            keyPassword = keystoreProperties.getProperty("keyPassword", "")
        }
    }

    val hasKeystore = keystoreProperties.getProperty("storeFile", ".").let { it != "." }
    val releaseSigning = if (hasKeystore) signingConfigs.getByName("release") else signingConfigs.getByName("debug")

    buildTypes {
        debug {
            applicationIdSuffix = ".screenshots"
            versionNameSuffix = "-screenshots"
            ndk {
                abiFilters.clear()
                abiFilters += "x86_64"
            }
        }
        release {
            signingConfig = releaseSigning
            // R8 shrinks and optimizes release code; keep rules live in proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    flavorDimensions += "store"
    productFlavors {
        create("play") {
            dimension = "store"
        }
        create("fdroid") {
            dimension = "store"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    buildFeatures {
        compose = true
        aidl = true
    }
    // The app switches locales at runtime without Play Feature Delivery. Keep every
    // packaged translation available instead of letting App Bundles split languages.
    bundle {
        language {
            enableSplit = false
        }
    }

    // Extract .so files to disk for ProcessBuilder exec (Kai approach)
    @Suppress("UnstableApiUsage")
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            // bcprov, bcutil and bcpkix each ship the same BouncyCastle (MIT) license text.
            pickFirsts += "META-INF/LICENSE.md"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}

// Proot binaries (libproot_exec.so, libproot_loader.so, libtalloc.so) are
// built via GNUmakefile (see .build-proot/) and placed directly in jniLibs.
// No CMake target is needed — the binaries are manually managed prebuilts.
// talloc is built with SONAME=libtalloc.so (no version) so AGP packaging works.

tasks.register<Copy>("copyPlayApk") {
    from("build/outputs/apk/play/release")
    into("release")
    include("*.apk")
}

tasks.register<Copy>("copyFdroidApk") {
    from("build/outputs/apk/fdroid/release")
    into("release")
    include("*.apk")
}

tasks.register<Copy>("copyPlayBundle") {
    from("build/outputs/bundle/playRelease")
    into("release")
    include("*.aab")
}

afterEvaluate {
    tasks.named("assemblePlayRelease") {
        finalizedBy("copyPlayApk")
    }
    tasks.named("assembleFdroidRelease") {
        finalizedBy("copyFdroidApk")
    }
    tasks.named("bundlePlayRelease") {
        finalizedBy("copyPlayBundle")
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:contracts"))
    implementation(project(":core:presentation"))
    implementation(project(":data:database"))
    implementation(project(":provider:cloud"))
    // Both ABIs must share the single Maven runtime, including local debug builds.
    implementation(files(sherpaAar))
    // On-device Smart Turn v3.2 endpoint detection (1.24.4+ avoids Snapdragon SME SIGILL crashes).
    implementation(libs.onnxruntime.android)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.foundation:foundation")
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.compose.markdown)
    implementation(libs.jetbrains.markdown)
    implementation(libs.coil.compose)
    implementation(libs.jlatexmath.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation("com.google.zxing:core:3.5.3")
    implementation(libs.okhttp)
    implementation(libs.material.color.utilities)
    implementation(libs.lottie.compose)
    implementation(libs.work.runtime.ktx)
    implementation(libs.jsch)
    implementation(libs.commons.compress)
    // WebUI server (stage 2): embedded HTTP with the pure-Kotlin CIO engine.
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)
    // Builds the WebUI's self-signed TLS certificate.
    implementation(libs.bouncycastle.pkix)
    testImplementation(libs.ktor.server.test.host)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Unit tests
    testImplementation("junit:junit:4.13.2")
    testImplementation("io.mockk:mockk:1.13.12")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("androidx.arch.core:core-testing:2.2.0")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

tasks.whenTaskAdded {
    if (name.contains("ArtProfile") || name.contains("BaselineProfile") || name.contains("baselineProfile")) {
        enabled = false
    }
    if (name.contains("StripDebugSymbols") || name.contains("MergeNativeDebugMetadata")) {
        enabled = false
    }
}

val ndkHome = androidComponents.sdkComponents.ndkDirectory
val tunnelOutput = layout.buildDirectory.dir("generated/tailcat")
val buildTailcat = tasks.register<Exec>("buildTailcat") {
    val module = rootProject.file("native/tailcat")
    workingDir(module)
    inputs.dir(module)
    val target = tunnelOutput.get().file("arm64-v8a/libagoratc.so").asFile
    outputs.file(target)
    environment("GOOS", "android")
    environment("GOARCH", "arm64")
    environment("CGO_ENABLED", "1")
    doFirst {
        target.parentFile.mkdirs()
        val compiler = ndkHome.get().dir("toolchains/llvm/prebuilt").asFile.listFiles().orEmpty()
            .flatMap { host -> listOf("", ".cmd").map { host.resolve("bin/aarch64-linux-android26-clang$it") } }
            .first { it.isFile }
        environment("CC", "\"" + compiler.invariantSeparatorsPath + "\"")
    }
    commandLine("go", "build", "-mod=readonly", "-trimpath", "-buildvcs=false", "-tags",
        module.resolve("tags.txt").readText().trim(), "-buildmode=c-shared", "-ldflags=-s -w -buildid=",
        "-o", target.absolutePath, ".")
}
android.sourceSets.getByName("main").jniLibs.directories.add(tunnelOutput.get().asFile.path)
tasks.named("preBuild") { dependsOn(buildTailcat) }

android.sourceSets.getByName("main").assets.srcDir(rootProject.file("native/licenses"))

// Reject legacy static AARs even when Gradle is run outside the bootstrap scripts.
val verifySharedSherpa = tasks.register("verifySharedSherpa") {
    inputs.file(sherpaAar)
    doLast {
        val bins = ndkHome.get().dir("toolchains/llvm/prebuilt").asFile
        val reader = bins.listFiles().orEmpty().flatMap { host ->
            listOf("llvm-readelf", "llvm-readelf.exe").map { host.resolve("bin/$it") }
        }.first { it.isFile }
        val remedy = "Rebuild shared Sherpa with .github/build-sherpa-aar.sh or .github/prepare-sherpa.ps1"
        ZipFile(sherpaAar.asFile).use { archive ->
            check(archive.entries().asSequence().none { it.name.contains("/libonnxruntime") }) { remedy }
            for (abi in listOf("arm64-v8a", "x86_64")) {
                val entry = checkNotNull(archive.getEntry("jni/$abi/libsherpa-onnx-jni.so")) { remedy }
                val library = temporaryDir.resolve("$abi.so")
                archive.getInputStream(entry).use { input -> library.outputStream().use { input.copyTo(it) } }
                val process = ProcessBuilder(reader.path, "-d", library.path).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                check(process.waitFor() == 0 && output.lineSequence().any {
                    "(NEEDED)" in it && "[libonnxruntime.so]" in it
                }) { "$abi does not link shared ONNX Runtime. $remedy" }
            }
        }
    }
}
tasks.named("preBuild") { dependsOn(verifySharedSherpa) }

androidComponents.onVariants { variant ->
    val pack = tasks.register<buildlogic.PackO200k>("packO200k" + variant.name.replaceFirstChar { it.uppercase() }) {
        vocabulary.set(layout.projectDirectory.file("src/main/tokenizers/o200k_base.tiktoken"))
    }
    variant.sources.assets!!.addGeneratedSourceDirectory(pack, buildlogic.PackO200k::assets)
}
