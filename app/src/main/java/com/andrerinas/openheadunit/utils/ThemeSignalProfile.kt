package com.andrerinas.openheadunit.utils

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.Settings as SystemSettings

/**
 * Where a head unit publishes its own light/dark theme: one integer key of the Android settings
 * provider that flips between a value for the dark and one for the light theme.
 *
 * Some launchers (e.g. BAIC BJ30E) keep the theme in their own key and never touch the Android
 * night mode, so the system `uiMode` stays "light" and the usual automatic theme cannot follow it.
 */
data class ThemeSignalProfile(
    val id: String,
    val key: String,
    val namespace: Namespace,
    val darkValues: Set<Int>,
    val lightValues: Set<Int>
) {
    enum class Namespace(val value: Int) {
        SYSTEM(0),
        GLOBAL(1),
        SECURE(2);

        companion object {
            fun fromInt(value: Int): Namespace = values().firstOrNull { it.value == value } ?: SYSTEM
        }
    }

    /** true = dark, false = light, null = the key is missing or holds a value this profile does not know. */
    fun resolve(value: Int?): Boolean? = when (value) {
        null -> null
        in darkValues -> true
        in lightValues -> false
        else -> null
    }

    fun uri(): Uri = when (namespace) {
        Namespace.SYSTEM -> SystemSettings.System.getUriFor(key)
        // Settings.Global exists from API 17; below that the key can only be in System.
        Namespace.GLOBAL ->
            if (android.os.Build.VERSION.SDK_INT >= 17) SystemSettings.Global.getUriFor(key)
            else SystemSettings.System.getUriFor(key)
        Namespace.SECURE -> SystemSettings.Secure.getUriFor(key)
    }

    /** The key's current value, null when it is missing, not a number, or not readable. */
    fun read(resolver: ContentResolver): Int? = try {
        val raw = when (namespace) {
            Namespace.SYSTEM -> SystemSettings.System.getString(resolver, key)
            Namespace.GLOBAL ->
                if (android.os.Build.VERSION.SDK_INT >= 17) SystemSettings.Global.getString(resolver, key)
                else SystemSettings.System.getString(resolver, key)
            Namespace.SECURE -> SystemSettings.Secure.getString(resolver, key)
        }
        raw?.trim()?.toIntOrNull()
    } catch (_: Exception) {
        null
    }

    companion object {
        const val CUSTOM_ID = "custom"
        const val BAIC_BJ30_ID = "baic_bj30"

        /**
         * BAIC BJ30 / BJ30E launcher: `key_c52x_skin` in Settings.System, 12 = dark, 11 = light.
         * Mapping inferred from the wallpaper colors of a real unit while switching the theme.
         */
        val BAIC_BJ30 = ThemeSignalProfile(
            id = BAIC_BJ30_ID,
            key = "key_c52x_skin",
            namespace = Namespace.SYSTEM,
            darkValues = setOf(12),
            lightValues = setOf(11)
        )

        /** The ready-made profiles, in the order they are offered. */
        val presets: List<ThemeSignalProfile> = listOf(BAIC_BJ30)

        fun preset(id: String?): ThemeSignalProfile? = presets.firstOrNull { it.id == id }

        /** The first preset whose key exists on this unit and holds a value it knows. */
        fun detect(context: Context): ThemeSignalProfile? {
            val resolver = context.contentResolver
            return presets.firstOrNull { it.resolve(it.read(resolver)) != null }
        }

        /** Light/dark from the system wallpaper's hints; the fallback for a value no profile knows. */
        fun wallpaperIsDark(context: Context): Boolean? {
            // WallpaperColors.getColorHints() only exists from API 31.
            if (android.os.Build.VERSION.SDK_INT < 31) return null
            return try {
                val wm = android.app.WallpaperManager.getInstance(context)
                val colors = wm.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM) ?: return null
                // HINT_SUPPORTS_DARK_THEME = 2
                (colors.colorHints and 2) != 0
            } catch (_: Exception) {
                null
            }
        }
    }
}
