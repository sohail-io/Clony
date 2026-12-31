plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val generatedLauncherAssetsDir = layout.buildDirectory.dir("generated/launcher-assets")
val debugSigningKey = file(providers.gradleProperty("debugKeystorePath")
    .getOrElse("${System.getProperty("user.home")}/.android/debug.keystore"))
val launcherPython = if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"

android {
    signingConfigs.getByName("debug").storeFile = debugSigningKey
    sourceSets.getByName("main").java.srcDir(rootProject.file("shared/signalcheck-simulation"))
    namespace = "com.clony"
    // Keep the supplied NekoBox native binaries byte-for-byte intact.
    packaging.jniLibs.keepDebugSymbols.add("**/libgojni.so")
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = rootProject.extra["hostApplicationId"] as String
        minSdk = 24
        // The clone runtime and engine must both be available for each advertised ABI.
        ndk.abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a"))
        // BlackBox relies on reflection access that Android restricts for newer targets.
        // This is suitable for sideloaded research builds, but not current Play publishing.
        targetSdk = 28
        versionCode = 21
        versionName = "1.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }
    sourceSets.getByName("main").assets.directories.add(
        generatedLauncherAssetsDir.get().asFile.absolutePath
    )
}

val generateLauncherAssets = tasks.register<Exec>("generateLauncherAssets") {
    val launcherScript = rootProject.file("launcher-tools/build_launchers.py")
    val launcherSource = rootProject.file("launcher-tools/LauncherActivity.java")
    inputs.files(launcherScript, launcherSource, debugSigningKey)
    inputs.property("hostPackage", android.defaultConfig.applicationId ?: "com.clony")
    outputs.dir(generatedLauncherAssetsDir)
    commandLine(
        launcherPython,
        launcherScript.absolutePath,
        "--sdk", androidComponents.sdkComponents.sdkDirectory.get().asFile.absolutePath,
        "--jdk", System.getProperty("java.home"),
        "--output", generatedLauncherAssetsDir.get().asFile.absolutePath,
        "--host-package", android.defaultConfig.applicationId ?: "com.clony",
        "--keystore", debugSigningKey.absolutePath,
        "--build-tools", "36.1.0"
    )
}

val generatedCloneAliasDir = layout.buildDirectory.dir("generated/clone-package-alias")
tasks.register<Exec>("buildCloneAliasLauncher") {
    val launcherScript = rootProject.file("launcher-tools/build_launchers.py")
    val launcherSource = rootProject.file("launcher-tools/LauncherActivity.java")
    val packageAlias = providers.gradleProperty("cloneAliasPackage")
    val aliasLabel = providers.gradleProperty("cloneAliasLabel")
    inputs.files(launcherScript, launcherSource, debugSigningKey)
    inputs.property("cloneAliasPackage", packageAlias.orElse(""))
    inputs.property("cloneAliasLabel", aliasLabel.orElse(""))
    outputs.dir(generatedCloneAliasDir)
    doFirst {
        val requestedAlias = packageAlias.orNull?.trim()?.takeIf(String::isNotEmpty)
            ?: throw GradleException("Pass -PcloneAliasPackage=<clone package alias>.")
        val label = aliasLabel.orNull?.trim()?.takeIf(String::isNotEmpty) ?: requestedAlias
        val aliasApk = generatedCloneAliasDir.get()
            .file("${requestedAlias.substringAfterLast('.')}.apk")
        commandLine(
            launcherPython,
            launcherScript.absolutePath,
            "--sdk", androidComponents.sdkComponents.sdkDirectory.get().asFile.absolutePath,
            "--jdk", System.getProperty("java.home"),
            "--output", generatedCloneAliasDir.get().asFile.absolutePath,
            "--host-package", android.defaultConfig.applicationId ?: "com.clony",
            "--keystore", debugSigningKey.absolutePath,
            "--build-tools", "36.1.0",
            "--package-alias", requestedAlias,
            "--alias-label", label,
            "--output-apk", aliasApk.asFile.absolutePath
        )
    }
}

tasks.named("preBuild").configure {
    dependsOn(generateLauncherAssets)
}

dependencies {
    implementation(project(":nekobox"))
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":Bcore"))
    implementation(project(":proxy-engine"))
    implementation("androidx.webkit:webkit:1.14.0")
    implementation(files(rootProject.file("proxy-engine/libs/nekobox-1.4.2-country-overlay.aar")))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.browser)
}

// Keep the test APK installable on current Android without changing the runtime host target.
androidComponents {
    beforeVariants(selector().all()) { variant ->
        variant.androidTest?.targetSdk = 37
    }
}
