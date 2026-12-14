package com.andrerinas.openheadunit.connection.carplaynative.usb

/**
 * Reads the descriptor model from `UsbDeviceConnection.getRawDescriptors()`, which usbfs fills with the device
 * descriptor and every configuration. Below API 21 Android shows only the active configuration, so this is the
 * only way to see the iPhone's CarPlay one there.
 */
object UsbRawDescriptors {
    private const val DEVICE = 0x01
    private const val CONFIGURATION = 0x02
    private const val INTERFACE = 0x04
    private const val ENDPOINT = 0x05
    private const val DEVICE_LENGTH = 18
    private const val NUM_CONFIGURATIONS_OFFSET = 17

    /** bNumConfigurations of the device descriptor, or 0 when [raw] does not start with one. */
    fun configurationCount(raw: ByteArray): Int =
        if (raw.size >= DEVICE_LENGTH && u8(raw, 0) == DEVICE_LENGTH && u8(raw, 1) == DEVICE) u8(raw, NUM_CONFIGURATIONS_OFFSET) else 0

    /** Every configuration in [raw], or an empty list when any descriptor length is out of bounds. */
    fun configurations(raw: ByteArray): List<IphoneConfiguration.Configuration> {
        val configurations = ArrayList<IphoneConfiguration.Configuration>()
        var configurationId = -1
        val interfaces = ArrayList<IphoneConfiguration.Interface>()
        var endpoints = ArrayList<IphoneConfiguration.Endpoint>()
        var current: IntArray? = null

        fun closeInterface() {
            val c = current ?: return
            interfaces += IphoneConfiguration.Interface(c[0], c[1], c[2], c[3], c[4], endpoints)
            endpoints = ArrayList()
            current = null
        }
        fun closeConfiguration() {
            closeInterface()
            if (configurationId >= 0) configurations += IphoneConfiguration.Configuration(configurationId, ArrayList(interfaces))
            interfaces.clear()
            configurationId = -1
        }

        var offset = 0
        while (offset < raw.size) {
            val length = u8(raw, offset)
            if (length < 2 || offset + length > raw.size) return emptyList()
            when (u8(raw, offset + 1)) {
                CONFIGURATION -> if (length >= 9) {
                    closeConfiguration()
                    configurationId = u8(raw, offset + 5)
                }
                INTERFACE -> if (length >= 9 && configurationId >= 0) {
                    closeInterface()
                    current = intArrayOf(u8(raw, offset + 2), u8(raw, offset + 3), u8(raw, offset + 5), u8(raw, offset + 6), u8(raw, offset + 7))
                }
                ENDPOINT -> if (length >= 7 && current != null) {
                    val address = u8(raw, offset + 2)
                    val type = u8(raw, offset + 3) and 0x03
                    val maxPacket = (u8(raw, offset + 4) or (u8(raw, offset + 5) shl 8)) and 0x7ff
                    endpoints += IphoneConfiguration.Endpoint(address, address and 0x80 != 0, isBulk = type == 2, isInterrupt = type == 3, maxPacketSize = maxPacket)
                }
            }
            offset += length
        }
        closeConfiguration()
        return configurations
    }

    private fun u8(raw: ByteArray, index: Int) = raw[index].toInt() and 0xff
}
