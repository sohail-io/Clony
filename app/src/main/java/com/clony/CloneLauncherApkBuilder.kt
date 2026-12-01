package com.clony

import android.content.Context
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap
import com.reandroid.apk.ApkModule
import top.niunaijun.blackbox.BlackBoxCore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Builds a uniquely named Android launcher APK for a copy that runs in BlackBox. */
internal object CloneLauncherApkBuilder {
    private const val TEMPLATE_PACKAGE = "com.clony.launcher.copy1"
    private val iconSizes = mapOf(
        "mdpi" to 48,
        "hdpi" to 72,
        "xhdpi" to 96,
        "xxhdpi" to 144,
        "xxxhdpi" to 192
    )

    fun build(context: Context, sourcePackage: String, userId: Int, launcherPackage: String): File {
        require(ClonePackageNameStore.isValid(launcherPackage)) { "The copy's Android package name is invalid." }
        val sourceApp = context.packageManager.getApplicationInfo(sourcePackage, 0)
        val sourcePackageInfo = getSourcePackageInfo(context, sourcePackage, userId)
        val sourceLabel = context.packageManager.getApplicationLabel(sourceApp).toString()
        val copyNumber = CloneCopyNameStore.assign(
            context,
            sourcePackage,
            userId,
            ClonePackageNameStore.read(context, sourcePackage, userId)
        )
        val label = "$sourceLabel $copyNumber"
        val icon = context.packageManager.getApplicationIcon(sourcePackage)
        val outputDir = File(context.cacheDir, "automation-launchers").apply { mkdirs() }
        val safeName = launcherPackage.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val workDir = File(outputDir, "build-$safeName-${UUID.randomUUID()}").apply {
            check(mkdirs()) { "Couldn't create a temporary app icon build folder." }
        }
        val template = File(workDir, "template.apk")
        val raw = File(workDir, "launcher-raw.apk")
        val iconPatched = File(workDir, "launcher-icons.apk")
        val signed = File(outputDir, "$safeName.apk")
        try {
            context.assets.open("launchers/copy1.apk").use { input ->
                template.outputStream().use(input::copyTo)
            }
            rewriteManifest(
                template,
                raw,
                launcherPackage,
                label,
                installerVersionCode(sourcePackageInfo),
                sourcePackageInfo.versionName
            )
            patchIcons(raw, iconPatched, icon)
            CloneApkSigner.sign(iconPatched, signed)
            return signed
        } catch (error: Throwable) {
            signed.delete()
            throw error
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun getSourcePackageInfo(context: Context, packageName: String, userId: Int): PackageInfo =
        runCatching {
            BlackBoxCore.getBPackageManager().getPackageInfo(packageName, 0, userId)
        }.getOrNull() ?: context.packageManager.getPackageInfo(packageName, 0)

    @Suppress("DEPRECATION")
    private fun installerVersionCode(packageInfo: PackageInfo): Int = packageInfo.versionCode

    private fun rewriteManifest(
        input: File,
        output: File,
        packageName: String,
        label: String,
        versionCode: Int,
        versionName: String?
    ) {
        val module = ApkModule.loadApkFile(input)
        try {
            val manifest = requireNotNull(module.getAndroidManifest()) {
                "Couldn't read the launcher APK manifest."
            }
            require(manifest.packageName == TEMPLATE_PACKAGE) {
                "The packaged launcher template has an unexpected package name."
            }
            manifest.ensureFullClassNames()
            module.setPackageName(packageName)
            manifest.setApplicationLabel(label)
            manifest.setVersionCode(versionCode)
            versionName?.takeIf(String::isNotBlank)?.let(manifest::setVersionName)
            module.setApkSignatureBlock(null)
            module.refreshManifest()
            module.writeApk(output)
        } finally {
            module.close()
        }
    }

    private fun patchIcons(input: File, output: File, drawable: Drawable) {
        val bitmaps = iconSizes.mapValues { (_, size) ->
            drawable.toBitmap(size, size, Bitmap.Config.ARGB_8888)
        }
        val replacementEntries = mutableMapOf<String, ByteArray>()
        ZipInputStream(FileInputStream(input)).use { source ->
            ZipOutputStream(FileOutputStream(output)).use { target ->
                var entry = source.nextEntry
                while (entry != null) {
                    val upperName = entry.name.uppercase()
                    if (!upperName.startsWith("META-INF/") ||
                        !(upperName.endsWith(".SF") || upperName.endsWith(".RSA") ||
                            upperName.endsWith(".DSA") || upperName.endsWith(".EC") ||
                            upperName.endsWith("MANIFEST.MF"))) {
                        val density = iconSizes.keys.firstOrNull { value ->
                            entry.name.contains("mipmap-$value")
                        }
                        val imageKind = when {
                            entry.name.endsWith("/ic_launcher.png") -> "ic_launcher.png"
                            entry.name.endsWith("/ic_launcher_round.png") -> "ic_launcher_round.png"
                            else -> null
                        }
                        val data = if (density != null && imageKind != null) {
                            val bitmap = bitmaps.getValue(density)
                            replacementEntries.getOrPut("$density/$imageKind") {
                                bitmapToPng(bitmap)
                            }
                        } else {
                            source.readBytes()
                        }
                        val outputEntry = ZipEntry(entry.name).apply { time = entry.time }
                        if (entry.method == ZipEntry.STORED) {
                            val crc = CRC32().apply { update(data) }
                            outputEntry.method = ZipEntry.STORED
                            outputEntry.size = data.size.toLong()
                            outputEntry.compressedSize = data.size.toLong()
                            outputEntry.crc = crc.value
                        }
                        target.putNextEntry(outputEntry)
                        target.write(data)
                        target.closeEntry()
                    }
                    source.closeEntry()
                    entry = source.nextEntry
                }
            }
        }
        bitmaps.values.forEach { it.recycle() }
    }

    private fun bitmapToPng(bitmap: Bitmap): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
            "Couldn't encode the copy's launcher icon."
        }
        return output.toByteArray()
    }

}
