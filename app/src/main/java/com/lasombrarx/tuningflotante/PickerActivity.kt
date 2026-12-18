package com.lasombrarx.tuningflotante

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Actividad transparente: abre el selector de imágenes de la galería y
 * le entrega el resultado al servicio de la ventana flotante.
 */
class PickerActivity : Activity() {

    private val requestCode = 77

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            @Suppress("DEPRECATION")
            startActivityForResult(i, requestCode)
        } catch (e: Exception) {
            Toast.makeText(this, "No se encontró un selector de imágenes", Toast.LENGTH_SHORT).show()
            notifyService(null)
            finish()
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onActivityResult(reqCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(reqCode, resultCode, data)
        val uri = if (resultCode == RESULT_OK) data?.data else null
        notifyService(uri)
        finish()
    }

    private fun notifyService(uri: android.net.Uri?) {
        val i = Intent(this, OverlayService::class.java)
        if (uri != null) {
            i.action = OverlayService.ACTION_IMAGE_URI
            i.data = uri
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            i.action = OverlayService.ACTION_PICK_CANCELED
        }
        try {
            startService(i)
        } catch (e: Exception) {
            // Si el servicio ya no existe no hay nada que hacer.
        }
    }
}
