package com.andrerinas.openheadunit.main

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.VehicleTypePolicy
import com.andrerinas.openheadunit.main.settings.SettingItem
import com.andrerinas.openheadunit.main.settings.SettingsAdapter
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.CarLink
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.ToastUtils
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class VehicleInfoFragment : Fragment() {
    private lateinit var settings: Settings
    private lateinit var recyclerView: RecyclerView
    private lateinit var settingsAdapter: SettingsAdapter
    private lateinit var toolbar: MaterialToolbar
    private var saveButton: MaterialButton? = null

    private var pendingVehicleDisplayName: String? = null
    private var pendingVehicleMake: String? = null
    private var pendingVehicleModel: String? = null
    private var pendingVehicleYear: String? = null
    private var pendingVehicleId: String? = null
    private var pendingVehicleType: Int? = null
    private var pendingRightHandDrive: Boolean? = null
    private var pendingHeadUnitMake: String? = null
    private var pendingHeadUnitModel: String? = null
    private val pendingCarBtMacs = mutableSetOf<String>()

    private var hasChanges = false
    private val SAVE_ITEM_ID = 1001

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_vehicle_info, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        settings = App.provide(requireContext()).settings

        pendingVehicleDisplayName = settings.vehicleDisplayName
        pendingVehicleMake = settings.vehicleMake
        pendingVehicleModel = settings.vehicleModel
        pendingVehicleYear = settings.vehicleYear
        pendingVehicleId = settings.vehicleId
        pendingVehicleType = settings.vehicleType
        pendingCarBtMacs.clear()
        pendingCarBtMacs.addAll(settings.carBluetoothDeviceMacs)
        pendingRightHandDrive = settings.rightHandDrive
        pendingHeadUnitMake = settings.headUnitMake
        pendingHeadUnitModel = settings.headUnitModel

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackPress()
            }
        })

        toolbar = view.findViewById(R.id.toolbar)
        settingsAdapter = SettingsAdapter()
        recyclerView = view.findViewById(R.id.recycler_view)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = settingsAdapter

        updateSettingsList()
        setupToolbar()
    }

    private fun setupToolbar() {
        toolbar.setNavigationOnClickListener {
            handleBackPress()
        }

        val saveItem = toolbar.menu.add(0, SAVE_ITEM_ID, 0, getString(R.string.save))
        saveItem.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        saveItem.setActionView(R.layout.layout_save_button)

        saveButton = saveItem.actionView?.findViewById(R.id.save_button_widget)
        saveButton?.setOnClickListener {
            saveSettings()
        }

        updateSaveButtonState()
    }

    private fun handleBackPress() {
        if (hasChanges) {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.unsaved_changes)
                .setMessage(R.string.unsaved_changes_message)
                .setPositiveButton(R.string.discard) { _, _ ->
                    navigateBack()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            navigateBack()
        }
    }

    private fun navigateBack() {
        try {
            val navController = findNavController()
            if (!navController.navigateUp()) {
                requireActivity().finish()
            }
        } catch (e: Exception) {
            requireActivity().finish()
        }
    }

    private fun updateSaveButtonState() {
        saveButton?.isEnabled = hasChanges
        saveButton?.text = getString(R.string.save)
    }

    private fun saveSettings() {
        pendingVehicleDisplayName?.let { if (it != settings.vehicleDisplayName) settings.vehicleDisplayName = it }
        pendingVehicleMake?.let { if (it != settings.vehicleMake) settings.vehicleMake = it }
        pendingVehicleModel?.let { if (it != settings.vehicleModel) settings.vehicleModel = it }
        pendingVehicleYear?.let { if (it != settings.vehicleYear) settings.vehicleYear = it }
        pendingVehicleId?.let { if (it != settings.vehicleId) settings.vehicleId = it }
        pendingVehicleType?.let { if (it != settings.vehicleType) settings.vehicleType = it }
        if (pendingCarBtMacs != settings.carBluetoothDeviceMacs) settings.carBluetoothDeviceMacs = pendingCarBtMacs.toSet()
        pendingRightHandDrive?.let { if (it != settings.rightHandDrive) settings.rightHandDrive = it }
        pendingHeadUnitMake?.let { if (it != settings.headUnitMake) settings.headUnitMake = it }
        pendingHeadUnitModel?.let { if (it != settings.headUnitModel) settings.headUnitModel = it }

        // The phone reads the vehicle type once per session, so one that is up starts again to learn it.
        val app = App.provide(requireContext())
        if (app.commManager.isConnected && CarLink.sessionNeedsRestart(requireContext(), settings)) {
            AppLog.i("VehicleInfoFragment: the vehicle type changed during a session; starting it again")
            app.commManager.restartForVehicleType()
        }

        hasChanges = false
        updateSaveButtonState()

        ToastUtils.showToast(context, getString(R.string.settings_saved), Toast.LENGTH_SHORT, force = true)
    }

    /** The paired devices, without the phone that starts the session: that one is always there. */
    private fun showCarBluetoothPicker() {
        val context = requireContext()
        val allowed = android.os.Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val phones = settings.autoStartBluetoothDeviceMacs
        val shown = allowed && BluetoothDevicePicker.show(
            context, R.string.vehicle_car_bt_pick, pendingCarBtMacs, { it.address !in phones }
        ) { chosen ->
            pendingCarBtMacs.clear()
            pendingCarBtMacs.addAll(chosen)
            checkChanges()
            updateSettingsList()
        }
        if (!shown) {
            ToastUtils.showToast(context, getString(R.string.vehicle_car_bt_unavailable), Toast.LENGTH_LONG, force = true)
        }
    }

    private fun checkChanges() {
        hasChanges = pendingVehicleDisplayName != settings.vehicleDisplayName ||
                pendingVehicleMake != settings.vehicleMake ||
                pendingVehicleModel != settings.vehicleModel ||
                pendingVehicleYear != settings.vehicleYear ||
                pendingVehicleId != settings.vehicleId ||
                pendingVehicleType != settings.vehicleType ||
                pendingCarBtMacs != settings.carBluetoothDeviceMacs ||
                pendingRightHandDrive != settings.rightHandDrive ||
                pendingHeadUnitMake != settings.headUnitMake ||
                pendingHeadUnitModel != settings.headUnitModel

        updateSaveButtonState()
    }

    private fun updateSettingsList() {
        val scrollState = recyclerView.layoutManager?.onSaveInstanceState()
        val items = mutableListOf<SettingItem>()

        items.add(SettingItem.InfoBanner(
            stableId = "vehicleInfoRestartNote",
            textResId = R.string.vehicle_info_restart_note
        ))

        items.add(SettingItem.CategoryHeader("vehicle", R.string.category_vehicle))

        items.add(SettingItem.SettingEntry(
            stableId = "vehicleDisplayName",
            nameResId = R.string.vehicle_display_name_label,
            helpResId = R.string.vehicle_display_name_help,
            value = pendingVehicleDisplayName ?: "",
            onClick = {
                showTextInputDialog(R.string.vehicle_display_name_label, pendingVehicleDisplayName ?: "") { value ->
                    pendingVehicleDisplayName = value
                    checkChanges()
                    updateSettingsList()
                }
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "vehicleMake",
            nameResId = R.string.vehicle_make_label,
            helpResId = R.string.vehicle_make_help,
            value = pendingVehicleMake ?: "",
            onClick = {
                showTextInputDialogWithMessage(
                    R.string.vehicle_make_label,
                    R.string.vehicle_make_hint,
                    pendingVehicleMake ?: ""
                ) { value ->
                    pendingVehicleMake = value
                    checkChanges()
                    updateSettingsList()
                }
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "vehicleModel",
            nameResId = R.string.vehicle_model_label,
            helpResId = R.string.vehicle_model_help,
            value = pendingVehicleModel ?: "",
            onClick = {
                showTextInputDialog(R.string.vehicle_model_label, pendingVehicleModel ?: "") { value ->
                    pendingVehicleModel = value
                    checkChanges()
                    updateSettingsList()
                }
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "vehicleYear",
            nameResId = R.string.vehicle_year_label,
            helpResId = R.string.vehicle_model_help,
            value = pendingVehicleYear ?: "",
            onClick = {
                showYearInputDialog(pendingVehicleYear ?: "") { value ->
                    pendingVehicleYear = value
                    checkChanges()
                    updateSettingsList()
                }
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "vehicleId",
            nameResId = R.string.vehicle_id_label,
            helpResId = R.string.vehicle_id_help,
            value = pendingVehicleId ?: "",
            onClick = {
                showTextInputDialogWithMessage(
                    R.string.vehicle_id_label,
                    R.string.vehicle_id_description,
                    pendingVehicleId ?: ""
                ) { value ->
                    pendingVehicleId = value
                    checkChanges()
                    updateSettingsList()
                }
            }
        ))

        val vehicleTypeOptions = listOf(
            getString(R.string.vehicle_type_car),
            getString(R.string.vehicle_type_truck),
            getString(R.string.vehicle_type_motorcycle)
        )

        items.add(SettingItem.SegmentedButtonSettingEntry(
            stableId = "vehicleType",
            nameResId = R.string.vehicle_type_label,
            helpResId = R.string.vehicle_type_help,
            options = vehicleTypeOptions,
            selectedIndex = VehicleTypePolicy.indexOf(pendingVehicleType ?: VehicleTypePolicy.CAR),
            onOptionSelected = { index ->
                pendingVehicleType = VehicleTypePolicy.atIndex(index)
                checkChanges()
                updateSettingsList()
            }
        ))

        // The microphone setting can override the pick, so say so rather than show a choice that is
        // not what goes on the wire.
        if (VehicleTypePolicy.isOverriddenByMicrophone(
                pendingVehicleType ?: VehicleTypePolicy.CAR, settings.useHeadUnitMicrophone)) {
            items.add(SettingItem.InfoBanner(
                stableId = "vehicleTypeForcedByMicrophone",
                textResId = R.string.vehicle_type_forced_by_microphone
            ))
        }

        // One unit, two vehicles: the car's own Bluetooth overrides the pick above while it is there.
        items.add(SettingItem.SettingEntry(
            stableId = "vehicleCarBluetooth",
            nameResId = R.string.vehicle_car_bt_label,
            value = BluetoothDevicePicker.summaryFor(requireContext(), pendingCarBtMacs)
                ?: getString(R.string.bt_device_not_set),
            onClick = { showCarBluetoothPicker() }
        ))
        items.add(SettingItem.InfoBanner(
            stableId = "vehicleCarBluetoothNote",
            textResId = R.string.vehicle_car_bt_note
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "rightHandDrive",
            nameResId = R.string.right_hand_drive,
            descriptionResId = R.string.right_hand_drive_description,
            helpResId = R.string.right_hand_drive_help,
            isChecked = pendingRightHandDrive!!,
            onCheckedChanged = { isChecked ->
                pendingRightHandDrive = isChecked
                checkChanges()
            }
        ))

        items.add(SettingItem.CategoryHeader("headUnit", R.string.category_head_unit))

        items.add(SettingItem.SettingEntry(
            stableId = "headUnitMake",
            nameResId = R.string.head_unit_make_label,
            helpResId = R.string.head_unit_make_help,
            value = pendingHeadUnitMake ?: "",
            onClick = {
                showTextInputDialogWithMessage(
                    R.string.head_unit_make_label,
                    R.string.head_unit_make_hint,
                    pendingHeadUnitMake ?: ""
                ) { value ->
                    pendingHeadUnitMake = value
                    checkChanges()
                    updateSettingsList()
                }
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "headUnitModel",
            nameResId = R.string.head_unit_model_label,
            helpResId = R.string.head_unit_model_help,
            value = pendingHeadUnitModel ?: "",
            onClick = {
                showTextInputDialog(R.string.head_unit_model_label, pendingHeadUnitModel ?: "") { value ->
                    pendingHeadUnitModel = value
                    checkChanges()
                    updateSettingsList()
                }
            }
        ))

        settingsAdapter.submitList(items) {
            scrollState?.let { recyclerView.layoutManager?.onRestoreInstanceState(it) }
        }
    }

    private fun showTextInputDialog(titleResId: Int, currentValue: String, onResult: (String) -> Unit) {
        showTextInputDialogWithMessage(titleResId, null, currentValue, onResult)
    }

    private fun showTextInputDialogWithMessage(titleResId: Int, messageResId: Int?, currentValue: String, onResult: (String) -> Unit) {
        val container = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
        }

        if (messageResId != null) {
            val messageText = android.widget.TextView(requireContext()).apply {
                setText(messageResId)
                val textColorAttr = android.util.TypedValue()
                context.theme.resolveAttribute(android.R.attr.textColorSecondary, textColorAttr, true)
                // Resources.getColor(int, Theme) is API 23; this app runs down to 16, where the
                // two-argument overload does not exist and the call is a NoSuchMethodError.
                setTextColor(ContextCompat.getColor(context, textColorAttr.resourceId))
                textSize = 13f
                setPadding(0, 0, 0, 24)
            }
            container.addView(messageText)
        }

        val editText = android.widget.EditText(requireContext()).apply {
            setText(currentValue)
            setSelection(text.length)
        }
        container.addView(editText)

        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(titleResId)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val value = editText.text.toString().trim()
                if (value.isNotEmpty()) {
                    onResult(value)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.window?.clearFlags(
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        )
        dialog.show()
        editText.requestFocus()
    }

    private fun showYearInputDialog(currentValue: String, onResult: (String) -> Unit) {
        val maxYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 2

        val editText = android.widget.EditText(requireContext()).apply {
            setText(currentValue)
            setSelection(text.length)
            setPadding(48, 32, 48, 16)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(android.text.InputFilter.LengthFilter(4))
        }

        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.vehicle_year_label)
            .setView(editText)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.window?.clearFlags(
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        )
        dialog.show()
        editText.requestFocus()

        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = editText.text.toString().trim()
            val year = text.toIntOrNull()
            when {
                text.isEmpty() || year == null -> {
                    editText.error = getString(R.string.vehicle_year_error_invalid)
                }
                year > maxYear -> {
                    editText.error = getString(R.string.vehicle_year_error_max, maxYear)
                }
                year < 1900 -> {
                    editText.error = getString(R.string.vehicle_year_error_invalid)
                }
                else -> {
                    onResult(text)
                    dialog.dismiss()
                }
            }
        }
    }
}
