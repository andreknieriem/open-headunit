package com.andrerinas.openheadunit.decoder.audio

/**
 * Pure policy for dynamic microphone input device selection, Bluetooth SCO/BLE routing,
 * and automatic fallback to the system default microphone when a chosen device is offline.
 *
 * Uses raw `AudioDeviceInfo.TYPE_*` integer constants so the logic stays pure JVM and unit-testable
 * across all minSdk levels (API 16+).
 */
object MicInputDevicePolicy {

    // Mirrors of android.media.AudioDeviceInfo.TYPE_* constants (API 23+ / API 31+).
    const val TYPE_WIRED_HEADSET = 3
    const val TYPE_BLUETOOTH_SCO = 7
    const val TYPE_USB_DEVICE = 11
    const val TYPE_USB_ACCESSORY = 12
    const val TYPE_BUILTIN_MIC = 15
    const val TYPE_USB_HEADSET = 22
    const val TYPE_BLE_HEADSET = 26

    /** Minimum Android API for `AudioManager.getDevices` and `AudioRecord.setPreferredDevice`. */
    const val DEVICE_PICKER_API_FLOOR = 23

    /** Minimum Android API for `AudioManager.setCommunicationDevice` (no global MODE_IN_COMMUNICATION needed). */
    const val COMM_DEVICE_API_FLOOR = 31

    private const val KEY_SEP = "|"

    /** Lightweight snapshot of an Android `AudioDeviceInfo` input or communication sink. */
    data class Device(
        val id: Int,
        val type: Int,
        val productName: String,
        val address: String = "",
    ) {
        /**
         * Stable persistence key across reconnects and reboots (where `AudioDeviceInfo.id` changes).
         * Format: `<type>|<address>|<productName>`.
         */
        val storageKey: String
            get() = "$type$KEY_SEP${address.trim()}$KEY_SEP${productName.trim()}"
    }

    /** Parsed representation of a stored [Device.storageKey]. */
    data class StoredDevice(
        val type: Int,
        val address: String,
        val productName: String,
    )

    sealed class Resolution {
        /** No preferred device configured — let Android pick the default microphone. */
        object SystemDefault : Resolution()

        /** The preferred device is currently connected and should be targeted via `setPreferredDevice`. */
        data class Selected(val device: Device) : Resolution()

        /**
         * The user picked a specific device (e.g. a Bluetooth headset), but it is not currently
         * connected. Fall back cleanly to the default microphone instead of stalling on SCO.
         */
        data class FallbackToDefault(val missing: StoredDevice) : Resolution()
    }

    /** Whether [deviceType] is a real user-facing microphone input worth offering in the picker. */
    fun isSelectableInputType(deviceType: Int): Boolean = when (deviceType) {
        TYPE_BUILTIN_MIC,
        TYPE_WIRED_HEADSET,
        TYPE_BLUETOOTH_SCO,
        TYPE_USB_DEVICE,
        TYPE_USB_ACCESSORY,
        TYPE_USB_HEADSET,
        TYPE_BLE_HEADSET -> true
        else -> false
    }

    /** Whether capturing from [deviceType] requires activating Bluetooth SCO / BLE communication routing. */
    fun needsBluetoothRouting(deviceType: Int): Boolean =
        deviceType == TYPE_BLUETOOTH_SCO || deviceType == TYPE_BLE_HEADSET

    /**
     * On Android 12+ (API 31+), `AudioManager.setCommunicationDevice()` + `AudioRecord.setPreferredDevice()`
     * routes Bluetooth mic audio without switching the global audio mode to `MODE_IN_COMMUNICATION`
     * (which in Self Mode causes Android Auto / Gemini on the same phone to cancel mic capture).
     * Below API 31, legacy `startBluetoothSco()` still needs `MODE_IN_COMMUNICATION`.
     */
    fun shouldSetCommunicationMode(sdkInt: Int): Boolean = sdkInt < COMM_DEVICE_API_FLOOR

