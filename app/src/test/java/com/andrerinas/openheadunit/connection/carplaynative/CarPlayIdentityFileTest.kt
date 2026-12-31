package com.andrerinas.openheadunit.connection.carplaynative

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityFixtures as F
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.Location
import com.andrerinas.openheadunit.utils.Settings
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

// Robolectric puts Conscrypt first, so this also runs the signing path on the provider Android uses.
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CarPlayIdentityFileTest {

    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val b64: (String) -> ByteArray = { java.util.Base64.getMimeDecoder().decode(it) }

    private fun ok(cert: String, key: String) =
        CarPlayIdentityImport.parse(cert.toByteArray(), key.toByteArray(), b64) as CarPlayIdentityImport.Result.Ok

    @Test
    fun `the stored files are DER and give a signer after a restart`() {
        val saved = ok(F.EC_PKCS7, F.EC_KEY)
        CarPlayIdentityFile.save(context, saved)
        assertArrayEquals(F.der(F.EC_PKCS7), CarPlayIdentityFile.certificateFile(context).readBytes())
        assertEquals("certificate.p7b", CarPlayIdentityFile.certificateFile(context).name)
        assertEquals("identity.pk8", CarPlayIdentityFile.keyFile(context).name)
        // Both files sit outside the cloud backup.
        for (f in listOf(CarPlayIdentityFile.certificateFile(context), CarPlayIdentityFile.keyFile(context))) {
            assertEquals(java.io.File(context.noBackupFilesDir, "carplay"), f.parentFile)
        }
        assertTrue(CarPlayIdentityFile.isValid(context, b64))
        val signer = CarPlayIdentityFile.signer(context, b64)!!
        assertEquals(3, signer.protocolMajor())
        assertEquals(64, signer.sign(MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1))).size)
    }

    @Test
    fun `an RSA identity signs through Conscrypt`() {
        CarPlayIdentityFile.save(context, ok(F.RSA_PKCS7, F.RSA_KEY))
        val signer = CarPlayIdentityFile.signer(context, b64)!!
        assertEquals(2, signer.protocolMajor())
        assertEquals(256, signer.sign(MessageDigest.getInstance("SHA-1").digest(byteArrayOf(1))).size)
    }

    @Test
    fun `a missing or damaged file is no signer`() {
        CarPlayIdentityFile.certificateFile(context).delete()
        CarPlayIdentityFile.keyFile(context).delete()
        assertNull(CarPlayIdentityFile.signer(context, b64))
        CarPlayIdentityFile.save(context, ok(F.EC_PKCS7, F.EC_KEY))
        assertNotNull(CarPlayIdentityFile.signer(context, b64))
        CarPlayIdentityFile.keyFile(context).writeBytes(byteArrayOf(1, 2, 3))
        assertFalse(CarPlayIdentityFile.isValid(context, b64))
    }

    @Test
    fun `below API 21 with backup on nothing is stored and nothing is read`() {
        CarPlayIdentityFile.certificateFile(context).delete()
        CarPlayIdentityFile.keyFile(context).delete()
        assertFalse(CarPlayIdentityFile.save(context, ok(F.EC_PKCS7, F.EC_KEY), sdk = 20, backupAllowed = true))
        assertFalse(CarPlayIdentityFile.certificateFile(context).exists())
        assertFalse(CarPlayIdentityFile.keyFile(context).exists())
        // Files a newer system left behind are not read either.
        assertTrue(CarPlayIdentityFile.save(context, ok(F.EC_PKCS7, F.EC_KEY), sdk = 21, backupAllowed = true))
        assertNull(CarPlayIdentityFile.signer(context, b64, sdk = 20, backupAllowed = true))
        assertFalse(CarPlayIdentityFile.isValid(context, b64, sdk = 20, backupAllowed = true))
        assertFalse(CarPlayIdentityFile.present(context, sdk = 20, backupAllowed = true))
        assertTrue(CarPlayIdentityFile.present(context, sdk = 21, backupAllowed = true))
    }

    @Test
    fun `below API 21 with backup off the key is stored and read`() {
        CarPlayIdentityFile.certificateFile(context).delete()
        CarPlayIdentityFile.keyFile(context).delete()
        assertTrue(CarPlayIdentityFile.save(context, ok(F.EC_PKCS7, F.EC_KEY), sdk = 18, backupAllowed = false))
        assertTrue(CarPlayIdentityFile.present(context, sdk = 18, backupAllowed = false))
        assertNotNull(CarPlayIdentityFile.signer(context, b64, sdk = 18, backupAllowed = false))
    }

    @Test
    fun `only API 21 or an app out of backup may store the key`() {
        assertTrue(CarPlayIdentityFile.storable(21, backupAllowed = true))
        assertTrue(CarPlayIdentityFile.storable(16, backupAllowed = false))
        assertFalse(CarPlayIdentityFile.storable(20, backupAllowed = true))
    }

    @Test
    @Config(application = Application::class, sdk = [23, 35])
    fun `on API 21 and later the app keeps backup on, as before`() {
        assertTrue(CarPlayIdentityFile.backupAllowed(context))
    }

    private fun chipContext(): Context {
        val root = java.nio.file.Files.createTempDirectory("mfi").toFile()
        val chipContext = mock(Context::class.java)
        `when`(chipContext.noBackupFilesDir).thenReturn(root.resolve("no_backup"))
        `when`(chipContext.filesDir).thenReturn(root.resolve("files"))
        return chipContext
    }

    @Test
    fun `the saved chip reads back, and a missing or malformed file is no chip`() {
        val chipContext = chipContext()
        assertNull(MfiChipFile.read(chipContext))
        MfiChipFile.write(chipContext, Location(5, 0x11))
        assertEquals(Location(5, 0x11), MfiChipFile.read(chipContext))
        val file = File(chipContext.noBackupFilesDir, "carplay/mfi-chip")
        assertTrue(file.isFile)
        file.writeText("5:")
        assertNull(MfiChipFile.read(chipContext))
        MfiChipFile.write(chipContext, Location(1, 0x10))
        MfiChipFile.write(chipContext, null)
        assertFalse(file.exists())
        assertNull(MfiChipFile.read(chipContext))
    }

    @Test
    fun `a saved chip turns native CarPlay on with no import, and neither leaves it off`() {
        val chipContext = chipContext()
        val app = mock(App::class.java)
        val component = mock(AppComponent::class.java)
        val settings = mock(Settings::class.java)
        `when`(chipContext.applicationContext).thenReturn(app)
        `when`(chipContext.applicationInfo).thenReturn(ApplicationInfo())
        `when`(component.settings).thenReturn(settings)
        `when`(settings.showsCarPlay()).thenReturn(true)
        `when`(settings.carPlayNativeEnabled).thenReturn(true)
        App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))

        assertFalse(CarPlayNativeWiring.enabled(chipContext))
        MfiChipFile.write(chipContext, Location(5, 0x10))
        assertTrue(CarPlayNativeWiring.enabled(chipContext))
    }

    @Test
    fun `a saved identity and a new chip location move the signer revision`() {
        var last = CarPlaySigners.revision.get()
        fun moved(): Boolean = CarPlaySigners.revision.get().let { now -> (now != last).also { last = now } }

        assertTrue(CarPlayIdentityFile.save(context, ok(F.EC_PKCS7, F.EC_KEY)))
        assertTrue(moved())
        MfiChipFile.write(context, Location(5, 0x10))
        assertTrue(moved())
        // A probe that finds the same chip again must not restart the listener.
        MfiChipFile.write(context, Location(5, 0x10))
        assertFalse(moved())
        MfiChipFile.write(context, null)
        assertFalse(moved())
    }
}
