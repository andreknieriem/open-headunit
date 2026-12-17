package com.andrerinas.openheadunit.connection.carplaynative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CarPlayIdentityLocalFilesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `chooseStrategy uses OPEN_DOCUMENT on API 19+ when available and LOCAL_FALLBACK otherwise`() {
        assertEquals(
            CarPlayIdentityLocalFiles.PickerStrategy.OPEN_DOCUMENT,
            CarPlayIdentityLocalFiles.chooseStrategy(sdkInt = 29, canOpenDocument = true),
        )
        assertEquals(
            CarPlayIdentityLocalFiles.PickerStrategy.LOCAL_FALLBACK,
            CarPlayIdentityLocalFiles.chooseStrategy(sdkInt = 29, canOpenDocument = false),
        )
        assertEquals(
            CarPlayIdentityLocalFiles.PickerStrategy.LOCAL_FALLBACK,
            CarPlayIdentityLocalFiles.chooseStrategy(sdkInt = 17, canOpenDocument = true),
        )
    }

    @Test
    fun `isCandidateFile filters by allowed extensions and 64 KiB size cap`() {
        assertTrue(CarPlayIdentityLocalFiles.isCandidateFile("mfi.pem", 1200))
        assertTrue(CarPlayIdentityLocalFiles.isCandidateFile("CERT.CRT", 512))
        assertTrue(CarPlayIdentityLocalFiles.isCandidateFile("private.key", 256))
        assertTrue(CarPlayIdentityLocalFiles.isCandidateFile("chain.p7b", 2048))
        assertTrue(CarPlayIdentityLocalFiles.isCandidateFile("identity.pk8", 138))
        assertTrue(CarPlayIdentityLocalFiles.isCandidateFile("identity.p8", 138))
        assertFalse(CarPlayIdentityLocalFiles.isCandidateFile("empty.pem", 0))
        assertFalse(CarPlayIdentityLocalFiles.isCandidateFile("huge.pem", CarPlayIdentityLocalFiles.MAX_FILE_BYTES + 1))
        assertFalse(CarPlayIdentityLocalFiles.isCandidateFile("photo.jpg", 1200))
        assertFalse(CarPlayIdentityLocalFiles.isCandidateFile("noext", 1200))
        assertFalse(CarPlayIdentityLocalFiles.isCandidateFile(".pem", 1200))
    }

    @Test
    fun `findCandidateFiles scans root and one subfolder level, skips hidden dirs and duplicates`() {
        val download = tmp.newFolder("Download")
        val sub = File(download, "carplay").apply { mkdirs() }
        val deep = File(sub, "nested").apply { mkdirs() }
        val hidden = File(download, ".hidden").apply { mkdirs() }

        val cert = File(download, "cert.pem").apply { writeText("cert"); setLastModified(2000L) }
        val key = File(sub, "key.pem").apply { writeText("key"); setLastModified(3000L) }
        File(deep, "too_deep.pem").writeText("deep")
        File(hidden, "secret.pem").writeText("hidden")
        File(download, "readme.txt").writeText("ignore")

        // Pass download twice to verify deduplication
        val found = CarPlayIdentityLocalFiles.findCandidateFiles(listOf(download, download))
        assertEquals(listOf(key.canonicalPath, cert.canonicalPath), found.map { it.canonicalPath })
        assertEquals("cert.pem (Download)", CarPlayIdentityLocalFiles.displayLabel(cert))
        assertEquals("key.pem (carplay)", CarPlayIdentityLocalFiles.displayLabel(key))
    }
}
