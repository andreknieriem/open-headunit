package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxMessages
import com.andrerinas.openheadunit.connection.carplaynative.airplay.InfoPlist
import com.andrerinas.openheadunit.utils.CarPlayDpiPolicy
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.SystemOptimizer

/** What this unit tells the phone about itself. */
class CarPlayNativeProduct(
    val name: String,
    val modelIdentifier: String,
    val manufacturer: String,
    val firmwareVersion: String,
    val hardwareVersion: String,
)

/**
 * User-configurable session options forwarded into the CarPlay `/info` plist.
 * Pure data class so unit tests can verify every setting without an Android Context.
 */
data class CarPlayNativeOptions(
    val rightHandDrive: Boolean = false,
    val nightMode: Boolean = false,
    val disableAudioOutput: Boolean = false,
    val fps: Int = DEFAULT_FPS,
    val overrideDpi: Int = 0,
    val displaySizePreset: SystemOptimizer.DisplaySizePreset? = null,
    val showOemIcon: Boolean = true,
    val oemIcons: List<InfoPlist.Icon> = emptyList(),
) {
    companion object {
        const val DEFAULT_FPS = 60
        const val MIN_FPS = 15
        const val MAX_FPS = 60

        fun fromSettings(
            settings: Settings,
            systemNightNow: Boolean,
            oemIcons: List<InfoPlist.Icon> = emptyList(),
        ): CarPlayNativeOptions {
            val night = when (settings.nightMode) {
                Settings.NightMode.NIGHT -> true
                Settings.NightMode.DAY -> false
                else -> systemNightNow
            }
            val showOem = !settings.hideExitButton
            val preset = SystemOptimizer.DisplaySizePreset.values()
                .firstOrNull { it.name == settings.displaySizePreset }
            return CarPlayNativeOptions(
                rightHandDrive = settings.rightHandDrive,
                nightMode = night,
                disableAudioOutput = !settings.enableAudioSink,
                fps = settings.fpsLimit,
                overrideDpi = settings.carPlayDpi,
                displaySizePreset = preset,
                showOemIcon = showOem,
                oemIcons = if (showOem) oemIcons else emptyList(),
            )
        }
    }
}

/** The /info input of a session. Stage 2 plays media in LPCM only, so it offers no HEVC, no cluster, no AAC on 102 and no Opus. */
object CarPlayNativeInfo {
    const val SOURCE_VERSION = "950.7.1"
    const val WIRELESS_SOURCE_VERSION = "320.17"
    private const val ENTERTAINMENT_SAMPLE_RATE = 48_000

    fun config(
        product: CarPlayNativeProduct,
        deviceId: String,
        displayWidth: Int,
        displayHeight: Int,
        densityDpi: Int,
        options: CarPlayNativeOptions = CarPlayNativeOptions(),
        wireless: Boolean = false,
    ): InfoPlist.Config {
        val (width, height) = CarPlayBoxMessages.openSize(displayWidth, displayHeight)
        val effectiveDpi = CarPlayDpiPolicy.effectiveDpi(
            storedCarPlayDpi = options.overrideDpi,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            systemDensityDpi = densityDpi,
            preset = options.displaySizePreset,
        )
        val effectiveFps = options.fps.coerceIn(CarPlayNativeOptions.MIN_FPS, CarPlayNativeOptions.MAX_FPS).toLong()
        return InfoPlist.Config(
            deviceName = product.name,
            deviceId = deviceId,
            btMac = deviceId,
            sourceVersion = if (wireless) WIRELESS_SOURCE_VERSION else SOURCE_VERSION,
            model = product.modelIdentifier,
            manufacturer = product.manufacturer,
            hevc = false,
            main = InfoPlist.Display(
                widthPixels = width.toLong(),
                heightPixels = height.toLong(),
                widthPhysicalMm = InfoPlist.mmAtDpi(width.toLong(), effectiveDpi.toDouble()),
                fps = effectiveFps,
                viewArea = InfoPlist.Insets(),
                uiNight = options.nightMode,
                mapNight = options.nightMode,
            ),
            cluster = null,
            entertainmentSampleRate = ENTERTAINMENT_SAMPLE_RATE,
            disableAudioOutput = options.disableAudioOutput,
            oemLabel = product.name,
            icons = if (options.showOemIcon) options.oemIcons else emptyList(),
            rightHandDrive = options.rightHandDrive,
            appearanceSetting = 1,
            offerMainHighMedia = wireless,
            offerOpus = false,
            wirelessMediaAudio = wireless,
        )
    }
}
