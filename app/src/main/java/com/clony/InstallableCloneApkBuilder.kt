package com.clony

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import com.android.apksig.KeyConfig
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.xml.ResXmlAttribute
import java.io.File
import java.io.FileInputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import java.util.UUID
import javax.security.auth.x500.X500Principal

internal data class InstallableCloneApk(
    val file: File,
    val installName: String
)

/** Rebuilds each installed APK with a distinct package identity and a TikViral signer. */
internal object InstallableCloneApkBuilder {
    private const val SIGNING_ALIAS = "tikviral_installable_clone_signer_v1"
    private val classNameElements = setOf(
        "application", "activity", "activity-alias", "service", "receiver", "provider", "instrumentation"
    )
    private val classNameAttributes = setOf(
        "targetActivity", "backupAgent", "appComponentFactory", "manageSpaceActivity", "zygotePreloadName"
    )
    private val packageReferenceAttributes = setOf(
        "authorities", "permission", "readPermission", "writePermission", "permissionGroup", "targetPackage",
        "taskAffinity", "process"
    )
    private val permissionNameElements = setOf(
        "permission", "permission-group", "permission-tree", "uses-permission", "uses-permission-sdk-23",
        "uses-permission-sdk-m"
    )

    fun build(
        context: Context,
        sourcePackage: String,
        clonePackage: String,
        cloneLabel: String
    ): List<InstallableCloneApk> {
        val packageInfo = loadPackageInfo(context.packageManager, sourcePackage)
        val appInfo = requireNotNull(packageInfo.applicationInfo) { "The selected app has no APK information." }
        val inputs = buildList {
            add(appInfo.sourceDir to "base.apk")
            val splitPaths = appInfo.splitSourceDirs.orEmpty()
            val splitNames = packageInfo.splitNames.orEmpty()
            require(splitPaths.size == splitNames.size) { "The installed split APK list is incomplete." }
            splitPaths.forEachIndexed { index, path ->
                add(path to "split_${splitNames[index]}.apk")
            }
        }
        require(inputs.isNotEmpty() && inputs.all { File(it.first).isFile }) {
            "Android couldn't read all installed APK files for $sourcePackage."
        }

        val workDir = File(context.cacheDir, "installable-clones/${UUID.randomUUID()}")
        check(workDir.mkdirs()) { "Couldn't create a temporary APK build folder." }
        try {
            val (privateKey, certificate) = signingIdentity()
            return inputs.mapIndexed { index, (sourcePath, installName) ->
                val rawApk = File(workDir, "unsigned-$index.apk")
                val signedApk = File(workDir, "signed-$index.apk")
                rewriteManifest(
                    sourceApk = File(sourcePath),
                    outputApk = rawApk,
                    sourcePackage = sourcePackage,
                    clonePackage = clonePackage,
                    cloneLabel = cloneLabel
                )
                sign(rawApk, signedApk, privateKey, certificate, appInfo.minSdkVersion.coerceAtLeast(1))
                rawApk.delete()
                InstallableCloneApk(signedApk, installName)
            }
        } catch (error: Throwable) {
            workDir.deleteRecursively()
            throw error
        }
    }

    fun deleteArtifacts(apks: List<InstallableCloneApk>) {
        apks.firstOrNull()?.file?.parentFile?.deleteRecursively()
    }