    fun parseKey(raw: String?): StoredDevice? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val first = trimmed.indexOf(KEY_SEP)
        if (first <= 0) return null
        val second = trimmed.indexOf(KEY_SEP, first + 1)
        if (second < 0) return null
        val type = trimmed.substring(0, first).toIntOrNull() ?: return null
        val address = trimmed.substring(first + 1, second).trim()
        val name = trimmed.substring(second + 1).trim()
        return StoredDevice(type = type, address = address, productName = name)
    }

    /**
     * Resolves [storedKey] against [availableInputs]:
     * 1. Exact key match (type + address + productName).
     * 2. Same type + non-empty address match (in case the Bluetooth device was renamed).
     * 3. Same type + non-empty productName match (when Android masks or omits the address).
     * 4. For `TYPE_BUILTIN_MIC`, any built-in mic if only one exists.
     * 5. Otherwise [Resolution.FallbackToDefault].
     */
    fun resolve(storedKey: String?, availableInputs: List<Device>): Resolution {
        val stored = parseKey(storedKey) ?: return Resolution.SystemDefault
        val selectable = availableInputs.filter { isSelectableInputType(it.type) }

        selectable.firstOrNull { it.storageKey == storedKey?.trim() }
            ?.let { return Resolution.Selected(it) }

        if (stored.address.isNotEmpty()) {
            selectable.firstOrNull {
                it.type == stored.type && it.address.equals(stored.address, ignoreCase = true)
            }?.let { return Resolution.Selected(it) }
        }

        if (stored.productName.isNotEmpty()) {
            selectable.firstOrNull {
                it.type == stored.type && it.productName.equals(stored.productName, ignoreCase = true)
            }?.let { return Resolution.Selected(it) }
        }

        if (stored.type == TYPE_BUILTIN_MIC) {
            selectable.firstOrNull { it.type == TYPE_BUILTIN_MIC }
                ?.let { return Resolution.Selected(it) }
        }

        return Resolution.FallbackToDefault(stored)
    }

    /**
     * Finds the matching communication sink device (from `AudioManager.availableCommunicationDevices`)
     * for a Bluetooth SCO / BLE input device on API 31+.
     */
    fun findCommunicationSink(selectedInput: Device, availableCommDevices: List<Device>): Device? {
        if (!needsBluetoothRouting(selectedInput.type)) return null
        val candidates = availableCommDevices.filter { needsBluetoothRouting(it.type) }
        if (candidates.isEmpty()) return null

        if (selectedInput.address.isNotEmpty()) {
            candidates.firstOrNull {
                it.type == selectedInput.type && it.address.equals(selectedInput.address, ignoreCase = true)
            }?.let { return it }
            candidates.firstOrNull {
                it.address.equals(selectedInput.address, ignoreCase = true)
            }?.let { return it }
        }

        if (selectedInput.productName.isNotEmpty()) {
            candidates.firstOrNull {
                it.type == selectedInput.type && it.productName.equals(selectedInput.productName, ignoreCase = true)
            }?.let { return it }
            candidates.firstOrNull {
                it.productName.equals(selectedInput.productName, ignoreCase = true)
            }?.let { return it }
        }

        return candidates.firstOrNull { it.type == selectedInput.type } ?: candidates.first()
    }

    /**
     * Which connected headset gets the voice link: [preferred] by address, else by name, else the
     * first. [connected] holds address to name pairs. Null when none is connected.
     */
    fun pickHeadset(preferred: Device?, connected: List<Pair<String, String>>): Int? {
        if (connected.isEmpty()) return null
        fun find(wanted: String?, value: (Pair<String, String>) -> String): Int? =
            if (wanted.isNullOrEmpty()) null
            else connected.indexOfFirst { value(it).equals(wanted, ignoreCase = true) }.takeIf { it >= 0 }
        return find(preferred?.address) { it.first } ?: find(preferred?.productName) { it.second } ?: 0
    }

    /**
     * Row of the source list for a stored value. The voice link and call link entries follow the
     * [baseCount] translated ones; where they are not offered, their values show as the SCO row.
     */
    fun sourceListIndex(stored: Int, baseCount: Int, appendedOffered: Boolean): Int {
        val appended = when (stored) {
            MicRecorder.SOURCE_BLUETOOTH_VOICE -> baseCount
            MicRecorder.SOURCE_BLUETOOTH_CALL -> baseCount + 1
            else -> return stored
        }
        return if (appendedOffered) appended else baseCount - 1
    }

    /** Stored value for a picked row: the row itself, except the two appended entries. */
    fun sourceListValue(index: Int, baseCount: Int): Int = when (index) {
        baseCount -> MicRecorder.SOURCE_BLUETOOTH_VOICE
        baseCount + 1 -> MicRecorder.SOURCE_BLUETOOTH_CALL
        else -> index
    }

    /** Deduplicates and sorts selectable input devices cleanly for the settings picker. */
    fun pickerDevices(availableInputs: List<Device>): List<Device> =
        availableInputs
            .filter { isSelectableInputType(it.type) }
            .distinctBy { it.storageKey }
            .sortedWith(
                compareBy<Device>(
                    { sortBucket(it.type) },
                    { it.productName.lowercase() },
                    { it.address.lowercase() },
                )
            )

    private fun sortBucket(type: Int): Int = when (type) {
        TYPE_BLUETOOTH_SCO, TYPE_BLE_HEADSET -> 0
        TYPE_USB_HEADSET, TYPE_USB_DEVICE, TYPE_USB_ACCESSORY -> 1
        TYPE_WIRED_HEADSET -> 2
        TYPE_BUILTIN_MIC -> 3
        else -> 4
    }
}
