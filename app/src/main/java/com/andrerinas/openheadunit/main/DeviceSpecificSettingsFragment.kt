package com.andrerinas.openheadunit.main

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.widget.Toast
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.device.ApplyResult
import com.andrerinas.openheadunit.device.DeviceProfiles
import com.andrerinas.openheadunit.device.DeviceSpecificHeadUnitSettings
import com.andrerinas.openheadunit.main.settings.SettingItem
import com.andrerinas.openheadunit.main.settings.SettingsAdapter
import com.andrerinas.openheadunit.utils.ToastUtils
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DeviceSpecificSettingsFragment : Fragment() {
    private lateinit var deviceSettings: DeviceSpecificHeadUnitSettings
    private lateinit var settingsAdapter: SettingsAdapter
    private val availability = mutableMapOf<String, Boolean>()
    private val checking = mutableSetOf<String>()
    private var checkGeneration = 0
    private var refreshOnResume = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_device_specific_settings, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        deviceSettings = DeviceSpecificHeadUnitSettings(requireContext())
        settingsAdapter = SettingsAdapter()
        view.findViewById<RecyclerView>(R.id.recycler_view).apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = settingsAdapter
        }
        view.findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener {
            if (!findNavController().navigateUp()) requireActivity().finish()
        }
        refreshOnResume = false
        updateSettingsList()
        checkAvailability()
    }

    override fun onPause() {
        super.onPause()
        refreshOnResume = true
    }

    /** The owner may have edited the unit's list in Car settings or granted write access. The first show already built the rows. */
    override fun onResume() {
        super.onResume()
        if (refreshOnResume) {
            refreshOnResume = false
            showRealState()
        }
    }

    private fun updateSettingsList() {
        if (!::settingsAdapter.isInitialized || !::deviceSettings.isInitialized) return
        val items = mutableListOf<SettingItem>()

        val profiles = DeviceProfiles.all
        val currentProfile = DeviceProfiles.selected(deviceSettings)
        items.add(SettingItem.SettingEntry(
            stableId = "deviceSpecificHeadUnitModel",
            nameResId = R.string.device_specific_head_unit_model,
            helpResId = R.string.device_specific_head_unit_model_help,
            value = getString(currentProfile.titleResId),
            isEnabled = true,
            onClick = {
                val labels = profiles.map { getString(it.titleResId) }.toTypedArray()
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.device_specific_head_unit_model)
                    .setSingleChoiceItems(labels, profiles.indexOf(currentProfile)) { dialog, which ->
                        deviceSettings.modelKey = profiles[which].id
                        checkGeneration++
                        availability.clear()
                        checking.clear()
                        dialog.dismiss()
                        updateSettingsList()
                        checkAvailability()
                    }
                    .show()
            }
        ))

        currentProfile.hacks.forEach { hack ->
            items.add(SettingItem.ToggleSettingEntry(
                stableId = hack.id,
                nameResId = hack.titleResId,
                descriptionResId = hack.descriptionResId,
                helpResId = hack.helpResId,
                isChecked = hack.isOn(requireContext(), deviceSettings),
                // A switch that is already on stays usable, so it can be turned off where unavailable.
                isEnabled = availability[hack.id] == true || hack.isOn(requireContext(), deviceSettings),
                descriptionOverride = if (hack.id in checking) {
                    getString(hack.checkingResId)
                } else {
                    null
                },
                onCheckedChanged = { enabled ->
                    when (val result = hack.change(requireContext(), deviceSettings, enabled)) {
                        ApplyResult.Done -> Unit
                        ApplyResult.NeedsGrant -> {
                            showWriteSettingsDialog()
                            view?.post { showRealState() }
                        }
                        is ApplyResult.Failed -> {
                            ToastUtils.showToast(requireContext(), result.messageResId, Toast.LENGTH_LONG, force = true)
                            view?.post { showRealState() }
                        }
                    }
                }
            ))
            if (availability[hack.id] == false) {
                items.add(SettingItem.InfoBanner(
                    stableId = "${hack.id}.unavailable",
                    textResId = hack.unavailableResId
                ))
            }
        }
        settingsAdapter.submitList(items)
    }

    /** The list adapter sees an equal row and keeps the switch as tapped, so the list is cleared first. */
    private fun showRealState() {
        settingsAdapter.submitList(null)
        updateSettingsList()
    }

    /** Below API 23 the grant comes with the install, and its settings screen does not exist. */
    private fun showWriteSettingsDialog() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.hotspot_permission_title)
            .setMessage(R.string.nwd_write_settings_message)
            .setPositiveButton(R.string.open_settings) { dialog, _ ->
                val packageUri = Uri.parse("package:${requireContext().packageName}")
                try {
                    startActivity(Intent(SystemSettings.ACTION_MANAGE_WRITE_SETTINGS).setData(packageUri))
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(SystemSettings.ACTION_MANAGE_WRITE_SETTINGS))
                    } catch (e2: Exception) {
                        try {
                            startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(packageUri))
                        } catch (_: Exception) {}
                    }
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun checkAvailability() {
        val profile = DeviceProfiles.selected(deviceSettings)
        val generation = checkGeneration
        profile.hacks.forEach { hack ->
            if (hack.id in availability || !checking.add(hack.id)) return@forEach
            viewLifecycleOwner.lifecycleScope.launch {
                val appContext = requireContext().applicationContext
                val available = withContext(Dispatchers.IO) { hack.isAvailable(appContext) }
                if (generation != checkGeneration ||
                    DeviceProfiles.selected(deviceSettings).id != profile.id
                ) return@launch
                checking.remove(hack.id)
                availability[hack.id] = available
                updateSettingsList()
            }
        }
        updateSettingsList()
    }

    override fun onDestroyView() {
        checkGeneration++
        checking.clear()
        super.onDestroyView()
    }
}
