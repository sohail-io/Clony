plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.clony.proxyengine"
    compileSdk = 37

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

val embeddedCore = layout.buildDirectory.file("embedded/libcore.aar")
val buildEmbeddedCore by tasks.registering(Exec::class) {
    val sourceFiles = fileTree("native/libcore") {
        exclude(".build/**")
    }
    inputs.files(sourceFiles)
    inputs.file("build_core.sh")
    inputs.property("singBoxCommit", "aed32ee3066cdbc7d471e3e0415c5134088962df")
    inputs.property("libnekoCommit", "1c47a3af71990a7b2192e03292b4d246c308ef0b")
    outputs.file(embeddedCore)

    val configuredBash = providers.environmentVariable("BASH_EXECUTABLE").orNull
    val bash = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
        val programFiles = File(System.getenv("ProgramFiles"))
        val javaBin = File(System.getProperty("java.home"), "bin")
        val goBin = programFiles.resolve("Go/bin")
        val pathKey = environment.keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "Path"
        environment(pathKey, listOf(javaBin.path, environment[pathKey], goBin.path).filterNotNull().joinToString(File.pathSeparator))
        environment("ANDROID_HOME", androidComponents.sdkComponents.sdkDirectory.get().asFile.absolutePath)

        configuredBash ?: programFiles.resolve("Git/bin/bash.exe").takeIf { it.isFile }?.absolutePath
            ?: throw GradleException("Install Git for Windows or set BASH_EXECUTABLE to the full path of Git Bash.")
    } else {
        configuredBash ?: "bash"
    }
    commandLine(bash, file("build_core.sh").invariantSeparatorsPath, embeddedCore.get().asFile.invariantSeparatorsPath)
}

