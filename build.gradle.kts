import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Shared values consumed by the vendored BlackBox library's Groovy build script.
extra["compileSdkVersion"] = 37
extra["minSdk"] = 24
// Keep the embedded NekoBox runtime's process and provider identity aligned with :app.
extra["hostApplicationId"] = "com.tikviral"

abstract class ExportDesktopApk : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val apkDirectory: DirectoryProperty

    @get:OutputFile
    abstract val destination: RegularFileProperty

    @TaskAction
    fun export() {
        val apk = apkDirectory.get().asFileTree.matching { include("*.apk") }.singleFile
        val target = destination.get().asFile.toPath()
        Files.createDirectories(target.parent)
        val temporary = Files.createTempFile(target.parent, target.fileName.toString(), ".tmp")
        try {
            Files.copy(apk.toPath(), temporary, StandardCopyOption.REPLACE_EXISTING)
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}

val desktopApks = File(System.getProperty("user.home"), "Desktop/Tikviral Clone")
val apkNames = mapOf(":app" to "Clony", ":signal-check" to "Clony-Signal-Check")

apkNames.forEach { (modulePath, apkName) ->
    project(modulePath) {
        pluginManager.withPlugin("com.android.application") {
            extensions.getByType<ApplicationAndroidComponentsExtension>().onVariants { variant ->
                val variantName = variant.name
                val export = tasks.register<ExportDesktopApk>("export${variantName.replaceFirstChar { it.uppercase() }}Apk") {
                    destination.set(File(desktopApks, "$apkName-$variantName.apk"))
                }
                variant.artifacts.use(export).wiredWith(ExportDesktopApk::apkDirectory).toListenTo(SingleArtifact.APK)
            }
        }
    }
}
