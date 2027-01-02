package com.andrerinas.openheadunit.utils.adb

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdbCryptoSignatureTest {

    @get:Rule val folder = TemporaryFolder()

    /** adbd checks a PKCS#1 v1.5 signature over the token as a SHA-1 digest. */
    @Test fun `a saved key signs a token the way adbd verifies it`() {
        val privateFile = folder.newFile()
        val publicFile = folder.newFile()
        AdbCrypto.generateAdbKeyPair().saveAdbKeyPair(privateFile, publicFile)
        val token = ByteArray(20) { (it * 7).toByte() }

        val signed = AdbCrypto.loadAdbKeyPair(privateFile, publicFile).signAdbTokenPayload(token)

        val sha1Info = byteArrayOf(48, 33, 48, 9, 6, 5, 43, 14, 3, 2, 26, 5, 0, 4, 20)
        val check = Signature.getInstance("NONEwithRSA")
        check.initVerify(KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicFile.readBytes())))
        check.update(sha1Info + token)
        assertTrue(check.verify(signed))
    }
}
