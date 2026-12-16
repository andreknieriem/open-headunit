package com.andrerinas.openheadunit.connection.carplaynative.usb

import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneConfiguration.Configuration
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneConfiguration.Endpoint
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneConfiguration.Interface
import java.io.ByteArrayOutputStream

/** An iPhone's descriptors as a model and as the raw bytes usbfs gives `getRawDescriptors()`. */
object UsbDescriptorBytes {
    private val usbmux = Interface(1, 0, 0xff, 0xfe, 0x02, listOf(Endpoint(0x04, false, true), Endpoint(0x85, true, true)))
    private val ncmControl = Interface(2, 0, 0x02, 0x0d, 0x00, listOf(Endpoint(0x87, isIn = true, isBulk = false, isInterrupt = true)))
    private val ncmDataIdle = Interface(3, 0, 0x0a, 0x00, 0x01)
    private val ncmData = Interface(3, 1, 0x0a, 0x00, 0x01, listOf(Endpoint(0x86, true, true), Endpoint(0x05, false, true)))
    private val appleEthernet = Interface(4, 0, 0xff, 0xfd, 0x01, listOf(Endpoint(0x88, true, true), Endpoint(0x06, false, true)))
    private val ptp = Interface(0, 0, 0x06, 0x01, 0x01, listOf(Endpoint(0x81, true, true), Endpoint(0x02, false, true), Endpoint(0x83, true, false, isInterrupt = true)))

    /** An iPhone after the CarPlay mode request: four plain configurations, then two with NCM. */
    val iphone = listOf(
        Configuration(1, listOf(ptp)),
        Configuration(2, listOf(ptp, usbmux)),
        Configuration(3, listOf(ptp, usbmux)),
        Configuration(4, listOf(ptp, usbmux)),
        Configuration(5, listOf(usbmux, ncmControl, ncmDataIdle, ncmData)),
        Configuration(6, listOf(usbmux, ncmControl, ncmDataIdle, ncmData, appleEthernet)),
    )

    /** Raw usbfs bytes: device descriptor, then each configuration with CDC functional and IAD descriptors between. */
    fun encode(configurations: List<Configuration>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(18, 1, 0, 2, 0, 0, 0, 64, 0xac.toByte(), 0x05, 0xa8.toByte(), 0x12, 0, 0x10, 1, 2, 3, configurations.size.toByte()))
        for (configuration in configurations) {
            val body = ByteArrayOutputStream()
            body.write(byteArrayOf(8, 0x0b, 2, 2, 2, 0x0d, 0, 0)) // interface association: skipped
            for (i in configuration.interfaces) {
                body.write(byteArrayOf(9, 4, i.id.toByte(), i.alternate.toByte(), i.endpoints.size.toByte(), i.interfaceClass.toByte(), i.subclass.toByte(), i.protocol.toByte(), 0))
                if (i.interfaceClass == 0x02) body.write(byteArrayOf(13, 0x24, 0x0f, 5, 0, 0, 0, 0, 0xea.toByte(), 5, 0, 0, 0)) // CDC Ethernet
                for (e in i.endpoints) {
                    val type = if (e.isBulk) 2 else if (e.isInterrupt) 3 else 0
                    val size = if (e.maxPacketSize > 0) e.maxPacketSize else 512
                    body.write(byteArrayOf(7, 5, e.address.toByte(), type.toByte(), (size and 0xff).toByte(), (size shr 8).toByte(), 0))
                }
            }
            val total = 9 + body.size()
            out.write(byteArrayOf(9, 2, (total and 0xff).toByte(), (total shr 8).toByte(), configuration.interfaces.map { it.id }.distinct().size.toByte(), configuration.id.toByte(), 0, 0xc0.toByte(), 250.toByte()))
            out.write(body.toByteArray())
        }
        return out.toByteArray()
    }

}
