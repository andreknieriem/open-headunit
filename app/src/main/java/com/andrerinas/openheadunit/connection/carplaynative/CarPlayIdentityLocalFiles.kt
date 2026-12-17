package com.andrerinas.openheadunit.connection.carplaynative

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import java.io.File
import java.util.Locale

/**
 * Pure policy and local-folder scanner for importing a CarPlay MFi identity (certificate + key)
 * on head units that ship without Android's `DocumentsUI` (`ACTION_OPEN_DOCUMENT`), such as
 * Topway TS18 units (#1471).
 */
object CarPlayIdentityLocalFiles {

    const val MAX_FILE_BYTES: Long = 64L * 1024L

    val ALLOWED_EXTENSIONS: Set<String> = setOf(
        "pem", "crt", "cer", "key", "der", "p7b", "p7c", "pkcs7", "pkcs8", "pk8", "p8",
    )

    enum class PickerStrategy {
        OPEN_DOCUMENT,
        LOCAL_FALLBACK,
    }

    /**
     * Picks the import path:
     * - API 19+ with a working `ACTION_OPEN_DOCUMENT` handler: use the system document picker.
     * - Below API 19 with `ACTION_GET_CONTENT`: handled by the caller's legacy picker.
     * - Otherwise (no `DocumentsUI` in firmware): use the built-in local folder picker (which
     *   also offers `ACTION_GET_CONTENT` as an optional button when a handler exists).
     */
    fun chooseStrategy(sdkInt: Int, canOpenDocument: Boolean): PickerStrategy =
        if (sdkInt >= Build.VERSION_CODES.KITKAT && canOpenDocument) {
            PickerStrategy.OPEN_DOCUMENT
        } else {
            PickerStrategy.LOCAL_FALLBACK
        }

    fun canResolveOpenDocument(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT) return false
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        return intent.resolveActivity(context.packageManager) != null
    }

    fun canResolveGetContent(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        return intent.resolveActivity(context.packageManager) != null
    }

    fun isCandidateFile(name: String, lengthBytes: Long): Boolean {
        if (lengthBytes !in 1..MAX_FILE_BYTES) return false
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.lastIndex) return false
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        return ext in ALLOWED_EXTENSIONS
    }

    /**
     * Scans [directories] (each root plus one level of subdirectories) for readable certificate
     * and key files, deduplicated by canonical path and sorted newest-first.
     */
    fun findCandidateFiles(directories: List<File>): List<File> {
        val seen = LinkedHashSet<String>()
        val found = mutableListOf<File>()

        fun visitDir(dir: File, depth: Int) {
            val entries = try {
                dir.listFiles()
            } catch (_: SecurityException) {
                null
            } ?: return
            for (entry in entries) {
                if (entry.isDirectory) {
                    if (depth == 0 && !entry.name.startsWith(".")) {
                        visitDir(entry, depth = 1)
                    }
                } else if (entry.isFile && entry.canRead() && isCandidateFile(entry.name, entry.length())) {
                    val key = try {
                        entry.canonicalPath
                    } catch (_: Exception) {
                        entry.absolutePath
                    }
                    if (seen.add(key)) found.add(entry)
                }
            }
        }

        for (dir in directories) {
            if (dir.exists() && dir.isDirectory && dir.canRead()) {
                visitDir(dir, depth = 0)
            }
        }

        return found.sortedWith(
            compareByDescending<File> { it.lastModified() }.thenBy { it.name.lowercase(Locale.ROOT) }
        )
    }

    /**
     * Candidate folders to scan on the unit: the app's own external folder (always readable with
     * no extra permission), plus Download, Documents, and internal storage root.
     */
    @Suppress("DEPRECATION")
    fun candidateDirectories(context: Context): List<File> {
        val dirs = mutableListOf<File>()
        context.getExternalFilesDir(null)?.let { dirs.add(it) }
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { dirs.add(it) }
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.let { dirs.add(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.let { dirs.add(it) }
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)?.let { dirs.add(it) }
        }
        Environment.getExternalStorageDirectory()?.let { dirs.add(it) }
        return dirs.distinctBy {
            try { it.canonicalPath } catch (_: Exception) { it.absolutePath }
        }
    }

    /** Human-readable drop folder that always works without extra storage permissions. */
    fun primaryDropFolderPath(context: Context): String =
        context.getExternalFilesDir(null)?.absolutePath
            ?: "Android/data/${context.packageName}/files"

    /** Compact label for a file row in the picker dialog, e.g. `cert.pem (Download)`. */
    fun displayLabel(file: File): String {
        val parent = file.parentFile?.name
        return if (parent.isNullOrBlank()) file.name else "${file.name} ($parent)"
    }
}
