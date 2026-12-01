package com.clony

import com.android.apksig.ApkSigner
import com.android.apksig.KeyConfig
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import javax.security.auth.x500.X500Principal

/** Signs per-copy launcher APKs with the key used by earlier TikViral APK builds. */
internal object CloneApkSigner {
    private const val SIGNING_ALIAS = "tikviral_installable_clone_signer_v1"

    fun sign(input: File, output: File, minSdkVersion: Int = 24) {
        val (privateKey, certificate) = signingIdentity()
        val signerConfig = ApkSigner.SignerConfig.Builder(
            "tikviral_clone_launcher",
            KeyConfig.Jca(privateKey),
            listOf(certificate)
        ).build()
        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(input)
            .setOutputApk(output)
            .setMinSdkVersion(minSdkVersion.coerceAtLeast(1))
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
    }

    fun signingCertificate(): X509Certificate = signingIdentity().second

    private fun signingIdentity(): Pair<PrivateKey, X509Certificate> {
        val existingKeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!existingKeyStore.containsAlias(SIGNING_ALIAS)) {
            val spec = KeyGenParameterSpec.Builder(SIGNING_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(
                    KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                    KeyProperties.SIGNATURE_PADDING_RSA_PSS
                )
                .setCertificateSubject(X500Principal("CN=TikViral APK Clone Signer"))
                .setCertificateSerialNumber(BigInteger.ONE)
                .setCertificateNotBefore(Date(0L))
                .setCertificateNotAfter(Date(4_102_444_800_000L))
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