    private fun loadPackageInfo(packageManager: PackageManager, packageName: String): PackageInfo =
        if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, PackageManager.GET_META_DATA)
        }

    private fun rewriteManifest(
        sourceApk: File,
        outputApk: File,
        sourcePackage: String,
        clonePackage: String,
        cloneLabel: String
    ) {
        val module = ApkModule.loadApkFile(sourceApk)
        try {
            val manifest = requireNotNull(module.getAndroidManifest()) {
                "Couldn't read the app's Android manifest."
            }
            require(manifest.packageName == sourcePackage) {
                "The installed APK package doesn't match $sourcePackage."
            }
            manifest.ensureFullClassNames()
            val elements = manifest.recursiveElements().asSequence().toList()
            elements.forEach { element ->
                val elementName = element.name
                element.attributes.asSequence().toList().forEach { attribute ->
                    rewriteAttribute(
                        elementName,
                        attribute,
                        sourcePackage,
                        clonePackage
                    )
                }
            }
            manifest.getManifestElement().attributes.asSequence().toList()
                .filter { it.name == "sharedUserId" || it.name == "sharedUserMaxSdkVersion" }
                .forEach { it.removeSelf() }
            module.setPackageName(clonePackage)
            manifest.setApplicationLabel(cloneLabel)
            manifest.getMainActivity()?.attributes?.asSequence()
                ?.firstOrNull { it.name == "label" }
                ?.setValueAsString(cloneLabel)
            module.setApkSignatureBlock(null)
            module.setExtractNativeLibs(true)
            module.refreshManifest()
            module.writeApk(outputApk)
        } finally {
            module.close()
        }
    }

    private fun rewriteAttribute(
        elementName: String,
        attribute: ResXmlAttribute,
        sourcePackage: String,
        clonePackage: String
    ) {
        val name = attribute.name
        val value = attribute.valueAsString ?: return
        if (name == "name" && elementName in classNameElements) {
            expandClassName(attribute, value, sourcePackage)
            return
        }
        if (name in classNameAttributes) {
            expandClassName(attribute, value, sourcePackage)
            return
        }
        if (name == "name" && elementName in permissionNameElements) {
            val rewritten = value.replacePackagePrefix(sourcePackage, clonePackage)
            if (rewritten != value) attribute.setValueAsString(rewritten)
            return
        }
        if (name in packageReferenceAttributes) {
            val rewritten = if (name == "authorities") {
                value.split(';').joinToString(";") { authority ->
                    rewriteAuthority(authority.trim(), sourcePackage, clonePackage)
                }
            } else {
                value.replacePackagePrefix(sourcePackage, clonePackage)
            }
            if (rewritten != value) attribute.setValueAsString(rewritten)
        }
    }

    private fun rewriteAuthority(authority: String, sourcePackage: String, clonePackage: String): String {
        val packageRewritten = authority.replacePackagePrefix(sourcePackage, clonePackage)
        if (packageRewritten != authority) return packageRewritten

        // Provider authorities supplied by SDKs may not contain the app ID and would collide
        // with the source app (TikTok includes two such authorities). Namespace them by clone.
        return if (authority.endsWith(".$clonePackage")) authority else "$authority.$clonePackage"
    }

    private fun expandClassName(attribute: ResXmlAttribute, value: String, sourcePackage: String) {
        if (value.isBlank() || value.startsWith("\${") || value.contains(' ')) return
        val expanded = when {
            value.startsWith(".") -> "$sourcePackage$value"
            '.' !in value -> "$sourcePackage.$value"
            else -> value
        }
        if (expanded != value) attribute.setValueAsString(expanded)
    }

    private fun String.replacePackagePrefix(sourcePackage: String, clonePackage: String): String =
        when {
            this == sourcePackage -> clonePackage
            startsWith("$sourcePackage.") || startsWith("$sourcePackage:") ->
                clonePackage + substring(sourcePackage.length)
            else -> this
        }

    private fun sign(
        input: File,
        output: File,
        privateKey: PrivateKey,
        certificate: X509Certificate,
        minSdkVersion: Int
    ) {
        val signerConfig = ApkSigner.SignerConfig.Builder(
            "tikviral-clone-signer",
            KeyConfig.Jca(privateKey),
            listOf(certificate)
        ).build()
        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(input)
            .setOutputApk(output)
            .setMinSdkVersion(minSdkVersion)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
    }

    private fun signingIdentity(): Pair<PrivateKey, X509Certificate> {
        val existingKeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!existingKeyStore.containsAlias(SIGNING_ALIAS)) {
            val notBefore = Date(0L)
            val notAfter = Date(4_102_444_800_000L) // 2100-01-01
            val spec = KeyGenParameterSpec.Builder(SIGNING_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(
                    KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                    KeyProperties.SIGNATURE_PADDING_RSA_PSS
                )
                .setCertificateSubject(X500Principal("CN=TikViral APK Clone Signer"))
                .setCertificateSerialNumber(BigInteger.ONE)
                .setCertificateNotBefore(notBefore)
                .setCertificateNotAfter(notAfter)
                .setUserAuthenticationRequired(false)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(spec)
            }.generateKeyPair()
        }
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val privateKey = keyStore.getKey(SIGNING_ALIAS, null) as? PrivateKey
            ?: error("Couldn't access TikViral's APK signing key.")
        val certificate = keyStore.getCertificate(SIGNING_ALIAS) as? X509Certificate
            ?: error("Couldn't access TikViral's APK signing certificate.")
        return privateKey to certificate
    }
}
