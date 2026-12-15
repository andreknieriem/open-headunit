package com.andrerinas.openheadunit.main

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.main.settings.OverlayLine
import com.andrerinas.openheadunit.main.settings.OverlayLineAdapter
import com.andrerinas.openheadunit.main.settings.OverlayLineTouchCallback
import com.andrerinas.openheadunit.main.settings.SettingItem
import com.andrerinas.openheadunit.main.settings.SettingsAdapter
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.view.PerformanceOverlayField
import com.andrerinas.openheadunit.view.PerformanceOverlayPolicy
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class PerformanceOverlaySettingsFragment : Fragment() {
    private lateinit var settings: Settings
    private lateinit var recyclerView: RecyclerView
    private lateinit var settingsAdapter: SettingsAdapter
    private lateinit var lineAdapter: OverlayLineAdapter
    private lateinit var toolbar: MaterialToolbar
    private var saveButton: MaterialButton? = null

    private var pendingShow = false
    private var pendingFields = emptySet<PerformanceOverlayField>()
    private var pendingPosition = Settings.OverlayPosition.LEFT
    private var pendingOrder = PerformanceOverlayPolicy.DEFAULT_ORDER

    private val hasChanges: Boolean
        get() = pendingShow != settings.showPerformanceOverlay ||
            pendingFields != settings.overlayFields ||
            pendingPosition != settings.overlayPosition ||
            pendingOrder != settings.overlayOrder

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_performance_overlay_settings, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        settings = App.provide(requireContext()).settings
        pendingShow = settings.showPerformanceOverlay
        pendingFields = settings.overlayFields
        pendingPosition = settings.overlayPosition
        pendingOrder = settings.overlayOrder

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackPress()
            }
        })

        toolbar = view.findViewById(R.id.toolbar)
        settingsAdapter = SettingsAdapter()
        recyclerView = view.findViewById(R.id.recycler_view)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        lineAdapter = OverlayLineAdapter(
            pendingOrder, overlayLines(), { it in pendingFields },
            { field, isChecked ->
                pendingFields = if (isChecked) pendingFields + field else pendingFields - field
                updateSaveButtonState()
            },
            { order ->
                pendingOrder = order
                updateSaveButtonState()
            }
        )
        lineAdapter.rowsEnabled = pendingShow
        val touchHelper = ItemTouchHelper(OverlayLineTouchCallback(lineAdapter))
        lineAdapter.itemTouchHelper = touchHelper
        recyclerView.adapter = ConcatAdapter(settingsAdapter, lineAdapter)
        touchHelper.attachToRecyclerView(recyclerView)

        updateSettingsList()
        setupToolbar()
    }

    private fun setupToolbar() {
        toolbar.setNavigationOnClickListener { handleBackPress() }

        val saveItem = toolbar.menu.add(0, SAVE_ITEM_ID, 0, getString(R.string.save))
        saveItem.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        saveItem.setActionView(R.layout.layout_save_button)
        saveButton = saveItem.actionView?.findViewById(R.id.save_button_widget)
        saveButton?.setOnClickListener { saveSettings() }
        updateSaveButtonState()
    }

    private fun handleBackPress() {
        if (hasChanges) {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.unsaved_changes)
                .setMessage(R.string.unsaved_changes_message)
                .setPositiveButton(R.string.discard) { _, _ -> navigateBack() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            navigateBack()
        }
    }

    private fun navigateBack() {
        try {
            if (!findNavController().navigateUp()) requireActivity().finish()
        } catch (e: Exception) {
            requireActivity().finish()
        }
    }

    private fun updateSaveButtonState() {
        saveButton?.isEnabled = hasChanges
    }

    private fun saveSettings() {
        if (pendingShow != settings.showPerformanceOverlay) settings.showPerformanceOverlay = pendingShow
        if (pendingFields != settings.overlayFields) settings.overlayFields = pendingFields
        if (pendingPosition != settings.overlayPosition) settings.overlayPosition = pendingPosition
        PerformanceOverlayPolicy.orderToSave(pendingOrder, settings.overlayOrder)?.let { settings.overlayOrder = it }
        navigateBack()
    }

    private fun overlayLines(): Map<PerformanceOverlayField, OverlayLine> = listOf(
        OverlayLine(PerformanceOverlayField.FPS, R.string.overlay_field_fps, null),
        OverlayLine(PerformanceOverlayField.CPU, R.string.overlay_field_cpu, R.string.overlay_field_cpu_summary),
        OverlayLine(PerformanceOverlayField.TEMP, R.string.overlay_field_temperature, R.string.overlay_field_temperature_summary),
        OverlayLine(PerformanceOverlayField.FRAME, R.string.overlay_field_frame_age, R.string.overlay_field_frame_age_summary),
        OverlayLine(PerformanceOverlayField.BATTERY, R.string.overlay_field_battery, R.string.overlay_field_battery_summary),
        OverlayLine(PerformanceOverlayField.MEMORY, R.string.overlay_field_memory, null),
        OverlayLine(PerformanceOverlayField.WIFI, R.string.overlay_field_wifi_signal, R.string.overlay_field_wifi_signal_summary),
        OverlayLine(PerformanceOverlayField.BITRATE, R.string.overlay_field_bitrate, R.string.overlay_field_bitrate_summary)
    ).associateBy { it.field }

    private fun updateSettingsList() {
        val items = mutableListOf<SettingItem>()

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "showPerformanceOverlay",
            nameResId = R.string.show_performance_overlay,
            descriptionResId = R.string.show_performance_overlay_description,
            helpResId = R.string.show_performance_overlay_help,
            isChecked = pendingShow,
            onCheckedChanged = { isChecked ->
                pendingShow = isChecked
                lineAdapter.rowsEnabled = isChecked
                updateSaveButtonState()
                updateSettingsList()
            }
        ))

        // The overlay sits in a top corner, and on a panel with an OEM bar that corner is covered.
        val overlayPositions = arrayOf(getString(R.string.margin_left), getString(R.string.margin_right))
        items.add(SettingItem.SettingEntry(
            stableId = "overlayPosition",
            nameResId = R.string.overlay_position,
            helpResId = R.string.overlay_position_help,
            value = overlayPositions.getOrElse(pendingPosition.value) { "" },
            isEnabled = pendingShow,
            onClick = { _ ->
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.overlay_position)
                    .setSingleChoiceItems(overlayPositions, pendingPosition.value) { dialog, which ->
                        Settings.OverlayPosition.fromInt(which)?.let { pendingPosition = it }
                        updateSaveButtonState()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        settingsAdapter.submitList(items)
    }

    private companion object {
        const val SAVE_ITEM_ID = 1001
    }
}
