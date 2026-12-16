package com.andrerinas.openheadunit.device

import android.content.Context
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.utils.NwdBackgroundWhitelist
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

/** What applying an own-state switch did. */
sealed class ApplyResult {
    object Done : ApplyResult()
    /** The app needs the "Modify system settings" grant first. */
    object NeedsGrant : ApplyResult()
    data class Failed(val messageResId: Int) : ApplyResult()
}

/** A switch whose state is held outside our preferences, and which acts at once. */
class OwnState(
    val read: (Context) -> Boolean,
    val apply: (Context, Boolean) -> ApplyResult
)

internal fun nwdResult(outcome: NwdBackgroundWhitelist.Outcome): ApplyResult = when (outcome) {
    NwdBackgroundWhitelist.Outcome.DONE -> ApplyResult.Done
    NwdBackgroundWhitelist.Outcome.NEEDS_GRANT -> ApplyResult.NeedsGrant
    NwdBackgroundWhitelist.Outcome.FULL -> ApplyResult.Failed(R.string.nwd_whitelist_full)
    NwdBackgroundWhitelist.Outcome.UNREADABLE -> ApplyResult.Failed(R.string.nwd_whitelist_unreadable)
    NwdBackgroundWhitelist.Outcome.FAILED -> ApplyResult.Failed(R.string.nwd_whitelist_failed)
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
    /** Null for an [ownState] switch: it runs nothing during a session. */
    val create: ((Context, ProjectionVideoControl) -> DeviceHack)?,
    val ownState: OwnState? = null
) {
    /** The switch as it stands: the own state when there is one, else our preference. */
    fun isOn(context: Context, settings: DeviceSpecificHeadUnitSettings): Boolean =
        ownState?.read?.invoke(context) ?: settings.isEnabled(this)

    fun change(context: Context, settings: DeviceSpecificHeadUnitSettings, enabled: Boolean): ApplyResult {
        ownState?.let { return it.apply(context, enabled) }
        settings.setEnabled(this, enabled)
        return ApplyResult.Done
    }
}

data class DeviceProfile(
    val id: String,
    val titleResId: Int,
    val hacks: List<DeviceHackDefinition>
)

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
            "nwd",
            R.string.device_specific_model_nwd,
            listOf(DeviceHackDefinition(
                id = "nwd.keep_running",
                titleResId = R.string.nwd_keep_running,
                descriptionResId = R.string.nwd_keep_running_summary,
                // Never read or written: the unit's own whitelist is the state.
                preferenceKey = "device-specific-nwd-keep-running",
                checkingResId = R.string.device_specific_nwd_checking,
                unavailableResId = R.string.device_specific_nwd_unavailable,
                isAvailable = { NwdBackgroundWhitelist.isAvailable() },
                scope = DeviceHackScope.SERVICE,
                create = null,
                ownState = OwnState(
                    read = { NwdBackgroundWhitelist.isListed(it) },
                    apply = { context, on -> nwdResult(NwdBackgroundWhitelist.set(context, on)) }
                )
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
    )

    /** Whether [id] is on for the selected model. A key left on under another model reads false. */
    fun isHackOn(settings: DeviceSpecificHeadUnitSettings, id: String): Boolean =
        selected(settings).hacks.any { it.id == id && settings.isEnabled(it) }

    fun selected(settings: DeviceSpecificHeadUnitSettings): DeviceProfile =
        all.firstOrNull { it.id == settings.modelKey } ?: all.first()

    fun enabledHacks(context: Context, settings: DeviceSpecificHeadUnitSettings): List<DeviceHackSpec> =
        selected(settings).hacks.filter { settings.isEnabled(it) }.mapNotNull { hack ->
            hack.create?.let { create ->
                DeviceHackSpec(hack.id, scope = hack.scope, create = { video -> create(context, video) })
            }
        }
}
