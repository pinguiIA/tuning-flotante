package com.lasombrarx.tuningflotante

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView

/** Reproductores dentro de la app (video y audio) y compartir con el menú de Android. */
object Players {

    fun playVideo(a: Activity, uri: Uri) {
        val d = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = FrameLayout(a).apply { setBackgroundColor(0xFF000000.toInt()) }
        val vv = VideoView(a)
        box.addView(vv, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        val mc = MediaController(a)
        mc.setAnchorView(box)
        vv.setMediaController(mc)
        vv.setOnPreparedListener { it.isLooping = false; vv.start() }
        vv.setOnErrorListener { _, _, _ ->
            Toast.makeText(a, "No se pudo reproducir este video", Toast.LENGTH_LONG).show()
            d.dismiss()
            true
        }
        val close = TextView(a).apply {
            text = "✕"
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = roundRect(0x88000000.toInt(), a.dp(22).toFloat())
            setOnClickListener { d.dismiss() }
        }
        box.addView(close, FrameLayout.LayoutParams(a.dp(44), a.dp(44), Gravity.TOP or Gravity.END).apply {
            setMargins(0, a.dp(40), a.dp(16), 0)
        })
        d.setContentView(box)
        d.setOnDismissListener { try { vv.stopPlayback() } catch (_: Exception) {} }
        d.show()
        vv.setVideoURI(uri)
    }

    fun playAudio(a: Activity, uri: Uri, title: String) {
        val p = Pal.get(a)
        val d = Dialog(a)
        val ui = Handler(Looper.getMainLooper())
        val mp = MediaPlayer()
        var ready = false

        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(24), a.dp(24), a.dp(24), a.dp(16))
            background = roundRect(p.surface, a.dp(24).toFloat(), p.accent, a.dp(1))
        }
        col.addView(a.label(title, 14f, p.text, true))
        val time = a.label("00:00 / 00:00", 12f, p.sub).apply { setPadding(0, a.dp(8), 0, 0) }
        val seek = SeekBar(a).apply { max = 1000; isEnabled = false }
        val btn = TextView(a).apply {
            text = "▶  Reproducir"
            textSize = 18f
            setTextColor(p.onAccent)
            gravity = Gravity.CENTER
            background = gradientRect(p.accent, p.accent2, a.dp(16).toFloat())
            setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12))
        }
        col.addView(seek, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = a.dp(16) })
        col.addView(time)
        col.addView(btn, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = a.dp(16) })
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setContentView(col)
        d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.window?.setLayout(
            (a.resources.displayMetrics.widthPixels * 0.9f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val tickRun = object : Runnable {
            override fun run() {
                if (!ready) return
                val pos = try { mp.currentPosition } catch (_: Exception) { 0 }
                val dur = try { mp.duration } catch (_: Exception) { 0 }
                if (dur > 0) seek.progress = (pos * 1000L / dur).toInt()
                time.text = "${RecMath.formatTime(pos.toLong())} / ${RecMath.formatTime(dur.toLong())}"
                if (mp.isPlaying) ui.postDelayed(this, 200)
            }
        }

        try {
            mp.setDataSource(a, uri)
            mp.setOnPreparedListener {
                ready = true
                seek.isEnabled = true
                time.text = "00:00 / ${RecMath.formatTime(it.duration.toLong())}"
            }
            mp.setOnCompletionListener {
                btn.text = "▶  Reproducir"
                seek.progress = 0
                time.text = "00:00 / ${RecMath.formatTime(it.duration.toLong())}"
            }
            mp.setOnErrorListener { _, _, _ ->
                Toast.makeText(a, "No se pudo reproducir este audio", Toast.LENGTH_LONG).show()
                d.dismiss()
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            Toast.makeText(a, "No se pudo abrir este audio", Toast.LENGTH_LONG).show()
            mp.release()
            return
        }
        btn.setOnClickListener {
            if (!ready) return@setOnClickListener
            if (mp.isPlaying) {
                mp.pause()
                btn.text = "▶  Continuar"
            } else {
                mp.start()
                btn.text = "⏸  Pausar"
                ui.post(tickRun)
            }
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) {
                if (fromUser && ready) mp.seekTo((mp.duration.toLong() * v / 1000L).toInt())
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        d.setOnDismissListener {
            ui.removeCallbacksAndMessages(null)
            try { mp.release() } catch (_: Exception) {}
        }
        d.show()
    }

    fun share(a: Activity, uri: Uri, mime: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            a.startActivity(Intent.createChooser(send, "Compartir con…"))
        } catch (_: Exception) {
            Toast.makeText(a, "No hay apps para compartir", Toast.LENGTH_SHORT).show()
        }
    }
}
