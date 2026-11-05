package com.andrerinas.openheadunit.main

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.main.settings.SettingHelpDialog
import com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy
import com.andrerinas.openheadunit.utils.CarPlayScreenSize
import com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.Note
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.DisplayLayoutPolicy
import com.andrerinas.openheadunit.utils.OnboardingDisplayPolicy
import com.andrerinas.openheadunit.utils.PanelDensityPolicy
import com.andrerinas.openheadunit.utils.PanelKeyReader
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.SystemOptimizer
import com.andrerinas.openheadunit.utils.ToastUtils
import com.andrerinas.openheadunit.view.CarPlayDpiPickerView
import com.andrerinas.openheadunit.view.DpiLayoutPickerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Sub-screen to choose the Android Auto layout, then its text size: a size step, a slider or Auto
 * (0 = the top density of the picked layout). It saves on its own Save button.
 * DPI takes effect on the next Android Auto connection.
 */
class DpiSettingsFragment : Fragment() {

    private val settings by lazy { App.provide(requireContext()).settings }
    private lateinit var toolbar: MaterialToolbar
    private lateinit var aaSection: View
    private lateinit var aaHeader: View
    private lateinit var sectionDivider: View
    private lateinit var carPlaySection: View
    private lateinit var carPlayHeader: View
    private lateinit var picker: DpiLayoutPickerView
    private lateinit var carPlayPicker: CarPlayDpiPickerView
    private lateinit var overPanelWarning: TextView
    private lateinit var clampedNote: TextView
    private lateinit var overrideButton: MaterialButton
    private var saveButton: MaterialButton? = null

    private var initialValue = 0
    private var initialLayout = ""
    private var initialOverride = false
    private var pendingOverride = false
    private var initialCarPlayDpi = 0
    private var portrait = false
    private var panelKey: String? = null
    private var panelMap: Map<String, PanelDensityPolicy.Entry> = emptyMap()
    private var panelActive = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_dpi_settings, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        toolbar = view.findViewById(R.id.toolbar)
        aaSection = view.findViewById(R.id.dpi_aa_section)
        aaHeader = view.findViewById(R.id.dpi_aa_header)
        sectionDivider = view.findViewById(R.id.dpi_section_divider)
        carPlaySection = view.findViewById(R.id.dpi_carplay_section)
        carPlayHeader = view.findViewById(R.id.dpi_carplay_header)
        picker = view.findViewById(R.id.dpi_picker)
        carPlayPicker = view.findViewById(R.id.carplay_dpi_picker)
        overPanelWarning = view.findViewById(R.id.dpi_over_panel_warning)
        clampedNote = view.findViewById(R.id.dpi_clamped_note)
        overrideButton = view.findViewById(R.id.dpi_portrait_override_button)
        overrideButton.setOnClickListener {
            pendingOverride = !pendingOverride
            updateSaveButtonState()
            updateClampedNote()
        }

        val showAa = settings.showsAndroidAuto()
        val showCp = settings.showsCarPlay()
        val showBoth = showAa && showCp
        aaSection.visibility = if (showAa) View.VISIBLE else View.GONE
        aaHeader.visibility = if (showBoth) View.VISIBLE else View.GONE
        sectionDivider.visibility = if (showBoth) View.VISIBLE else View.GONE
        carPlaySection.visibility = if (showCp) View.VISIBLE else View.GONE
        carPlayHeader.visibility = if (showBoth) View.VISIBLE else View.GONE
        panelKey = PanelKeyReader.read(requireActivity(), settings)
        panelMap = PanelDensityPolicy.parse(settings.dpiPanelValues)
        panelActive = settings.dpiPanelsActive
        if (panelActive && panelKey != null) toolbar.title = getString(R.string.dpi_for_this_screen, panelKey)

        setupToolbar()

        // If the chosen resolution exceeds the panel, the DPI is computed for the capped resolution
        // the device will actually project, so flag it (issue #767).
        if (showAa) updateOverPanelWarning()

