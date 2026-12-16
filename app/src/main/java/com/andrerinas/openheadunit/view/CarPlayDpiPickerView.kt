package com.andrerinas.openheadunit.view

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxMessages
import com.andrerinas.openheadunit.main.settings.SettingsPalette
import com.andrerinas.openheadunit.utils.CarPlayDpiPolicy
import com.andrerinas.openheadunit.utils.SystemOptimizer
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import kotlin.math.roundToInt

/**
 * Reusable Apple CarPlay DPI picker: quick size steps (Small / Medium / Large / Auto) plus a
 * collapsible Advanced slider and exact number field. Used by both the setup wizard and the DPI
 * settings screen.
 */
@SuppressLint("ClickableViewAccessibility")
class CarPlayDpiPickerView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : LinearLayout(context, attrs, defStyle) {

    private val sizes: MaterialButtonToggleGroup
    private val btnSmall: MaterialButton
    private val btnMedium: MaterialButton
    private val btnLarge: MaterialButton
    private val btnAuto: MaterialButton
    private val summary: TextView
    private val advancedToggle: MaterialButton
    private val advanced: View
    private val slider: Slider
    private val input: TextInputEditText

    private val palette = SettingsPalette.from(context)
    private var canvasW = 0
    private var canvasH = 0
    private var recommended = CarPlayDpiPolicy.AUTO_MAX_RECOMMENDED
    private var steps = CarPlayDpiPolicy.sizeSteps(recommended)
    private var auto = true
    private var manualDpi = recommended
    private var advancedOpen = false
    private var userInteracted = false
    private var isBinding = false
    private var onPickChanged: (() -> Unit)? = null

    /** Selected CarPlay DPI to store: 0 = Auto (uses recommended DPI), > 0 = explicit DPI. */
    val selectedDpi: Int get() = if (auto) 0 else manualDpi

    /** True once the user actively tapped a button, dragged the slider, or edited the number field. */
    val hasUserInteracted: Boolean get() = userInteracted

