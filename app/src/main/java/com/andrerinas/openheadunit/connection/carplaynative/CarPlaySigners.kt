package com.andrerinas.openheadunit.connection.carplaynative

import android.content.Context
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.Location
import com.andrerinas.openheadunit.utils.AppLog
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** The one signer factory, for wired and wireless. It does no I2C, and on a unit with a chip it parses no file. */
object CarPlaySigners {

    /** Set when a chip signature fails: a valid imported file then goes first. Process-wide, since each attach builds a new source. */
    @Volatile
    var chipSignFailed = false

    /** Moved by a saved identity or a newly saved chip, so a listener that runs knows its signer is old. */
    val revision = AtomicInteger()

    fun create(context: Context, base64: (String) -> ByteArray): CarPlaySignerSource? = create(
        chip = MfiChipFile.read(context),
        imported = { CarPlayIdentityFile.signer(context, base64) },
        forget = { MfiChipFile.write(context, null) },
    )

    /** A chip-first source for a confirmed [chip], else the [imported] signer, else null. */
    fun create(
        chip: Location?,
        imported: () -> CarPlaySigner?,
        forget: () -> Unit,
        calls: I2cBusCalls = NativeI2cCalls,
        nanoClock: () -> Long = System::nanoTime,
        sleepNanos: (Long) -> Unit = MfiChipProbe::sleep,
    ): CarPlaySignerSource? = if (chip == null) imported() else ChipFirstSource(chip, imported, forget, calls, nanoClock, sleepNanos)
}

/** The chip a probe read, in a small file beside the identity, so it stays out of an Android backup. */
object MfiChipFile {

    private fun file(context: Context) = File(CarPlayIdentityFile.privateDir(context), "carplay/mfi-chip")

    /** Null for no file and for a malformed one. No I2C. */
    fun read(context: Context): Location? = try {
        file(context).takeIf { it.isFile }?.let { Location.parse(it.readText().trim()) }
    } catch (e: IOException) {
        null
    }

    fun write(context: Context, location: Location?) {
        val file = file(context)
        if (location != null && location != read(context)) CarPlaySigners.revision.incrementAndGet()
        try {
            if (location == null) {
                file.delete()
            } else {
                file.parentFile?.mkdirs()
                file.writeText(location.stored())
            }
        } catch (e: IOException) {
            AppLog.w("CarPlayNative: the MFi chip location was not saved (${e.message})")
        }
    }
}

/**
 * Each [identity] is the chip at [location], else the imported file. No descriptor stays open between calls.
 * The chip sequence follows LIVI (https://github.com/f-io/LIVI), crate iap2-mfi.
 */
private class ChipFirstSource(
    private val location: Location,
    private val imported: () -> CarPlaySigner?,
    private val forget: () -> Unit,
    private val calls: I2cBusCalls,
    private val nanoClock: () -> Long,
    private val sleepNanos: (Long) -> Unit,
) : CarPlaySignerSource {

    override fun identity(): CarPlaySigner {
        if (CarPlaySigners.chipSignFailed) {
            imported()?.let {
                AppLog.i("CarPlayNative: signs with the imported file; the last MFi chip signature failed")
                return it
            }
        }
        val read = try {
            onChip(MfiChipProbe::identify)
        } catch (e: SignerInterruptedException) {
            throw e
        } catch (e: SignerException) {
            val file = imported() ?: throw SignerException("${e.message}, and no identity file is imported")
            AppLog.i("CarPlayNative: signs with the imported file; the MFi chip was passed over (${e.message})")
            return file
        }
        AppLog.i("CarPlayNative: signs with the MFi chip on i2c-${location.bus} at 0x${location.address.toString(16)}")
        return ReadChip(read)
    }

    /** The chip whose certificate and major are read. */
    private inner class ReadChip(private val read: MfiChipIdentity) : CarPlaySigner {
        override fun protocolMajor(): Int = read.protocolMajor

        override fun certificate(): ByteArray = read.certificate.copyOf()

        override fun sign(challenge: ByteArray): ByteArray = try {
            onChip { it.sign(challenge) }.also { CarPlaySigners.chipSignFailed = false }
        } catch (e: SignerInterruptedException) {
            throw e
        } catch (e: SignerException) {
            CarPlaySigners.chipSignFailed = true
            AppLog.w("CarPlayNative: the MFi chip signature failed (${e.message}); an imported file goes first from now")
            throw e
        }
    }

    /** One bus visit: open, probe the saved address, run [block], close. */
    private fun <T> onChip(block: (MfiChipClient) -> T): T = I2cBus.visit(calls, location.bus, ::refused) { bus ->
        val client = MfiChipClient(bus, nanoClock, sleepNanos, intArrayOf(location.address))
        if (!client.probe()) {
            throw SignerException(if (bus.wasBusy(location.address)) "the MFi chip address is in use" else "the MFi chip does not answer")
        }
        block(client)
    }

    /** A denied or absent bus forgets the saved chip; a busy or slow one may answer next time. */
    private fun refused(failure: I2cFailure): Nothing {
        if (failure == I2cFailure.DENIED || failure == I2cFailure.ABSENT) forget()
        throw SignerException("the MFi bus i2c-${location.bus} did not open ($failure)")
    }
}
