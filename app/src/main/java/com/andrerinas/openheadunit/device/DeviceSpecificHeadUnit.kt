package com.andrerinas.openheadunit.device

import android.content.Context
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.utils.Settings

class DeviceSpecificHeadUnitSettings(context: Context) {
    private val preferences = context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE)

    var modelKey: String
        get() = preferences.getString(KEY_MODEL, null) ?: "none"
        set(value) {
            preferences.edit().putString(KEY_MODEL, value).apply()
        }

    fun isEnabled(hack: DeviceHackDefinition): Boolean =
        preferences.getBoolean(hack.preferenceKey, false)

    fun setEnabled(hack: DeviceHackDefinition, enabled: Boolean) {
        preferences.edit().putBoolean(hack.preferenceKey, enabled).apply()
    }

    companion object {
        private const val KEY_MODEL = "device-specific-head-unit-model"
    }
}

data class DeviceHackDefinition(
    val id: String,
    val titleResId: Int,
    val descriptionResId: Int,
    val helpResId: Int? = null,
    val preferenceKey: String,
    val checkingResId: Int,
    val unavailableResId: Int,
    val isAvailable: (Context) -> Boolean,
    val scope: DeviceHackScope,
    /** When set, the switch shows this state and not a preference. */
    val externalState: ((Context) -> Boolean)? = null,
    /** With [externalState]: the user asked to change it. The callback takes an error string, or 0. */
    val onExternalToggle: ((Context, Boolean, (Int) -> Unit) -> Unit)? = null,
    /** Runs after the user changes this switch, or picks a model with or without it. */
    val onChanged: (Context) -> Unit = {},
    val create: (Context, ProjectionVideoControl) -> DeviceHack
)

data class DeviceProfile(
    val id: String,
    val titleResId: Int,
    val hacks: List<DeviceHackDefinition>,
    /** Whether the model list shows this profile on this unit. */
    val isOffered: (Context) -> Boolean = { true }
)

/** True once per change of an external switch. The first look and a plain resume are no change. */
class ExternalSwitchWatch {
    private val seen = mutableMapOf<String, Boolean>()

    fun changed(id: String, on: Boolean): Boolean = seen.put(id, on).let { it != null && it != on }
}

object DeviceProfiles {
    val all = listOf(
        DeviceProfile("none", R.string.device_specific_model_none, emptyList()),
        DeviceProfile(
            "adayo_haval",
            R.string.device_specific_model_adayo_haval,
            listOf(DeviceHackDefinition(
                id = AdayoReverseCameraHack.ID,
                titleResId = R.string.device_specific_pause_projection_reverse,
                descriptionResId = R.string.device_specific_pause_projection_reverse_summary,
                helpResId = R.string.device_specific_pause_projection_reverse_help,
                // Keep the original preference key so existing installations retain their choice.
                preferenceKey = "device-specific-pause-projection-on-reverse",
                checkingResId = R.string.device_specific_mcu_checking,
                unavailableResId = R.string.device_specific_mcu_unavailable,
                isAvailable = { AdayoMcuGearSource.canAccessMcu() },
                scope = DeviceHackScope.PROJECTION_SESSION,
                create = { _, video -> AdayoReverseCameraHack(video) }
            ))
        ),
        DeviceProfile(
            "lynk_co",
            R.string.device_specific_model_lynk_co,
            listOf(DeviceHackDefinition(
                id = LynkCoWifiHack.ID,
                titleResId = R.string.device_specific_lynk_co_wifi,
                descriptionResId = R.string.device_specific_lynk_co_wifi_summary,
                helpResId = R.string.device_specific_lynk_co_wifi_help,
                preferenceKey = "device-specific-lynk-co-wifi-ipcp",
                checkingResId = R.string.device_specific_mcu_checking,
                unavailableResId = R.string.device_specific_mcu_unavailable,
                // Nothing to probe: the flag is either in this ROM's WifiManager or it is not,
                // and in the latter case the hack simply does nothing.
                isAvailable = { true },
                scope = DeviceHackScope.SERVICE,
                create = { context, _ -> LynkCoWifiHack(context) }
            ))
        ),
        DeviceProfile(
            "tengshi_mainui",
            R.string.device_specific_model_tengshi,
            listOf(DeviceHackDefinition(
                id = TengshiAudioHandbackHack.ID,
                titleResId = R.string.device_specific_tengshi_sound,
                descriptionResId = R.string.device_specific_tengshi_sound_summary,
                helpResId = R.string.device_specific_tengshi_sound_help,
                preferenceKey = "device-specific-tengshi-audio-handback",
                checkingResId = R.string.device_specific_mcu_checking,
                unavailableResId = R.string.device_specific_mcu_unavailable,
                // Nothing to probe: without MainUI the request is never sent.
                isAvailable = { true },
                // The projection screen can resume before the session starts, so not PROJECTION_SESSION.
                scope = DeviceHackScope.SERVICE,
                create = { _, _ -> TengshiAudioHandbackHack() }
            ), DeviceHackDefinition(
                id = TengshiReverseCameraHack.ID,
                titleResId = R.string.device_specific_pause_projection_reverse,
                descriptionResId = R.string.device_specific_pause_projection_reverse_summary,
                helpResId = R.string.device_specific_pause_projection_reverse_tengshi_help,
                preferenceKey = "device-specific-tengshi-pause-projection-on-reverse",
                checkingResId = R.string.device_specific_mainui_checking,
                unavailableResId = R.string.device_specific_mainui_unavailable,
                isAvailable = { TengshiMainUiReverseSource.canReach(it) },
                scope = DeviceHackScope.SERVICE,
                create = { context, video -> TengshiReverseCameraHack(video, TengshiMainUiReverseSource(context)) }
            ))
        )
    ) + HcnKeepAlive.profiles

    /** A profile already selected stays listed, so the user can leave it. */
    fun offered(context: Context, settings: DeviceSpecificHeadUnitSettings): List<DeviceProfile> =
        all.filter { it.id == settings.modelKey || it.isOffered(context) }

    /** Whether [id] is on for the selected model. A key left on under another model reads false. */
    fun isHackOn(settings: DeviceSpecificHeadUnitSettings, id: String): Boolean =
        selected(settings).hacks.any { it.id == id && settings.isEnabled(it) }

    fun selected(settings: DeviceSpecificHeadUnitSettings): DeviceProfile =
        all.firstOrNull { it.id == settings.modelKey } ?: all.first()

    fun enabledHacks(context: Context, settings: DeviceSpecificHeadUnitSettings): List<DeviceHackSpec> =
        selected(settings).hacks.filter { isEnabled(context, settings, it) }.map { hack ->
            DeviceHackSpec(hack.id, scope = hack.scope, create = { video -> hack.create(context, video) })
        }

    fun isEnabled(context: Context, settings: DeviceSpecificHeadUnitSettings, hack: DeviceHackDefinition): Boolean =
        hack.externalState?.invoke(context) ?: settings.isEnabled(hack)
}
