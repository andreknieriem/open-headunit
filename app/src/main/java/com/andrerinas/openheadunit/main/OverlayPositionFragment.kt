package com.andrerinas.openheadunit.main

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.main.settings.SettingItem
import com.andrerinas.openheadunit.main.settings.SettingsAdapter
import com.andrerinas.openheadunit.utils.ProjectionCanvasPolicy
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.SystemUI
import com.andrerinas.openheadunit.view.DeviceReadings
import com.andrerinas.openheadunit.view.LinkRate
import com.andrerinas.openheadunit.view.PerformanceOverlay
import com.andrerinas.openheadunit.view.PerformanceOverlayField
import com.andrerinas.openheadunit.view.PerformanceOverlayPolicy
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the performance overlay sits. Saves only its own three settings; lines and order come as arguments. */
class OverlayPositionFragment : Fragment() {
    private lateinit var settings: Settings
    private lateinit var settingsAdapter: SettingsAdapter
    private var saveButton: MaterialButton? = null
    private var overlay: TextView? = null
    private lateinit var canvas: ProjectionCanvasPolicy.Rect
    private var previewScale = 1f

    private var pendingPosition = Settings.OverlayPosition.LEFT
    private var pendingX = 0
    private var pendingY = 0
    private var xChosen = false

    private val hasChanges: Boolean
        get() = pendingPosition != settings.overlayPosition ||
            pendingX != settings.overlayXPercent ||
            pendingY != settings.overlayYPercent

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = App.provide(requireContext()).settings
        pendingPosition = savedInstanceState?.let { Settings.OverlayPosition.fromInt(it.getInt(STATE_POSITION)) }
            ?: settings.overlayPosition
        pendingX = savedInstanceState?.getInt(STATE_X) ?: settings.overlayXPercent
        pendingY = savedInstanceState?.getInt(STATE_Y) ?: settings.overlayYPercent
        xChosen = savedInstanceState?.getBoolean(STATE_X_CHOSEN)
            ?: (settings.hasOverlayXPercent || pendingPosition == Settings.OverlayPosition.CUSTOM)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_POSITION, pendingPosition.value)
        outState.putInt(STATE_X, pendingX)
        outState.putInt(STATE_Y, pendingY)
        outState.putBoolean(STATE_X_CHOSEN, xChosen)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_overlay_position, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackPress()
            }
        })

        settingsAdapter = SettingsAdapter()
        val recyclerView = view.findViewById<RecyclerView>(R.id.recycler_view)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        // A drag rebinds the sliders many times a second; the change animation would flash them.
        recyclerView.itemAnimator = null
        recyclerView.adapter = settingsAdapter

        setupPreview(view.findViewById(R.id.preview_box), view.findViewById(R.id.preview_screen))
        setupToolbar(view.findViewById(R.id.toolbar))
        updateSettingsList()
    }

    override fun onDestroyView() {
        overlay = null
        saveButton = null
        super.onDestroyView()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPreview(box: FrameLayout, screen: FrameLayout) {
        canvas = SystemUI.projectionCanvas(requireActivity(), settings)
        // Absolute top left: the scale pivots there.
        screen.layoutParams = FrameLayout.LayoutParams(canvas.width, canvas.height, Gravity.TOP or Gravity.LEFT)
        screen.pivotX = 0f
        screen.pivotY = 0f
        // HUD mode mirrors this whole screen but not the projection's layout, so undo it here.
        if (settings.hudMirroring) box.scaleX = -1f

        val fields = PerformanceOverlayPolicy.fromBits(
            arguments?.getInt(ARG_FIELDS, -1)?.takeIf { it >= 0 }
                ?: PerformanceOverlayPolicy.toBits(settings.overlayFields)
        )
        val order = arguments?.getString(ARG_ORDER)?.let { PerformanceOverlayPolicy.normalizeOrder(it) }
            ?: settings.overlayOrder
        val textSizeSp = arguments?.getInt(ARG_TEXT_SIZE, -1)?.takeIf { it > 0 }
            ?: settings.overlayTextSizeSp
        val view = PerformanceOverlay.newView(projectionContext(), settings.hudMirroring)
        PerformanceOverlay.applyStyle(view, fields, order, textSizeSp)
        view.text = sampleText(fields, order)
        screen.addView(view, PerformanceOverlay.layoutParamsFor(pendingPosition))
        overlay = view
        screen.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            PerformanceOverlay.place(view, pendingPosition, pendingX, pendingY)
        }

        box.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val width = right - left
            val height = bottom - top
            if (width <= 0 || height <= 0) return@addOnLayoutChangeListener
            previewScale = minOf(width.toFloat() / canvas.width, height.toFloat() / canvas.height)
            screen.scaleX = previewScale
            screen.scaleY = previewScale
            screen.translationX = (width - canvas.width * previewScale) / 2
            screen.translationY = (height - canvas.height * previewScale) / 2
        }

        val slop = ViewConfiguration.get(requireContext()).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0f
        var startY = 0f
        var dragging = false
        // One finger owns the drag: pointer 0 changes hands when that finger lifts.
        var finger = MotionEvent.INVALID_POINTER_ID
        // The whole preview drags the box, which is too small to hit once scaled down.
        box.setOnTouchListener { touched, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touched.parent.requestDisallowInterceptTouchEvent(true)
                    downX = event.x
                    downY = event.y
                    startX = view.x
                    startY = view.y
                    dragging = false
                    finger = event.getPointerId(0)
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.actionIndex) == finger) finger = MotionEvent.INVALID_POINTER_ID
                }
                MotionEvent.ACTION_MOVE -> {
                    val index = event.findPointerIndex(finger)
                    if (index < 0) return@setOnTouchListener true
                    val dx = event.getX(index) - downX
                    val dy = event.getY(index) - downY
                    if (!dragging && abs(dx) < slop && abs(dy) < slop) return@setOnTouchListener true
                    dragging = true
                    pendingPosition = Settings.OverlayPosition.CUSTOM
                    xChosen = true
                    pendingX = PerformanceOverlayPolicy.percentFromPx(
                        startX + dx / previewScale, canvas.width, view.width
                    )
                    pendingY = PerformanceOverlayPolicy.percentFromPx(
                        startY + dy / previewScale, canvas.height, view.height
                    )
                    renderPreview()
                    updateSettingsList()
                    updateSaveButtonState()
                }
            }
            true
        }
    }

    /** The home screen's UI scale changes this screen's density, which the projection does not use. */
    private fun projectionContext(): ContextThemeWrapper {
        var context: android.content.Context = requireContext()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            val override = Configuration()
            override.densityDpi = context.applicationContext.resources.configuration.densityDpi
            // Old Android starts it at 1, which would replace the system font size.
            override.fontScale = 0f
            context = context.createConfigurationContext(override)
        }
        return ContextThemeWrapper(context, R.style.AppTheme)
    }

    private fun sampleText(fields: Set<PerformanceOverlayField>, order: List<PerformanceOverlayField>) =
        PerformanceOverlayPolicy.format(
            fields, 60, 25, 40, null, 45, 16L,
            DeviceReadings(80, true, 1024L, -55), LinkRate(8.5, 8.0, 0.3), order
        )

    private fun renderPreview() {
        // New params request a layout, and the layout places the box.
        overlay?.layoutParams = PerformanceOverlay.layoutParamsFor(pendingPosition)
    }

    private fun updateSettingsList() {
        val items = mutableListOf<SettingItem>()
        items.add(SettingItem.SegmentedButtonSettingEntry(
            stableId = "overlayPlace",
            nameResId = R.string.overlay_position,
            options = listOf(
                getString(R.string.margin_left),
                getString(R.string.margin_right),
                getString(R.string.overlay_position_custom)
            ),
            selectedIndex = pendingPosition.value,
            helpResId = R.string.overlay_position_help,
            onOptionSelected = { index -> pick(Settings.OverlayPosition.fromInt(index) ?: return@SegmentedButtonSettingEntry) }
        ))
        items.add(slider("overlayX", R.string.overlay_position_x, pendingX) {
            pendingX = it
            xChosen = true
        })
        items.add(slider("overlayY", R.string.overlay_position_y, pendingY) { pendingY = it })
        settingsAdapter.submitList(items)
    }

    private fun pick(position: Settings.OverlayPosition) {
        pendingX = when {
            position == Settings.OverlayPosition.CUSTOM ->
                PerformanceOverlayPolicy.customStartX(pendingPosition, pendingX, xChosen)
            // Back to a corner with X untouched: nothing of it is left to save.
            !xChosen -> settings.overlayXPercent
            else -> pendingX
        }
        pendingPosition = position
        renderPreview()
        updateSettingsList()
        updateSaveButtonState()
    }

    private fun slider(id: String, nameResId: Int, percent: Int, store: (Int) -> Unit): SettingItem =
        SettingItem.SliderSettingEntry(
            stableId = id,
            nameResId = nameResId,
            value = "$percent%",
            sliderValue = percent.toFloat(),
            valueFrom = 0f,
            valueTo = 100f,
            stepSize = 1f,
            isEnabled = pendingPosition == Settings.OverlayPosition.CUSTOM,
            onValueChanged = { value ->
                val picked = value.roundToInt()
                // The slider may be bound to an older row; the next diff compares the list's row.
                // Resubmitting here would rebind the slider mid-drag.
                settingsAdapter.currentList.filterIsInstance<SettingItem.SliderSettingEntry>()
                    .firstOrNull { it.stableId == id }?.let {
                        it.sliderValue = picked.toFloat()
                        it.value = "$picked%"
                    }
                store(picked)
                renderPreview()
                updateSaveButtonState()
            }
        )

    private fun setupToolbar(toolbar: MaterialToolbar) {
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
        if (pendingPosition != settings.overlayPosition) settings.overlayPosition = pendingPosition
        if (pendingX != settings.overlayXPercent) settings.overlayXPercent = pendingX
        if (pendingY != settings.overlayYPercent) settings.overlayYPercent = pendingY
        navigateBack()
    }

    companion object {
        const val ARG_FIELDS = "overlayFields"
        const val ARG_ORDER = "overlayOrder"
        const val ARG_TEXT_SIZE = "overlayTextSize"
        private const val STATE_POSITION = "position"
        private const val STATE_X = "x"
        private const val STATE_Y = "y"
        private const val STATE_X_CHOSEN = "xChosen"
        private const val SAVE_ITEM_ID = 1001
    }
}