        val entry = PanelDensityPolicy.resolve(panelMap, panelKey, panelActive, globalEntry())
        initialValue = entry.dpi
        initialLayout = entry.layout
        portrait = previewResolution().let { it.h > it.w }
        initialOverride = entry.override(portrait)
        pendingOverride = initialOverride
        initialCarPlayDpi = settings.carPlayDpi
        if (showAa) {
            configurePicker()
            picker.setOnPickChanged { updateSaveButtonState(); updateClampedNote() }
        }
        if (showCp) {
            configureCarPlayPicker()
            carPlayPicker.setOnPickChanged { updateSaveButtonState() }
        }

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBackPress() }
        })

        updateSaveButtonState()
        if (showAa) updateClampedNote()
    }

    private fun setupToolbar() {
        toolbar.setNavigationOnClickListener { handleBackPress() }
        SettingHelpDialog.addToolbarHelp(toolbar, toolbar.title, R.string.dpi_screen_help, "dpi")
        val saveItem = toolbar.menu.add(0, SAVE_ITEM_ID, 1, getString(R.string.save))
        saveItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        saveItem.setActionView(R.layout.layout_save_button)
        saveButton = saveItem.actionView?.findViewById(R.id.save_button_widget)
        saveButton?.setOnClickListener { saveSettings() }
    }

    private fun globalEntry() = PanelDensityPolicy.Entry(
        settings.dpiPixelDensity, settings.dpiFloorOverride, settings.dpiAutoLayout, settings.dpiPortraitOverride
    )

    /** The layout stored for the panel in use. */
    private fun storedPane(): DisplayLayoutPolicy.Pane? = DisplayLayoutPolicy.Pane.fromStored(initialLayout)

    /** Opens on Auto in the stored layout; with no reachable one stored, on what the wire sends today, untouched. */
    private fun configurePicker() {
        val p = previewResolution()
        val (cw, ch) = AnnouncedDensityPolicy.phoneCanvas(p.w, p.h, p.par)
        val clamp = AnnouncedDensityPolicy.clampDpi(p.w, p.h, p.par)
        val choices = DisplayLayoutPolicy.choices(cw, ch, clamp)
        val stored = storedPane()?.takeIf { pane -> choices.any { it.pane == pane } }
        val storedDpi = initialValue
        val openDpi = if (storedDpi == 0 && stored == null) preview(0, false, null).announced else storedDpi
        val limit = if (portrait) AnnouncedDensityPolicy.portraitOverrideLimit(cw, ch) else null
        picker.configure(cw, ch, clamp, portrait, openDpi, stored, fresh = true, overrideLimit = limit)
    }

    private fun configureCarPlayPicker() {
        val m = realMetrics()
        val preset = CarPlayScreenSize.preset(requireContext(), settings)
        carPlayPicker.configure(m.widthPixels, m.heightPixels, preset, settings.carPlayDpi, fresh = true)
    }

    private fun writes(): DisplayLayoutPolicy.Writes =
        DisplayLayoutPolicy.writes(
            picker.pick, picker.hasUserInteracted, false, initialValue, initialLayout, picker.reachablePanes
        )

    private fun hasChanges(): Boolean {
        val aaChanged = settings.showsAndroidAuto() &&
            (writes().let { it.dpi != null || it.layout != null } || pendingOverride != initialOverride)
        val cpChanged = settings.showsCarPlay() && carPlayPicker.selectedDpi != initialCarPlayDpi
        return aaChanged || cpChanged
    }

    private fun updateSaveButtonState() {
        val changed = hasChanges()
        saveButton?.isEnabled = changed
        // DPI only applies on the next connection.
        saveButton?.text = getString(if (changed) R.string.save_and_restart else R.string.save)
    }

    private fun saveSettings() {
        // Save lives in the toolbar and takes no focus, so a value typed into the picker is still
        // sitting in the text field at this point.
        if (settings.showsAndroidAuto()) {
            picker.commitPendingInput()
            val w = writes()
            val current = PanelDensityPolicy.resolve(panelMap, panelKey, panelActive, globalEntry())
            val picked = current.copy(dpi = w.dpi ?: initialValue, layout = w.layout ?: initialLayout)
                .withOverride(portrait, pendingOverride)
            val stored = PanelDensityPolicy.save(panelMap, panelKey, panelActive, picked, globalEntry())
            if (stored == null) {
                w.dpi?.let { settings.dpiPixelDensity = it }
                w.layout?.let { settings.dpiAutoLayout = it }
                if (pendingOverride != initialOverride) settings.setDpiOverride(portrait, pendingOverride)
            } else if (stored != panelMap) {
                settings.dpiPanelValues = PanelDensityPolicy.format(stored)
                panelMap = stored
            }
            AppLog.i("DpiSettingsFragment: saved DPI ${picked.dpi} to=${if (stored == null) "global" else "panel"} for panel ${panelKey ?: "none"}, layout=${picked.layout.ifEmpty { "none" }}")
            initialValue = picked.dpi
            initialLayout = picked.layout
            initialOverride = pendingOverride
        }
        if (settings.showsCarPlay()) {
            carPlayPicker.commitPendingInput()
            val cpDpi = carPlayPicker.selectedDpi
            if (cpDpi != initialCarPlayDpi) {
                settings.carPlayDpi = cpDpi
                initialCarPlayDpi = cpDpi
            }
        }
        settings.commit()
        updateSaveButtonState()
        ToastUtils.showToast(requireContext(), R.string.settings_saved, Toast.LENGTH_SHORT, force = true)
    }

    private fun handleBackPress() {
        // So the unsaved-changes prompt weighs the value the user typed, not the one it replaced.
        if (settings.showsAndroidAuto()) picker.commitPendingInput()
        if (settings.showsCarPlay()) carPlayPicker.commitPendingInput()
        if (hasChanges()) {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.unsaved_changes)
                .setMessage(R.string.unsaved_changes_message)
                .setPositiveButton(R.string.discard) { _, _ -> findNavController().navigateUp() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            findNavController().navigateUp()
        }
    }

    private data class Preview(val w: Int, val h: Int, val name: String, val par: Int, val panelW: Int, val panelH: Int)

    /** The visible size Android Auto gets at the stored resolution, its name and the pixel aspect ratio. */
    private fun previewResolution(): Preview {
        val m = realMetrics()
        val chosen = Settings.Resolution.fromId(settings.resolutionId)
        val r = if (chosen == null || chosen == Settings.Resolution.AUTO) {
            SystemOptimizer.recommendedResolution(m.widthPixels, m.heightPixels)
        } else chosen
        val (pw, ph) = AnnouncedDensityPolicy.orientPanel(
            m.widthPixels, m.heightPixels, AnnouncedDensityPolicy.previewPortrait(
                settings.screenOrientation, android.os.Build.VERSION.SDK_INT,
                resources.configuration.smallestScreenWidthDp,
                com.andrerinas.openheadunit.utils.HeadUnitScreenConfig.isSplitOrFreeform(requireActivity()),
                resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT,
            )
        )
        val (w, h) = AnnouncedDensityPolicy.visibleSize(settings.videoFitMode, pw, ph, r.width, r.height)
        val par = AnnouncedDensityPolicy.pixelAspectE4(
            settings.videoFitMode, pw, ph, r.width, r.height, settings.pixelAspectRatioE4
        )
        return Preview(w, h, r.resName, par, pw, ph)
    }

    private fun preview(
        value: Int, override: Boolean = pendingOverride, layout: DisplayLayoutPolicy.Pane? = storedPane()
    ): AnnouncedDensityPolicy.Decision {
        val p = previewResolution()
        val preset = OnboardingDisplayPolicy.initialPreset(
            settings.displaySizePreset, SystemOptimizer.DisplaySizePreset.SMALL_7_8
        )
        return AnnouncedDensityPolicy.decide(
            value, preset, p.w, p.h, p.par, override && !portrait, p.panelW, p.panelH, layout, portraitOverride = override && portrait
        )
    }

    /** Says so while the picked value is lower on the wire than on the slider, or sent past the floor or the touch cap. */
    private fun updateClampedNote() {
        val picked = (picker.pick as? DisplayLayoutPolicy.Pick.Manual)?.dpi
        val d = preview(picked ?: 0)
        val kind = AnnouncedDensityPolicy.noteFor(picked, d, portrait)
        val overridden = kind == Note.OVERRIDDEN || kind == Note.PORTRAIT_OVERRIDDEN
        val floor = if (overridden) preview(d.requested, false).announced else 0
        clampedNote.text = when (kind) {
            Note.NONE -> ""
            Note.CLAMPED -> getString(R.string.dpi_clamped_note, d.requested, d.announced)
            Note.PORTRAIT_CLAMPED -> getString(R.string.dpi_clamped_note_portrait, d.requested, d.announced)
            Note.OVERRIDDEN -> getString(R.string.dpi_floor_override_note, d.requested, floor)
            Note.PORTRAIT_OVERRIDDEN -> getString(R.string.dpi_portrait_override_note, d.announced, floor)
        }
        overrideButton.setText(if (overridden) R.string.resolution_use_recommended else R.string.resolution_use_anyway)
        val shown = if (kind == Note.NONE) View.GONE else View.VISIBLE
        clampedNote.visibility = shown
        overrideButton.visibility = shown
    }

    private fun realMetrics(): DisplayMetrics {
        val m = DisplayMetrics()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                requireContext().display?.getRealMetrics(m)
            } else {
                @Suppress("DEPRECATION")
                (requireContext().getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
            }
        } catch (_: Exception) {
        }
        return m
    }

    /** Warn (in red) when the chosen resolution is higher than the panel: the DPI is then computed
     * for the capped resolution the device actually projects, not the one the user picked. */
    private fun updateOverPanelWarning() {
        val m = realMetrics()
        val ceiling = SystemOptimizer.recommendedResolution(m.widthPixels, m.heightPixels)
        val chosen = Settings.Resolution.fromId(settings.resolutionId)
        val over = m.widthPixels > 0 && chosen != null && chosen != Settings.Resolution.AUTO &&
            (chosen.width > ceiling.width || chosen.height > ceiling.height)
        if (over) {
            overPanelWarning.text =
                getString(R.string.dpi_resolution_over_panel_warning, chosen!!.resName, ceiling.resName)
            overPanelWarning.visibility = View.VISIBLE
        } else {
            overPanelWarning.visibility = View.GONE
        }
    }

    companion object {
        private const val SAVE_ITEM_ID = 1001
    }
}
