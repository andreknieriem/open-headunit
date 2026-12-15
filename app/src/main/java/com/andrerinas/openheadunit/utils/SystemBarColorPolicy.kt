package com.andrerinas.openheadunit.utils

/**
 * Which own system bar color the app shows. The mode says how the user chose it: none, one color
 * for every theme, or one for the light and one for the dark theme.
 *
 * The light color is also the one color of [Mode.SINGLE]. The dark color was added later, so one
 * nobody has set yet follows the light one, and a dark color set to 0 is a choice, not an absence:
 * it means no own color in the dark theme.
 */
object SystemBarColorPolicy {
    enum class Mode(val value: Int) {
        DEFAULT(0),
        SINGLE(1),
        PER_THEME(2);

        companion object {
            fun fromInt(value: Int): Mode? = values().firstOrNull { it.value == value }
        }
    }

    /**
     * The mode in use. [stored] is the saved choice, null when there is none: an install from
     * before the modes then keeps its look, by the colors it has.
     */
    fun mode(stored: Int?, light: Int, nightSet: Boolean): Mode =
        stored?.let { Mode.fromInt(it) } ?: when {
            nightSet -> Mode.PER_THEME
            light != 0 -> Mode.SINGLE
            else -> Mode.DEFAULT
        }

    /** The color to paint, 0 for none. [night] is null while the dark color has not been set. */
    fun resolve(mode: Mode, isNight: Boolean, light: Int, night: Int?): Int = when (mode) {
        Mode.DEFAULT -> 0
        Mode.SINGLE -> light
        Mode.PER_THEME -> if (isNight) night ?: light else light
    }
}
