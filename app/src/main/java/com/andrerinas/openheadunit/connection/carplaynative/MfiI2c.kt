package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.utils.AppLog
import java.io.Closeable

// The I2C access to the MFi chip follows LIVI (https://github.com/f-io/LIVI), crate iap2-mfi.

/** The five kernel calls on an I2C bus node. A negative result is -errno. */
interface I2cBusCalls {
    fun open(path: String): Int
    fun select(fd: Int, address: Int): Int
    fun read(fd: Int, buffer: ByteArray): Int
    fun write(fd: Int, buffer: ByteArray): Int
    fun close(fd: Int)
}

/** [I2cBusCalls] on `mfi_i2c.c`. A missing library is a failed open. */
object NativeI2cCalls : I2cBusCalls {
    private const val ENOSYS = 38

    private val loaded: Boolean by lazy {
        try {
            System.loadLibrary("usb1.0")
            System.loadLibrary("usbhelper")
            true
        } catch (e: Throwable) {
            AppLog.e("NativeI2cCalls: native library missing (${e.message})")
            false
        }
    }

    override fun open(path: String): Int = if (loaded) nativeOpen(path) else -ENOSYS

    // The calls below take a descriptor, and only a loaded library gives one.
    override fun select(fd: Int, address: Int): Int = nativeSelect(fd, address)
    override fun read(fd: Int, buffer: ByteArray): Int = nativeRead(fd, buffer)
    override fun write(fd: Int, buffer: ByteArray): Int = nativeWrite(fd, buffer)
    override fun close(fd: Int) = nativeClose(fd)

    @JvmStatic private external fun nativeOpen(path: String): Int
    @JvmStatic private external fun nativeSelect(fd: Int, address: Int): Int
    @JvmStatic private external fun nativeRead(fd: Int, buffer: ByteArray): Int
    @JvmStatic private external fun nativeWrite(fd: Int, buffer: ByteArray): Int
    @JvmStatic private external fun nativeClose(fd: Int)
}

/** Why a bus did not open, from the errno of the open. */
enum class I2cFailure {
    DENIED, IN_USE, ABSENT, FAILED;

    companion object {
        private const val EPERM = 1
        private const val ENOENT = 2
        private const val ENXIO = 6
        private const val EACCES = 13
        const val EBUSY = 16
        private const val ENODEV = 19

        fun ofOpen(errno: Int): I2cFailure = when (errno) {
            EACCES, EPERM -> DENIED
            EBUSY -> IN_USE
            ENOENT, ENODEV, ENXIO -> ABSENT
            else -> FAILED
        }
    }
}

sealed class I2cOpen {
    class Opened(val bus: I2cBus) : I2cOpen()
    class Refused(val failure: I2cFailure) : I2cOpen()
}

/** [I2cTransport] over one open bus node. Separate write and read calls, so no repeated start. */
class I2cBus private constructor(private val calls: I2cBusCalls, private val fd: Int) : I2cTransport, Closeable {
    private var selected = -1
    private val busy = HashSet<Int>()
    private val readErrors = HashMap<Int, Int>()
    private var closed = false

    /** The errno of the last failed read at [address], or null. */
    fun readError(address: Int): Int? = readErrors[address]

    /** True when a kernel driver held [address] at a select. */
    fun wasBusy(address: Int): Boolean = address in busy

    override fun write(address: Int, bytes: ByteArray): Boolean = select(address) && calls.write(fd, bytes) == bytes.size

    override fun read(address: Int, count: Int): ByteArray? {
        if (!select(address)) return null
        val buffer = ByteArray(count)
        val result = calls.read(fd, buffer)
        if (result < 0) readErrors[address] = -result
        return if (result == count) buffer else null
    }

    private fun select(address: Int): Boolean {
        if (closed) return false
        if (address == selected) return true
        val result = calls.select(fd, address)
        if (result == -I2cFailure.EBUSY) busy.add(address)
        selected = if (result == 0) address else -1
        return result == 0
    }

    override fun close() {
        if (closed) return
        closed = true
        calls.close(fd)
    }

    companion object {
        private val visitLock = Any()

        fun open(calls: I2cBusCalls, path: String): I2cOpen {
            val fd = calls.open(path)
            return if (fd < 0) I2cOpen.Refused(I2cFailure.ofOpen(-fd)) else I2cOpen.Opened(I2cBus(calls, fd))
        }

        /**
         * One open-to-close visit of bus [number]. One visit runs at a time in the process, so a Settings
         * probe cannot interleave with a signature.
         */
        fun <T> visit(calls: I2cBusCalls, number: Int, refused: (I2cFailure) -> T, block: (I2cBus) -> T): T =
            synchronized(visitLock) {
                when (val opened = open(calls, "/dev/i2c-$number")) {
                    is I2cOpen.Refused -> refused(opened.failure)
                    is I2cOpen.Opened -> opened.bus.use(block)
                }
            }
    }
}
