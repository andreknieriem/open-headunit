package com.andrerinas.openheadunit.utils

/**
 * Which own system bar color a theme gets. Each theme has its own color, 0 is none. The dark theme
 * was added after the light one, so a dark color nobody has set yet follows the light one and the
 * look of an install that only ever picked one color does not change. A dark color set to 0 is a
 * choice, not an absence: it means no own color in the dark theme.
 */
object SystemBarColorPolicy {
    fun resolve(isNight: Boolean, light: Int, night: Int?): Int =
        if (isNight) night ?: light else light
}
