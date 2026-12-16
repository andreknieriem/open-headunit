package com.andrerinas.openheadunit.connection.carplaynative.usb

import com.andrerinas.openheadunit.utils.AppLog
import java.io.Closeable
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/** The usbfs calls the iPhone link needs below API 21, by interface number and endpoint address. Results are libusb codes. */
interface UsbFsHandle : Closeable {
    fun setConfiguration(value: Int): Int
    fun claim(number: Int): Int
    fun release(number: Int): Int
    fun setAlternate(number: Int, alternate: Int): Int

    /** The bytes moved, or -1 when none moved: the contract of `UsbDeviceConnection.bulkTransfer`. */
    fun bulk(endpoint: Int, buffer: ByteArray, length: Int, timeoutMs: Int): Int
}

/**
 * [UsbFsHandle] on a `UsbDeviceConnection` fd through the bundled libusb. The connection keeps the fd: close
 * this first. A bulk call holds the read lock, so [close] waits for it instead of freeing the handle under it.
 */
class LibusbIphoneHandle private constructor(private val pointer: Long) : UsbFsHandle {
    private val lock = ReentrantReadWriteLock()
    private var closed = false

    override fun setConfiguration(value: Int) = call { nativeSetConfiguration(pointer, value) }
    override fun claim(number: Int) = call { nativeClaim(pointer, number) }
    override fun release(number: Int) = call { nativeRelease(pointer, number) }
    override fun setAlternate(number: Int, alternate: Int) = call { nativeSetAlternate(pointer, number, alternate) }
    override fun bulk(endpoint: Int, buffer: ByteArray, length: Int, timeoutMs: Int) = call { nativeBulk(pointer, endpoint, buffer, length, timeoutMs) }

    override fun close() = lock.write {
        if (closed) return
        closed = true
        nativeClose(pointer)
    }

    private inline fun call(block: () -> Int): Int = lock.read { if (closed) -1 else block() }

    companion object {
        private val loaded: Boolean = try {
            System.loadLibrary("usb1.0")
            System.loadLibrary("usbhelper")
            true
        } catch (e: Throwable) {
            AppLog.e("LibusbIphoneHandle: native USB library missing (${e.message})")
            false
        }

        /** Null when the library is missing or libusb cannot wrap [fd]. */
        fun open(fd: Int): LibusbIphoneHandle? {
            if (!loaded) return null
            val pointer = nativeOpen(fd)
            return if (pointer == 0L) null else LibusbIphoneHandle(pointer)
        }

        @JvmStatic private external fun nativeOpen(fd: Int): Long
        @JvmStatic private external fun nativeSetConfiguration(pointer: Long, value: Int): Int
        @JvmStatic private external fun nativeClaim(pointer: Long, number: Int): Int
        @JvmStatic private external fun nativeRelease(pointer: Long, number: Int): Int
        @JvmStatic private external fun nativeSetAlternate(pointer: Long, number: Int, alternate: Int): Int
        @JvmStatic private external fun nativeBulk(pointer: Long, endpoint: Int, buffer: ByteArray, length: Int, timeout: Int): Int
        @JvmStatic private external fun nativeClose(pointer: Long)
    }
}
