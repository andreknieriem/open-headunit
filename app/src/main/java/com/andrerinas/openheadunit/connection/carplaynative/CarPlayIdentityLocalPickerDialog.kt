package com.andrerinas.openheadunit.connection.carplaynative

import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.utils.ToastUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File

/**
 * In-app multi-select file picker dialog used when the head unit lacks `ACTION_OPEN_DOCUMENT`
 * (e.g. Topway TS18 without DocumentsUI, #1471).
 */
object CarPlayIdentityLocalPickerDialog {

    fun show(
        context: Context,
        onFilesSelected: (List<Uri>) -> Unit,
        onTryGetContent: (() -> Unit)? = null,
    ) {
        val files = CarPlayIdentityLocalFiles.findCandidateFiles(
            CarPlayIdentityLocalFiles.candidateDirectories(context)
        )
        if (files.isEmpty()) {
            val dropPath = CarPlayIdentityLocalFiles.primaryDropFolderPath(context)
            val builder = MaterialAlertDialogBuilder(context, R.style.DarkAlertDialog)
                .setTitle(R.string.carplay_native_import_local_title)
                .setMessage(context.getString(R.string.carplay_native_import_local_empty, dropPath))
                .setPositiveButton(android.R.string.ok, null)
            if (onTryGetContent != null && CarPlayIdentityLocalFiles.canResolveGetContent(context)) {
                builder.setNeutralButton(R.string.carplay_native_import_other_picker) { _, _ ->
                    onTryGetContent()
                }
            }
            builder.show()
            return
        }

        val labels = files.map { CarPlayIdentityLocalFiles.displayLabel(it) }.toTypedArray()
        val checked = BooleanArray(files.size)
        val builder = MaterialAlertDialogBuilder(context, R.style.DarkAlertDialog)
            .setTitle(R.string.carplay_native_import_local_title)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(R.string.carplay_native_import_local_confirm) { _, _ ->
                val picked = files.indices
                    .filter { checked[it] }
                    .map { Uri.fromFile(files[it]) }
                if (picked.isEmpty()) {
                    ToastUtils.showToast(
                        context,
                        R.string.carplay_native_import_local_none_selected,
                        Toast.LENGTH_SHORT,
                        force = true,
                    )
                } else {
                    onFilesSelected(picked)
                }
            }
            .setNegativeButton(R.string.cancel, null)
        if (onTryGetContent != null && CarPlayIdentityLocalFiles.canResolveGetContent(context)) {
            builder.setNeutralButton(R.string.carplay_native_import_other_picker) { _, _ ->
                onTryGetContent()
            }
        }
        builder.show()
    }
}
