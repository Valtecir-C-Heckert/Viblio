package br.com.viblio.ui

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore

/**
 * Launches the system Gallery / Photo Picker directly (without opening the file browser)
 * and without requiring broad storage permissions.
 */
object GalleryPicker {
    fun pickImage(activity: Activity, requestCode: Int): Boolean {
        val candidates = buildList {
            if (supportsPhotoPicker()) {
                add(Intent(MediaStore.ACTION_PICK_IMAGES).apply { type = "image/*" })
            }
            add(Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply { type = "image/*" })
            add(Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            })
            add(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            })
        }
        for (intent in candidates) {
            if (intent.resolveActivity(activity.packageManager) != null) {
                val launched = runCatching {
                    @Suppress("DEPRECATION")
                    activity.startActivityForResult(intent, requestCode)
                    true
                }.getOrDefault(false)
                if (launched) return true
            }
        }
        return runCatching {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(candidates.first(), requestCode)
            true
        }.getOrDefault(false)
    }

    private fun supportsPhotoPicker(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2
    }
}
