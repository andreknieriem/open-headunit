package com.andrerinas.openheadunit.connection.carplaynative

import android.app.Application
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityFixtures as F
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CarPlayLocalIdentityTest {

    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val b64: (String) -> ByteArray = { java.util.Base64.getMimeDecoder().decode(it) }

    @Before
    fun cleanDir() {
        CarPlayLocalIdentity.dir(context).deleteRecursively()
    }

    @Test
    fun `generated identity is valid P-256 PKCS7 that round-trips through strict import`() {
        val (pkcs7, key) = CarPlayLocalIdentity.generateIdentity()
        assertEquals(Der.Kind.SIGNED_DATA, Der.kind(pkcs7))
        val parsed = CarPlayIdentityImport.parse(pkcs7, key.encoded, b64)
        assertTrue("expected strict import Ok, got $parsed", parsed is CarPlayIdentityImport.Result.Ok)
        parsed as CarPlayIdentityImport.Result.Ok
        assertEquals(3, parsed.protocolMajor)

        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificates(ByteArrayInputStream(pkcs7)).single() as X509Certificate
        assertTrue(cert.subjectX500Principal.name.contains("O=OpenHeadunit"))
        assertTrue(cert.subjectX500Principal.name.contains("CN=Open Headunit"))

        val signer = FileSigner(pkcs7, key)
        val msg = byteArrayOf(10, 20, 30, 40)
        val digest = MessageDigest.getInstance("SHA-256").digest(msg)
        val rawSig = signer.sign(digest)
        assertEquals(64, rawSig.size)
        val verifier = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(cert.publicKey)
            update(msg)
        }
        assertTrue(verifier.verify(EcdsaSignature.rawToDer(rawSig)))
    }

    @Test
    fun `parseLocal accepts raw X509 DER and wraps it in PKCS7`() {
        val rawCert = F.der(F.EC_CERT)
        val rawKey = F.der(F.EC_KEY)
        assertEquals(Der.Kind.X509, Der.kind(rawCert))
        val loaded = CarPlayLocalIdentity.parseLocal(rawCert, rawKey, b64)
        assertNotNull(loaded)
        loaded!!
        assertEquals(CarPlayLocalIdentity.Source.X509_WRAPPED, loaded.source)
        assertEquals(Der.Kind.SIGNED_DATA, Der.kind(loaded.signer.certificate()))
        assertEquals(3, loaded.signer.protocolMajor())
        assertEquals(64, loaded.signer.sign(MessageDigest.getInstance("SHA-256").digest(byteArrayOf(7))).size)
    }

    @Test
    fun `parseLocal accepts PKCS7 and rejects mismatched or corrupt inputs`() {
        val loaded = CarPlayLocalIdentity.parseLocal(F.der(F.EC_PKCS7), F.der(F.EC_KEY), b64)
        assertNotNull(loaded)
        assertEquals(CarPlayLocalIdentity.Source.PKCS7, loaded!!.source)

        assertNull(CarPlayLocalIdentity.parseLocal(F.der(F.EC_CERT), F.der(F.RSA_KEY), b64))
        assertNull(CarPlayLocalIdentity.parseLocal(byteArrayOf(1, 2, 3), F.der(F.EC_KEY), b64))
    }

    @Test
    fun `loadOrCreate persists under no_backup offline-mfi and reuses it`() {
        val certFile = CarPlayLocalIdentity.certificateFile(context)
        val keyFile = CarPlayLocalIdentity.keyFile(context)
        assertEquals(File(context.noBackupFilesDir, "offline-mfi"), certFile.parentFile)

        val first = CarPlayLocalIdentity.loadOrCreate(context, b64)
        assertNotNull(first)
        assertTrue(certFile.isFile)
        assertTrue(keyFile.isFile)
        assertEquals(Der.Kind.SIGNED_DATA, Der.kind(certFile.readBytes()))

        val second = CarPlayLocalIdentity.loadOrCreate(context, b64)
        assertNotNull(second)
        assertArrayEquals(first!!.certificate(), second!!.certificate())
    }

    @Test
    fun `loadOrCreate loads existing raw X509 offline-mfi cert without overwriting disk`() {
        val dir = CarPlayLocalIdentity.dir(context).apply { mkdirs() }
        val rawCert = F.der(F.EC_CERT)
        val rawKey = F.der(F.EC_KEY)
        File(dir, CarPlayLocalIdentity.CERT_FILE).writeBytes(rawCert)
        File(dir, CarPlayLocalIdentity.KEY_FILE).writeBytes(rawKey)

        val signer = CarPlayLocalIdentity.loadOrCreate(context, b64)
        assertNotNull(signer)
        assertEquals(Der.Kind.SIGNED_DATA, Der.kind(signer!!.certificate()))
        // Original raw X.509 file on disk is left untouched.
        assertArrayEquals(rawCert, CarPlayLocalIdentity.certificateFile(context).readBytes())
    }

    @Test
    fun `loadOrCreate returns ephemeral signer without overwriting invalid files`() {
        val dir = CarPlayLocalIdentity.dir(context).apply { mkdirs() }
        val bad = byteArrayOf(0x01, 0x02, 0x03)
        File(dir, CarPlayLocalIdentity.CERT_FILE).writeBytes(bad)
        File(dir, CarPlayLocalIdentity.KEY_FILE).writeBytes(bad)

        val signer = CarPlayLocalIdentity.loadOrCreate(context, b64)
        assertNotNull(signer)
        assertEquals(Der.Kind.SIGNED_DATA, Der.kind(signer!!.certificate()))
        assertArrayEquals(bad, CarPlayLocalIdentity.certificateFile(context).readBytes())
    }

    @Test
    fun `backup policy blocks local identity below API 21 when backup is enabled`() {
        assertNull(CarPlayLocalIdentity.loadOrCreate(context, b64, sdk = 20, backupAllowed = true))
        assertTrue(!CarPlayLocalIdentity.certificateFile(context).exists())
        assertNotNull(CarPlayLocalIdentity.loadOrCreate(context, b64, sdk = 18, backupAllowed = false))
    }
}
