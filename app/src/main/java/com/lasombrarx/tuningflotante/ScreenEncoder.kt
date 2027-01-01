package com.lasombrarx.tuningflotante

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.view.Surface
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Motor de grabación de pantalla: video H.264 desde la pantalla virtual + audio AAC opcional
 * (audio interno con AudioPlaybackCapture y/o micrófono, mezclados en PCM) dentro de un MP4.
 * Las dimensiones salen de la pantalla real, sin lienzo negro.
 */
class ScreenEncoder(
    private val ctx: Context,
    private val target: OutTarget,
    private val projection: MediaProjection,
    private val width: Int,
    private val height: Int,
    private val dpi: Int,
    private val fps: Int,
    private val bitrate: Int,
    private val wantInternal: Boolean,
    private val wantMic: Boolean,
    private val handler: Handler,
    private val onProblem: (String) -> Unit
) {
    companion object {
        private const val RATE = 44100
        private const val CHUNK = 2048   // cuadros de audio por vuelta (~46 ms)

        /**
         * Ajusta el tamaño a lo que el codificador de este teléfono acepta (múltiplos y límites),
         * conservando la proporción de la pantalla.
         */
        fun fitSize(w: Int, h: Int, fps: Int): IntArray {
            var wa = 2
            var ha = 2
            var caps: MediaCodecInfo.VideoCapabilities? = null
            try {
                val info = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
                    it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
                }
                caps = info?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
                if (caps != null) { wa = caps.widthAlignment; ha = caps.heightAlignment }
            } catch (_: Exception) {}
            var cw = w
            var ch = h
            for (i in 0 until 14) {
                val aw = RecMath.alignDown(cw, max(2, wa))
                val ah = RecMath.alignDown((aw.toLong() * h / w).toInt(), max(2, ha))
                val ok = try {
                    caps == null || (caps.isSizeSupported(aw, ah) && caps.areSizeAndRateSupported(aw, ah, fps.toDouble()))
                } catch (_: Exception) { true }
                if (ok) return intArrayOf(aw, ah)
                cw = (cw * 0.9f).roundToInt()
                ch = (ch * 0.9f).roundToInt()
            }
            return intArrayOf(RecMath.alignDown(w, 2), RecMath.alignDown(h, 2))
        }
    }

    private var videoEnc: MediaCodec? = null
    private var audioEnc: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var inputSurface: Surface? = null
    private var vdisplay: VirtualDisplay? = null
    private var internalRec: AudioRecord? = null
    private var micRec: AudioRecord? = null
    private var audioThread: Thread? = null
    private var drainThread: Thread? = null

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var failed = false

    // Muxer
    private val muxLock = Any()
    private var vTrack = -1
    private var aTrack = -1
    private var muxStarted = false
    private var videoSamples = 0
    private class Pending(val video: Boolean, val data: ByteArray, val pts: Long, val flags: Int)
    private val pending = ArrayList<Pending>()

    // Tiempo del video
    private var baseV = -1L
    private var shiftV = 0L
    private var lastRawKept = -1L
    private var lastOutV = 0L
    @Volatile private var rebaseNext = false
    private var gapUs = 1_000_000L / 30

    /** true si el audio interno o el micrófono quedaron funcionando (para avisar a la persona). */
    var hasAudio = false
        private set
    var internalOk = false
        private set
    var micOk = false
        private set

    fun start() {
        gapUs = 1_000_000L / max(1, fps)
        muxer = if (target.pfd != null) MediaMuxer(target.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        else MediaMuxer(target.file!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        // --- Video ---
        val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        val ve = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        videoEnc = ve
        ve.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = ve.createInputSurface()

        // --- Audio (antes de empezar el video para alinear el tiempo cero) ---
        setupAudio()

        ve.start()
        audioEnc?.start()
        vdisplay = projection.createVirtualDisplay(
            "TuningFlotante", width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, inputSurface, null, handler
        )
        running = true
        drainThread = Thread({ drainLoop() }, "tf-drain").also { it.start() }
        if (audioEnc != null) {
            internalRec?.startRecording()
            micRec?.startRecording()
            audioThread = Thread({ audioLoop() }, "tf-audio").also { it.start() }
        }
    }

    // ------------------------------------------------------------------
    // Audio
    // ------------------------------------------------------------------

    private fun setupAudio() {
        if (!wantInternal && !wantMic) return
        val bufSize = max(
            AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT) * 4,
            CHUNK * 4 * 4
        )
        val stereo = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val mono = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()

        if (wantInternal && Build.VERSION.SDK_INT >= 29) {
            try {
                val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val r = AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg)
                    .setAudioFormat(stereo).setBufferSizeInBytes(bufSize).build()
                if (r.state == AudioRecord.STATE_INITIALIZED) { internalRec = r; internalOk = true } else r.release()
            } catch (_: Exception) {
                internalRec = null
            }
        }
        if (wantMic) {
            try {
                val r = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(mono).setBufferSizeInBytes(max(bufSize / 2, CHUNK * 2 * 4)).build()
                if (r.state == AudioRecord.STATE_INITIALIZED) { micRec = r; micOk = true } else r.release()
            } catch (_: Exception) {
                micRec = null
            }
        }
        if (internalRec == null && micRec == null) return

        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 4 * 2)
        }
        val ae = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        ae.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        audioEnc = ae
        hasAudio = true
    }

    private fun audioLoop() {
        val ae = audioEnc ?: return
        val ir = internalRec
        val mr = micRec
        val inBuf = ShortArray(CHUNK * 2)
        val micBuf = ShortArray(CHUNK)
        val outBytes = ByteArray(CHUNK * 2 * 2)
        val both = ir != null && mr != null
        val gInternal = if (both) 0.8f else 1f
        val gMic = 1f
        var frames = 0L
        var silentMs = 0L
        var warned = false
        try {
            while (running) {
                var gotIn = false
                var gotMic = false
                if (ir != null) {
                    val n = ir.read(inBuf, 0, CHUNK * 2, AudioRecord.READ_BLOCKING)
                    gotIn = n == CHUNK * 2
                    if (!gotIn) inBuf.fill(0)
                }
                if (mr != null) {
                    val n = mr.read(micBuf, 0, CHUNK, AudioRecord.READ_BLOCKING)
                    gotMic = n == CHUNK
                    if (!gotMic) micBuf.fill(0)
                }
                if (!gotIn && !gotMic && (ir != null || mr != null)) {
                    // Ninguna fuente entregó datos: esperar un instante y seguir
                    try { Thread.sleep(20) } catch (_: InterruptedException) {}
                    continue
                }
                if (paused) continue   // se lee y se descarta: así no se desborda el búfer

                // Aviso si el audio interno llega en silencio total durante 6 s
                if (ir != null && !warned) {
                    var peak = 0
                    var i = 0
                    while (i < inBuf.size) { val v = kotlin.math.abs(inBuf[i].toInt()); if (v > peak) peak = v; i += 8 }
                    if (peak > 0) silentMs = -1_000_000L else if (silentMs >= 0) silentMs += 46
                    if (silentMs > 6000) {
                        warned = true
                        handler.post { onProblem("No se detecta audio interno. Puede que no esté sonando nada o que la app no permita capturar su sonido.") }
                    }
                }

                var o = 0
                for (i in 0 until CHUNK) {
                    val l = if (ir != null) inBuf[2 * i].toInt() else 0
                    val r = if (ir != null) inBuf[2 * i + 1].toInt() else 0
                    val m = if (mr != null) micBuf[i].toInt() else 0
                    val sl = RecMath.mix(l, gInternal, m, gMic).toInt()
                    val sr = RecMath.mix(r, gInternal, m, gMic).toInt()
                    outBytes[o++] = (sl and 0xFF).toByte(); outBytes[o++] = ((sl shr 8) and 0xFF).toByte()
                    outBytes[o++] = (sr and 0xFF).toByte(); outBytes[o++] = ((sr shr 8) and 0xFF).toByte()
                }
                feedAudio(ae, outBytes, outBytes.size, frames * 1_000_000L / RATE, 0)
                frames += CHUNK
            }
        } catch (e: Exception) {
            fail("El audio se detuvo por un error: ${e.message}")
        } finally {
            try { feedAudio(ae, ByteArray(0), 0, frames * 1_000_000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM) } catch (_: Exception) {}
        }
    }

    private fun feedAudio(ae: MediaCodec, data: ByteArray, len: Int, pts: Long, flags: Int) {
        var tries = 0
        while (tries < 100) {
            val idx = ae.dequeueInputBuffer(20_000)
            if (idx >= 0) {
                val b = ae.getInputBuffer(idx) ?: return
                b.clear()
                if (len > 0) b.put(data, 0, len)
                ae.queueInputBuffer(idx, 0, len, pts, flags)
                return
            }
            tries++
        }
    }

    // ------------------------------------------------------------------
    // Salida hacia el MP4
    // ------------------------------------------------------------------

    private fun drainLoop() {
        val ve = videoEnc ?: return
        val ae = audioEnc
        var vDone = false
        var aDone = ae == null
        try {
            while (!(vDone && aDone)) {
                if (!vDone) vDone = drain(ve, true, if (aDone) 20_000L else 5_000L)
                if (!aDone && ae != null) aDone = drain(ae, false, if (vDone) 20_000L else 5_000L)
            }
        } catch (e: Exception) {
            fail("Error al escribir el video: ${e.message}")
        }
    }

    /** Devuelve true cuando el códec terminó (fin de flujo). */
    private fun drain(codec: MediaCodec, video: Boolean, firstTimeoutUs: Long): Boolean {
        val info = MediaCodec.BufferInfo()
        var timeout = firstTimeoutUs
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, timeout)
            timeout = 0
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> synchronized(muxLock) {
                    val t = muxer!!.addTrack(codec.outputFormat)
                    if (video) vTrack = t else aTrack = t
                    maybeStartMuxer()
                }
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    val config = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (buf != null && info.size > 0 && !config) {
                        var pts = info.presentationTimeUs
                        var keep = true
                        if (video) {
                            if (baseV < 0) baseV = pts
                            if (rebaseNext) {
                                shiftV += (pts - lastRawKept) - gapUs
                                if (shiftV < 0) shiftV = 0
                                rebaseNext = false
                            }
                            lastRawKept = pts
                            pts = pts - baseV - shiftV
                            if (pts < lastOutV) pts = lastOutV
                            lastOutV = pts
                            keep = !failed
                        }
                        if (keep) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            writeSample(video, buf, pts, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        }
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (eos) return true
                }
            }
        }
    }

    private fun writeSample(video: Boolean, buf: ByteBuffer, pts: Long, flags: Int) {
        synchronized(muxLock) {
            if (!muxStarted) {
                val copy = ByteArray(buf.remaining())
                buf.get(copy)
                pending.add(Pending(video, copy, pts, flags))
                return
            }
            val track = if (video) vTrack else aTrack
            if (track < 0) return
            val bi = MediaCodec.BufferInfo()
            bi.set(buf.position(), buf.remaining(), pts, flags)
            muxer!!.writeSampleData(track, buf, bi)
            if (video) videoSamples++
        }
    }

    private fun maybeStartMuxer() {
        val needAudio = audioEnc != null
        if (vTrack >= 0 && (!needAudio || aTrack >= 0) && !muxStarted) startMuxerNow()
    }

    private fun startMuxerNow() {
        muxer!!.start()
        muxStarted = true
        for (p in pending) {
            val track = if (p.video) vTrack else aTrack
            if (track < 0) continue
            val bb = ByteBuffer.wrap(p.data)
            val bi = MediaCodec.BufferInfo()
            bi.set(0, p.data.size, p.pts, p.flags)
            muxer!!.writeSampleData(track, bb, bi)
            if (p.video) videoSamples++
        }
        pending.clear()
    }

    // ------------------------------------------------------------------
    // Control
    // ------------------------------------------------------------------

    fun pause() {
        if (!running || paused) return
        paused = true
        try { vdisplay?.setSurface(null) } catch (_: Exception) {}
    }

    fun resume() {
        if (!running || !paused) return
        rebaseNext = true
        try { vdisplay?.setSurface(inputSurface) } catch (_: Exception) {}
        try {
            val b = Bundle()
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            videoEnc?.setParameters(b)
        } catch (_: Exception) {}
        paused = false
    }

    private fun fail(msg: String) {
        if (failed) return
        failed = true
        handler.post { onProblem(msg) }
    }

    /** Termina y cierra el archivo. Devuelve true si el MP4 quedó con video. Llamar fuera del hilo principal. */
    fun stop(): Boolean {
        if (!running && videoEnc == null) return false
        running = false
        try { vdisplay?.release() } catch (_: Exception) {}
        vdisplay = null
        try { videoEnc?.signalEndOfInputStream() } catch (_: Exception) {}
        try { audioThread?.join(2500) } catch (_: Exception) {}
        try { drainThread?.join(3000) } catch (_: Exception) {}
        try { internalRec?.stop() } catch (_: Exception) {}
        try { micRec?.stop() } catch (_: Exception) {}
        try { internalRec?.release() } catch (_: Exception) {}
        try { micRec?.release() } catch (_: Exception) {}

        var ok = false
        synchronized(muxLock) {
            try {
                // Si el audio nunca llegó a producir datos, se guarda el video solo
                if (!muxStarted && vTrack >= 0) startMuxerNow()
                if (muxStarted) { muxer?.stop(); ok = videoSamples > 0 }
            } catch (_: Exception) {
                ok = false
            }
            try { muxer?.release() } catch (_: Exception) {}
        }
        try { videoEnc?.stop() } catch (_: Exception) {}
        try { videoEnc?.release() } catch (_: Exception) {}
        try { audioEnc?.stop() } catch (_: Exception) {}
        try { audioEnc?.release() } catch (_: Exception) {}
        try { inputSurface?.release() } catch (_: Exception) {}
        videoEnc = null; audioEnc = null; muxer = null; inputSurface = null
        return ok && !failed
    }

    /** Cancela sin guardar (error al iniciar). */
    fun abort() {
        running = false
        try { vdisplay?.release() } catch (_: Exception) {}
        try { internalRec?.release() } catch (_: Exception) {}
        try { micRec?.release() } catch (_: Exception) {}
        try { videoEnc?.release() } catch (_: Exception) {}
        try { audioEnc?.release() } catch (_: Exception) {}
        try { muxer?.release() } catch (_: Exception) {}
        try { inputSurface?.release() } catch (_: Exception) {}
        videoEnc = null; audioEnc = null; muxer = null; inputSurface = null
    }
}
