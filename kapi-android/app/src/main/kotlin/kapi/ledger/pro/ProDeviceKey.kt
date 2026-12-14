package kapi.ledger.pro

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kapi.ledger.BuildConfig
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** One installation key. Android Keystore keeps its private half outside the backup and preferences. */
class ProDeviceKey internal constructor(private val alias: String = "guizhang.pro.installation.v2") {
    private fun entry(create: Boolean): KeyStore.PrivateKeyEntry? = synchronized(keyLock) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias) && create) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build())
            }.generateKeyPair()
        }
        store.getEntry(alias, null) as? KeyStore.PrivateKeyEntry
    }

    fun installationCode(): String = sha256Hex(checkNotNull(entry(true)).certificate.publicKey.encoded)

    fun seal(payload: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
        Signature.getInstance("SHA256withECDSA").run {
            initSign(checkNotNull(entry(true)).privateKey)
            update(payload.toByteArray(Charsets.UTF_8))
            sign()
        }
    )

    fun verifies(payload: String, seal: String): Boolean = runCatching {
        val publicKey = checkNotNull(entry(false)).certificate.publicKey
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey)
            update(payload.toByteArray(Charsets.UTF_8))
            verify(Base64.getUrlDecoder().decode(seal))
        }
    }.getOrDefault(false)

    private companion object {
        val keyLock = Any()
    }
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal data class ProAppIdentity(
    val trusted: Boolean,
    val mayMigrate: Boolean,
    val mayPreserveGift: Boolean,
    val mayInferGift: Boolean,
) {
    companion object {
        const val RELEASE_CERT = "55bac697d6e2c6212519e59515ee4629b2168966ff2638e35c58a3bd0e96d009"
        const val OLD_INTERNAL_CERT = "3647963a55121c031e5d0e01c156a65f458b0a7ad235e4e2453d81e1ff9e4cab"
        // Applies to unsigned tester gifts only. Issuer-signed purchases have no installation date cutoff.
        private const val LEGACY_GIFT_CUTOFF = 1794467790000L

        @Suppress("DEPRECATION")
        fun read(context: Context): ProAppIdentity = runCatching {
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                else PackageManager.GET_SIGNATURES
            val info = context.packageManager.getPackageInfo(context.packageName, flags)
            val signers = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            val current = signers?.singleOrNull()?.let { sha256Hex(it.toByteArray()) }
            val trusted = BuildConfig.BUILD_TYPE != "release" || current == RELEASE_CERT
            val oldLineage = Build.VERSION.SDK_INT >= 28 &&
                info.signingInfo?.signingCertificateHistory?.any { sha256Hex(it.toByteArray()) == OLD_INTERNAL_CERT } == true
            val existing = trusted && info.firstInstallTime in 1 until info.lastUpdateTime &&
                (BuildConfig.BUILD_TYPE != "release" || context.packageName == "kapi.ledger" || oldLineage)
            val preserveGift = existing && info.firstInstallTime <= LEGACY_GIFT_CUTOFF
            ProAppIdentity(trusted, existing, preserveGift, preserveGift && oldLineage)
        }.getOrElse { ProAppIdentity(false, false, false, false) }
    }
}