    init {
        orientation = VERTICAL
        isFocusableInTouchMode = true
        LayoutInflater.from(context).inflate(R.layout.view_carplay_dpi_picker, this, true)

        sizes = findViewById(R.id.carplay_dpi_sizes)
        btnSmall = findViewById(R.id.carplay_dpi_btn_small)
        btnMedium = findViewById(R.id.carplay_dpi_btn_medium)
        btnLarge = findViewById(R.id.carplay_dpi_btn_large)
        btnAuto = findViewById(R.id.carplay_dpi_btn_auto)
        summary = findViewById(R.id.carplay_dpi_summary)
        advancedToggle = findViewById(R.id.carplay_dpi_advanced_toggle)
        advanced = findViewById(R.id.carplay_dpi_advanced)
        slider = findViewById(R.id.carplay_dpi_slider)
        input = findViewById(R.id.carplay_dpi_input)

        val tint = ColorStateList.valueOf(palette.primary)
        advancedToggle.setTextColor(tint)
        advancedToggle.iconTint = tint

        sizes.addOnButtonCheckedListener { _, id, checked ->
            if (isBinding) return@addOnButtonCheckedListener
            if (!checked) {
                post { render() }
                return@addOnButtonCheckedListener
            }
            when (id) {
                R.id.carplay_dpi_btn_small -> setManual(steps.small)
                R.id.carplay_dpi_btn_medium -> setManual(steps.medium)
                R.id.carplay_dpi_btn_large -> setManual(steps.large)
                R.id.carplay_dpi_btn_auto -> setAuto()
            }
        }

        slider.addOnChangeListener { _, value, _ ->
            if (!isBinding) setManual(value.toInt())
        }
        slider.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) userInteracted = true
            false
        }

        advancedToggle.setOnClickListener {
            if (advancedOpen) {
                commitInput()
                dismissKeyboard()
            }
            advancedOpen = !advancedOpen
            renderAdvanced()
        }

        input.setOnEditorActionListener { _, actionId, event ->
            val done = actionId == EditorInfo.IME_ACTION_DONE ||
                (actionId == EditorInfo.IME_NULL && (event == null || event.action == KeyEvent.ACTION_DOWN))
            if (done) {
                commitInput()
                dismissKeyboard()
                true
            } else {
                false
            }
        }
        input.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus && !isBinding) commitInput()
        }
    }

    fun setOnPickChanged(listener: (() -> Unit)?) {
        onPickChanged = listener
    }

    fun configure(
        displayWidth: Int,
        displayHeight: Int,
        preset: SystemOptimizer.DisplaySizePreset,
        storedDpi: Int,
        fresh: Boolean,
    ) {
        val (cw, ch) = CarPlayBoxMessages.openSize(displayWidth, displayHeight)
        canvasW = cw
        canvasH = ch
        recommended = CarPlayDpiPolicy.recommendedDpi(displayWidth, displayHeight, preset)
        steps = CarPlayDpiPolicy.sizeSteps(recommended)
        if (fresh) {
            userInteracted = false
            if (storedDpi > 0) {
                auto = false
                manualDpi = CarPlayDpiPolicy.clampInput(storedDpi)
                if (manualDpi != steps.small && manualDpi != steps.medium && manualDpi != steps.large) {
                    advancedOpen = true
                }
            } else {
                auto = true
                manualDpi = recommended
            }
        } else if (auto) {
            manualDpi = recommended
        }
        render()
    }

    fun commitPendingInput() {
        if (advancedOpen) commitInput()
    }

    private fun setAuto() {
        userInteracted = true
        auto = true
        manualDpi = recommended
        render()
        onPickChanged?.invoke()
    }

    private fun setManual(dpi: Int) {
        userInteracted = true
        auto = false
        manualDpi = CarPlayDpiPolicy.clampInput(dpi).coerceAtLeast(CarPlayDpiPolicy.MIN_DPI)
        render()
        onPickChanged?.invoke()
    }

    private fun commitInput() {
        val raw = input.text?.toString()?.trim()?.toIntOrNull()
        if (raw == null) {
            render()
            return
        }
        if (raw == (if (auto) recommended else manualDpi)) return
        val clamped = CarPlayDpiPolicy.clampInput(raw)
        if (clamped == 0) setAuto() else setManual(clamped)
    }

    private fun dismissKeyboard() {
        input.clearFocus()
        requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
    }

    private fun render() {
        isBinding = true
        val checkId = when {
            auto -> R.id.carplay_dpi_btn_auto
            manualDpi == steps.small -> R.id.carplay_dpi_btn_small
            manualDpi == steps.medium -> R.id.carplay_dpi_btn_medium
            manualDpi == steps.large -> R.id.carplay_dpi_btn_large
            else -> View.NO_ID
        }
        if (checkId == View.NO_ID) {
            sizes.clearChecked()
        } else if (sizes.checkedButtonId != checkId) {
            sizes.check(checkId)
        }

        val effective = if (auto) recommended else manualDpi
        summary.text = if (auto) {
            context.getString(R.string.carplay_dpi_summary_auto, effective, canvasW, canvasH)
        } else {
            context.getString(R.string.carplay_dpi_summary_manual, effective, canvasW, canvasH)
        }

        val snappedSlider = ((effective.toFloat() / CarPlayDpiPolicy.SLIDER_STEP).roundToInt() *
            CarPlayDpiPolicy.SLIDER_STEP).coerceIn(CarPlayDpiPolicy.SLIDER_MIN, CarPlayDpiPolicy.SLIDER_MAX)
        slider.value = snappedSlider.toFloat()
        if (input.text?.toString() != effective.toString()) input.setText(effective.toString())
        renderAdvanced()
        isBinding = false
    }

    private fun renderAdvanced() {
        advanced.visibility = if (advancedOpen) VISIBLE else GONE
        advancedToggle.icon = AppCompatResources.getDrawable(
            context,
            if (advancedOpen) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down
        )
    }
}
