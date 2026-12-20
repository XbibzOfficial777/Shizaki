package moe.shizuku.manager.utils

import android.content.pm.PackageManager
import android.os.Build
import com.android.apksig.ApkSigner
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.*
import java.security.KeyStore.PrivateKeyEntry
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.*
import moe.shizuku.manager.ShizukuApplication
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

private val appContext = ShizukuApplication.appContext

object ApkSigner {

    private const val KEY_ALIAS = "key"
    private const val KEY_PASS = "keypass"
    private const val KEYSTORE_NAME = "signing-key.bks"
    private const val KEYSTORE_PASS = "storepass"
    private const val MAX_KEYSTORE_BYTES = 1024L * 1024

    init {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null)
            Security.addProvider(BouncyCastleProvider())
    }

    // apksig 8.13 deprecates both SignerConfig.Builder constructors and offers no
    // replacement yet, so the call below is suppressed until one exists.
    @Suppress("DEPRECATION")
    fun sign(input: File, output: File, key: PrivateKeyEntry) {
        val cert = key.certificate as X509Certificate

        ApkSigner.Builder(
            listOf(
                ApkSigner.SignerConfig.Builder(
                    "ShizukuSigner",
                    key.privateKey,
                    listOf(cert)
                ).build()
            )
        )
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(false)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
    }

    fun getSigningKey(createIfNeeded: Boolean = false): PrivateKeyEntry {
        if (keystoreFile.exists()) return loadKey()
        // Legacy migration, once: copies installed before the key stopped being
        // embedded in the APK carry it as an asset. Extract that copy into the
        // private files directory and verify it really is this app's key; APKs
        // built now never contain the asset, so this path simply finds nothing.
        migrateLegacyAssetKey()?.let { return it }
        if (createIfNeeded) return createSigningKey()
        throw IllegalStateException("Signing key does not exist")
    }

    private fun migrateLegacyAssetKey(): PrivateKeyEntry? {
        val input = try {
            appContext.assets.open(KEYSTORE_NAME)
        } catch (e: IOException) {
            return null
        }
        input.use {
            keystoreFile.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = it.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_KEYSTORE_BYTES) { "Legacy signing key asset is too large" }
                    output.write(buffer, 0, read)
                }
            }
        }
        val key = try {
            loadKey()
        } catch (e: Exception) {
            keystoreFile.delete()
            throw IllegalStateException("Legacy signing key could not be read", e)
        }
        if (!key.matchesAppCert()) {
            keystoreFile.delete()
            throw IllegalStateException("Signing key does not match app certificate")
        }
        return key
    }

    private fun createSigningKey(): PrivateKeyEntry {
        val keystoreParameters = generatePrivateKeyAndCert()
        writeKeyStore(keystoreParameters)
        return loadKey()
    }

    val keystoreFile by lazy {
        File(appContext.filesDir, KEYSTORE_NAME)
    }

    private fun generatePrivateKeyAndCert(): PrivateKeyCertificatePair {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(3072)
        }.generateKeyPair()

        val now = Date()
        val validUntil = Date(now.time + 3650L * 24 * 60 * 60 * 1000)

        val name = X500Name("CN=Shizuku")
        val certHolder = X509v3CertificateBuilder(
            name,
            BigInteger.valueOf(SecureRandom().nextLong()),
            now,
            validUntil,
            Locale.ENGLISH,
            name,
            SubjectPublicKeyInfo.getInstance(keyPair.public.encoded)
        ).build(
            JcaContentSignerBuilder("SHA256withRSA")
                .build(keyPair.private)
        )

        val cert = JcaX509CertificateConverter().getCertificate(certHolder)

        return PrivateKeyCertificatePair(keyPair.private, cert)
    }

    private fun writeKeyStore(pair: PrivateKeyCertificatePair) {
        val ks = KeyStore.getInstance("BKS", BouncyCastleProvider.PROVIDER_NAME).apply {
            load(null)
            setKeyEntry(
                KEY_ALIAS,
                pair.privateKey,
                KEY_PASS.toCharArray(),
                arrayOf(pair.certificate)
            )
        }

        keystoreFile.outputStream().use {
            ks.store(it, KEYSTORE_PASS.toCharArray())
        }
    }

    private fun loadKey(): PrivateKeyEntry {
        val ks = KeyStore.getInstance("BKS", BouncyCastleProvider.PROVIDER_NAME).apply {
            load(keystoreFile.inputStream(), KEYSTORE_PASS.toCharArray())
        }

        return ks.getEntry(KEY_ALIAS, KeyStore.PasswordProtection(KEY_PASS.toCharArray()))
            as PrivateKeyEntry
    }

    private data class PrivateKeyCertificatePair(
        val privateKey: PrivateKey,
        val certificate: X509Certificate
    )

    @Suppress("DEPRECATION")
    private fun getAppCertificate(): X509Certificate {
        // `signingInfo` and GET_SIGNING_CERTIFICATES both arrived with Android 9 (API 28);
        // reading the field on an older platform is a NoSuchFieldError, not a null. The
        // deprecated `signatures` is the same certificate the newer field reports - this app
        // has never been through a signing-key rotation - so it is the correct fallback.
        val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.P
        val info = appContext.packageManager.getPackageInfo(
            appContext.packageName,
            if (legacy) PackageManager.GET_SIGNATURES else PackageManager.GET_SIGNING_CERTIFICATES
        )

        val signers = if (legacy) {
            info.signatures ?: emptyArray()
        } else {
            info.signingInfo?.apkContentsSigners ?: emptyArray()
        }
        require(signers.isNotEmpty()) { "No signing certificates found" }

        val certBytes = signers[0].toByteArray()

        val factory = CertificateFactory.getInstance("X.509")
        return factory.generateCertificate(certBytes.inputStream()) as X509Certificate
    }

    private fun PrivateKeyEntry.matchesAppCert(): Boolean {
        val appCert = getAppCertificate()
        val keyCert = this.certificate as X509Certificate
        return appCert.publicKey.encoded.contentEquals(keyCert.publicKey.encoded)
    }

}