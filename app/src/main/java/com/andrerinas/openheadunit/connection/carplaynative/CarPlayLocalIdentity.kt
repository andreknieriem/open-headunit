package com.andrerinas.openheadunit.connection.carplaynative

import android.content.Context
import android.os.Build
import com.andrerinas.openheadunit.utils.AppLog
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Local / offline-MFi P-256 ECDSA fallback identity stored under `no_backup/offline-mfi/`.
 *
 * Parity with the earlier DiPlay / xcertplay `MfiTarget.LOCAL` + `loadOrCreateIdentity` path:
 * when no hardware MFi chip, Link service, or user-imported PKCS#7 identity is configured,
 * loads `offline-mfi/certificate.p7b` + `identity.pk8` (accepting both PKCS#7 SignedData and
 * raw X.509 DER certificates, wrapping raw X.509 into DER PKCS#7 for iAP2 `0xAA01`), or
 * generates and persists a self-signed P-256 identity so bring-up is not blocked by `NoSigner`.
 *
 * Note: stock iOS validates iAP2 certificates against Apple's MFi root chain and rejects a
 * self-signed local identity with `0xAA04 AuthenticationFailed`.
 *
 * Design informed by xcertplay (https://github.com/shilapi/xcertplay) and
 * DiPlay (https://github.com/shihabal3amri/DiPlay).
 */
object CarPlayLocalIdentity {

    const val DIR_NAME = "offline-mfi"
    const val CERT_FILE = "certificate.p7b"
    const val KEY_FILE = "identity.pk8"

    enum class Source { PKCS7, X509_WRAPPED, GENERATED, EPHEMERAL }

    class Loaded(val signer: FileSigner, val source: Source)

    private const val OID_SIGNED_DATA = "1.2.840.113549.1.7.2"
    private const val OID_DATA = "1.2.840.113549.1.7.1"
    private const val OID_ECDSA_SHA256 = "1.2.840.10045.4.3.2"
    private const val OID_COMMON_NAME = "2.5.4.3"
    private const val OID_ORGANIZATION = "2.5.4.10"
    private const val OID_BASIC_CONSTRAINTS = "2.5.29.19"
    private const val OID_KEY_USAGE = "2.5.29.15"
    private const val UTF8_STRING = 0x0C
    private const val DAY_MS = 86_400_000L
    private const val TEN_YEARS_MS = 10L * 365L * DAY_MS

    private val PEM_BLOCK = Regex("-----BEGIN ([A-Z0-9 ]*)-----([\\s\\S]*?)-----END \\1-----")
    private val P256_ORDER = BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)

    /** Same backup guard as [CarPlayIdentityFile]: API 21+ (`noBackupFilesDir`) or backup disabled. */
    fun available(sdk: Int, backupAllowed: Boolean): Boolean = CarPlayIdentityFile.storable(sdk, backupAllowed)

    fun available(context: Context, sdk: Int = Build.VERSION.SDK_INT): Boolean =
        available(sdk, CarPlayIdentityFile.backupAllowed(context))

    fun dir(context: Context): File = File(CarPlayIdentityFile.privateDir(context), DIR_NAME)

    fun certificateFile(context: Context): File = File(dir(context), CERT_FILE)

    fun keyFile(context: Context): File = File(dir(context), KEY_FILE)

    fun present(
        context: Context,
        sdk: Int = Build.VERSION.SDK_INT,
        backupAllowed: Boolean = CarPlayIdentityFile.backupAllowed(context),
    ): Boolean = available(sdk, backupAllowed) && certificateFile(context).isFile && keyFile(context).isFile

    /**
     * Loads the persisted identity under `no_backup/offline-mfi/`, or generates and saves a new
     * self-signed P-256 ECDSA identity when absent. Returns null only when private storage is
     * disallowed by the backup policy. Existing corrupt/mismatched files are never overwritten;
     * an ephemeral in-memory signer is returned instead.
     */
    @Synchronized
    fun loadOrCreate(
        context: Context,
        base64: (String) -> ByteArray,
        sdk: Int = Build.VERSION.SDK_INT,
        backupAllowed: Boolean = CarPlayIdentityFile.backupAllowed(context),
    ): FileSigner? {
        if (!available(sdk, backupAllowed)) return null
        val certFile = certificateFile(context)
        val pk8File = keyFile(context)
        if (certFile.isFile && pk8File.isFile) {
            val loaded = try {
                parseLocal(certFile.readBytes(), pk8File.readBytes(), base64)
            } catch (_: Exception) {
                null
            }
            if (loaded != null) {
                val detail = when (loaded.source) {
                    Source.PKCS7 -> "PKCS#7"
                    Source.X509_WRAPPED -> "raw X.509 wrapped as PKCS#7"
                    else -> loaded.source.name
                }
                AppLog.i("CarPlayLocalIdentity: loaded offline-mfi identity ($detail)")
                return loaded.signer
            }
            val (pkcs7, key) = generateIdentity()
            AppLog.w("CarPlayLocalIdentity: existing offline-mfi files are invalid; using ephemeral self-signed P-256 identity (not Apple-trusted)")
            return FileSigner(pkcs7, key)
        }
        val (pkcs7, key) = generateIdentity()
        try {
            val targetDir = dir(context)
            targetDir.mkdirs()
            certFile.writeBytes(pkcs7)
            pk8File.writeBytes(key.encoded)
            pk8File.setReadable(false, false)
            pk8File.setReadable(true, true)
            pk8File.setWritable(false, false)
            pk8File.setWritable(true, true)
            AppLog.w("CarPlayLocalIdentity: generated local self-signed P-256 identity in $DIR_NAME (not Apple-trusted)")
        } catch (e: Exception) {
            AppLog.w("CarPlayLocalIdentity: failed to persist $DIR_NAME identity (${e.javaClass.simpleName}); using in-memory copy")
        }
        return FileSigner(pkcs7, key)
    }

    /**
     * Parses either a PKCS#7 SignedData certificate or a raw X.509 certificate (DER or PEM) paired
     * with an unencrypted PKCS#8 P-256 EC or RSA private key. Raw X.509 certificates are wrapped in
     * DER PKCS#7 SignedData so [FileSigner.certificate] satisfies the iAP2 wire format contract.
     */
    fun parseLocal(certBytes: ByteArray, keyBytes: ByteArray, base64: (String) -> ByteArray): Loaded? {
        val strict = CarPlayIdentityImport.parse(certBytes, keyBytes, base64) as? CarPlayIdentityImport.Result.Ok
        if (strict != null) return Loaded(FileSigner(strict.certificate, strict.key), Source.PKCS7)

        val certDer = decodePemOrDer(certBytes, base64) ?: return null
        val keyDer = decodePemOrDer(keyBytes, base64) ?: return null
        if (Der.kind(certDer) != Der.Kind.X509 || Der.kind(keyDer) != Der.Kind.PKCS8) return null
        val privateKey = parseKey(keyDer) ?: return null
        if (privateKey is ECPrivateKey && privateKey.params.order != P256_ORDER) return null
        val cert = try {
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certDer)) as? X509Certificate
        } catch (_: Exception) {
            null
        } ?: return null
        val pkcs7 = wrapX509AsPkcs7(certDer)
        val signer = FileSigner(pkcs7, privateKey)
        return if (matches(signer, cert)) Loaded(signer, Source.X509_WRAPPED) else null
    }

    /** Wraps a single DER-encoded X.509 certificate inside a minimal DER PKCS#7 SignedData envelope (RFC 5652). */
    fun wrapX509AsPkcs7(x509Der: ByteArray): ByteArray {
        val signedData = Der.sequence(
            Der.integer(BigInteger.ONE),
            Der.set(),
            Der.sequence(Der.oid(OID_DATA)),
            Der.explicit(0, x509Der),
            Der.set(),
        )
        return Der.sequence(
            Der.oid(OID_SIGNED_DATA),
            Der.explicit(0, signedData),
        )
    }

    /** Generates a self-signed P-256 ECDSA certificate wrapped in DER PKCS#7 SignedData plus its PKCS#8 private key. */
    fun generateIdentity(nowMillis: Long = System.currentTimeMillis()): Pair<ByteArray, PrivateKey> {
        val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

        val name = Der.sequence(
            rdn(OID_ORGANIZATION, "OpenHeadunit"),
            rdn(OID_COMMON_NAME, "Open Headunit"),
        )
        // RFC 5758: ECDSA AlgorithmIdentifier omits the parameters field (no NULL).
        val signatureAlgorithm = Der.sequence(Der.oid(OID_ECDSA_SHA256))
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)
        val validity = Der.sequence(time(nowMillis - DAY_MS), time(nowMillis + TEN_YEARS_MS))
        val extensions = Der.sequence(
            extension(OID_BASIC_CONSTRAINTS, critical = true, Der.sequence(Der.boolean(true))),
            // digitalSignature (bit 0) + keyCertSign (bit 5) = 0x84 with 2 unused trailing bits.
            extension(OID_KEY_USAGE, critical = true, Der.bitString(byteArrayOf(0x84.toByte()), unusedBits = 2)),
        )
        val tbs = Der.sequence(
            Der.explicit(0, Der.integer(BigInteger.valueOf(2))),
            Der.integer(serial),
            signatureAlgorithm,
            name,
            validity,
            name,
            pair.public.encoded,
            Der.explicit(3, extensions),
        )
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(pair.private)
            update(tbs)
        }.sign()
        val x509Der = Der.sequence(tbs, signatureAlgorithm, Der.bitString(signature))
        return wrapX509AsPkcs7(x509Der) to pair.private
    }

    private fun decodePemOrDer(bytes: ByteArray, base64: (String) -> ByteArray): ByteArray? {
        val text = String(bytes, Charsets.ISO_8859_1)
        if (!text.trimStart().startsWith("-----BEGIN")) return bytes
        val block = PEM_BLOCK.find(text) ?: return null
        return try {
            base64(block.groupValues[2].replace(Regex("\\s"), ""))
        } catch (_: Exception) {
            null
        }
    }

    private fun parseKey(der: ByteArray): PrivateKey? {
        val spec = PKCS8EncodedKeySpec(der)
        for (algorithm in listOf("EC", "RSA")) {
            try { return KeyFactory.getInstance(algorithm).generatePrivate(spec) } catch (_: Exception) { }
        }
        return null
    }

    private fun matches(signer: FileSigner, cert: X509Certificate): Boolean = try {
        val message = byteArrayOf(1, 2, 3, 4)
        val ec = signer.protocolMajor() == 3
        val digest = MessageDigest.getInstance(if (ec) "SHA-256" else "SHA-1").digest(message)
        val signature = signer.sign(digest)
        val verifier = Signature.getInstance(if (ec) "SHA256withECDSA" else "SHA1withRSA")
        verifier.initVerify(cert.publicKey)
        verifier.update(message)
        verifier.verify(if (ec) EcdsaSignature.rawToDer(signature) else signature)
    } catch (_: Exception) {
        false
    }

    private fun rdn(oid: String, value: String): ByteArray =
        Der.set(Der.sequence(Der.oid(oid), Der.tlv(UTF8_STRING, value.toByteArray(Charsets.UTF_8))))

    private fun extension(oid: String, critical: Boolean, value: ByteArray): ByteArray =
        if (critical) Der.sequence(Der.oid(oid), Der.boolean(true), Der.octetString(value))
        else Der.sequence(Der.oid(oid), Der.octetString(value))

    private fun time(millis: Long): ByteArray {
        val utc = millis < 2_524_608_000_000L // 2050-01-01T00:00:00Z
        val format = SimpleDateFormat(if (utc) "yyMMddHHmmss'Z'" else "yyyyMMddHHmmss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return Der.tlv(if (utc) 0x17 else 0x18, format.format(Date(millis)).toByteArray(Charsets.US_ASCII))
    }
}
