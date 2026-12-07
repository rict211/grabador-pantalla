package com.grabador.pantalla

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Codifica la pantalla (H.264) y el audio (AAC) y los guarda en un MP4 dentro de
 * Películas/Grabador. Se usa MediaCodec + MediaMuxer en lugar de MediaRecorder porque
 * MediaRecorder no puede grabar el audio interno ni mezclar micrófono + audio interno.
 */
class ScreenRecorder(
    private val context: Context,
    private val realWidth: Int,
    private val realHeight: Int,
    private val quality: Int,
    private val audioMode: AudioMode,
    private val projection: MediaProjection,
) {
    var width = 0
        private set
    var height = 0
        private set
    lateinit var inputSurface: Surface
        private set
    @Volatile
    var isPaused = false
        private set
    /** True si se pidió audio pero no se pudo iniciar. */
    var audioFailed = false
        private set

    private lateinit var videoCodec: MediaCodec
    private var audioCodec: MediaCodec? = null
    private var micRecord: AudioRecord? = null
    private var internalRecord: AudioRecord? = null

    private lateinit var outputUri: Uri
    private lateinit var pfd: ParcelFileDescriptor
    private lateinit var muxer: MediaMuxer

    private val muxLock = Any()
    private var videoTrack = -1
    private var audioTrack = -1
    private var muxerStarted = false
    private var videoSamples = 0
    private val pending = ArrayList<Pair<Boolean, Pair<ByteBuffer, MediaCodec.BufferInfo>>>()

    private val timeLock = Any()
    private var startUs = -1L
    private var pauseStartUs = 0L
    private var pausedTotalUs = 0L
    private var recordStartUs = 0L
    private var resumeAtUs = 0L
    private var lastVideoPts = -1L
    private var lastAudioPts = -1L
    @Volatile
    private var waitKeyFrame = true

    @Volatile
    private var running = false
    private var videoThread: Thread? = null
    private var audioThread: Thread? = null

    fun prepare() {
        videoCodec = MediaCodec.createEncoderByType(MIME_VIDEO)
        val caps = videoCodec.codecInfo.getCapabilitiesForType(MIME_VIDEO).videoCapabilities
        chooseSize(caps)

        val wanted = if (quality >= 1080) 10_000_000 else 6_000_000
        val bitrate = caps.bitrateRange.clamp(wanted)
        val format = MediaFormat.createVideoFormat(MIME_VIDEO, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            // Si la pantalla no cambia, repite el último cuadro para que el video no se "congele".
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / FPS)
        }
        videoCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = videoCodec.createInputSurface()

        if (audioMode != AudioMode.NONE) {
            try {
                setupAudio()
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo iniciar el audio", e)
                releaseAudio()
            }
            audioFailed = audioCodec == null
        }
        createOutput()
    }

    /** Elige un tamaño que respete la proporción de la pantalla y que el codificador acepte. */
    private fun chooseSize(caps: MediaCodecInfo.VideoCapabilities) {
        val shortSide = min(realWidth, realHeight)
        var target = min(quality, shortSide)
        while (true) {
            val scale = target.toFloat() / shortSide
            val wa = max(caps.widthAlignment, 16)
            val ha = max(caps.heightAlignment, 16)
            val w = ((realWidth * scale).roundToInt() / wa) * wa
            val h = ((realHeight * scale).roundToInt() / ha) * ha
            if (caps.isSizeSupported(w, h) || target <= 360) {
                width = w
                height = h
                return
            }
            target -= 120
        }
    }

    @SuppressLint("MissingPermission")
    private fun setupAudio() {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = max(minBuf, CHUNK * 2) * 4

        if (audioMode == AudioMode.MIC || audioMode == AudioMode.BOTH) {
            micRecord = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufSize)
                .build()
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }
        if (audioMode == AudioMode.INTERNAL || audioMode == AudioMode.BOTH) {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            internalRecord = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufSize)
                .setAudioPlaybackCaptureConfig(config)
                .build()
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }
        if (micRecord == null && internalRecord == null) return

        val audioFormat = MediaFormat.createAudioFormat(MIME_AUDIO, SAMPLE_RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }
        audioCodec = MediaCodec.createEncoderByType(MIME_AUDIO).apply {
            configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
    }

    private fun createOutput() {
        val name = "Grabacion_" +
            SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        outputUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("No se pudo crear el archivo de video")
        pfd = resolver.openFileDescriptor(outputUri, "rw")
            ?: throw IOException("No se pudo abrir el archivo de video")
        muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    fun start() {
        synchronized(timeLock) { recordStartUs = nowUs() }
        running = true
        videoCodec.start()
        audioCodec?.start()
        micRecord?.startRecording()
        internalRecord?.startRecording()
        videoThread = thread(name = "codificador-video") { safeRun { drainVideo() } }
        if (audioCodec != null) {
            audioThread = thread(name = "codificador-audio") { safeRun { audioLoop() } }
        }
    }

    /** Tiempo grabado en milisegundos, sin contar las pausas. */
    fun elapsedMs(): Long {
        synchronized(timeLock) {
            if (recordStartUs == 0L) return 0
            val end = if (isPaused) pauseStartUs else nowUs()
            return max(0L, (end - recordStartUs - pausedTotalUs) / 1000)
        }
    }

    fun pause() {
        synchronized(timeLock) {
            if (!isPaused) {
                isPaused = true
                pauseStartUs = nowUs()
            }
        }
    }

    fun resume() {
        synchronized(timeLock) {
            if (!isPaused) return
            val now = nowUs()
            pausedTotalUs += now - pauseStartUs
            resumeAtUs = now
            waitKeyFrame = true
            isPaused = false
        }
        runCatching {
            videoCodec.setParameters(Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            })
        }
    }

    /** Termina la grabación. Devuelve la Uri del video guardado, o null si no se pudo guardar. */
    fun stop(): Uri? {
        running = false
        runCatching { videoCodec.signalEndOfInputStream() }
        runCatching { micRecord?.stop() }
        runCatching { internalRecord?.stop() }
        videoThread?.join(3000)
        audioThread?.join(3000)

        runCatching { videoCodec.stop() }
        runCatching { videoCodec.release() }
        runCatching { inputSurface.release() }
        runCatching { audioCodec?.stop() }
        releaseAudio()

        var ok = false
        synchronized(muxLock) {
            if (muxerStarted) {
                ok = try {
                    muxer.stop()
                    videoSamples > 0
                } catch (e: Exception) {
                    Log.e(TAG, "Error al cerrar el MP4", e)
                    false
                }
            }
            runCatching { muxer.release() }
        }
        runCatching { pfd.close() }

        val resolver = context.contentResolver
        return if (ok) {
            val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            resolver.update(outputUri, values, null, null)
            outputUri
        } else {
            runCatching { resolver.delete(outputUri, null, null) }
            null
        }
    }

    private fun releaseAudio() {
        runCatching { audioCodec?.release() }
        runCatching { micRecord?.release() }
        runCatching { internalRecord?.release() }
        audioCodec = null
        micRecord = null
        internalRecord = null
    }

    // ---------- Video ----------

    private fun drainVideo() {
        val info = MediaCodec.BufferInfo()
        var idleAfterStop = 0
        while (true) {
            val idx = videoCodec.dequeueOutputBuffer(info, 10_000)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    // Por si algún equipo no entrega el fin de flujo.
                    if (!running && ++idleAfterStop > 100) return
                }
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> addTrack(true, videoCodec.outputFormat)
                idx >= 0 -> {
                    val buf = videoCodec.getOutputBuffer(idx)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && buf != null) {
                        val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        val pts = adjustPts(info.presentationTimeUs, true)
                        if (pts >= 0 && (!waitKeyFrame || isKey)) {
                            waitKeyFrame = false
                            info.presentationTimeUs = pts
                            writeSample(true, buf, info)
                        }
                    }
                    videoCodec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    // ---------- Audio ----------

    private fun audioLoop() {
        val codec = audioCodec ?: return
        val micBuf = ShortArray(CHUNK)
        val intBuf = ShortArray(CHUNK)
        val mix = ShortArray(CHUNK)
        val info = MediaCodec.BufferInfo()
        var eosSent = false
        var idleAfterEos = 0

        while (true) {
            if (!eosSent) {
                if (!running) {
                    val idx = codec.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        codec.queueInputBuffer(
                            idx, 0, 0, max(lastAudioPts + 1, 0),
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        eosSent = true
                    }
                } else {
                    val n = readAudio(micBuf, intBuf, mix)
                    if (n > 0 && running) {
                        val durUs = n * 1_000_000L / SAMPLE_RATE
                        val pts = adjustPts(nowUs() - durUs, false)
                        if (pts >= 0) {
                            val idx = codec.dequeueInputBuffer(10_000)
                            if (idx >= 0) {
                                val ib = codec.getInputBuffer(idx)!!
                                ib.clear()
                                ib.order(ByteOrder.nativeOrder()).asShortBuffer().put(mix, 0, n)
                                codec.queueInputBuffer(idx, 0, n * 2, pts, 0)
                            }
                        }
                    }
                }
            }

            // Sacar lo que ya está codificado.
            while (true) {
                val o = codec.dequeueOutputBuffer(info, if (eosSent) 10_000 else 0)
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (eosSent && ++idleAfterEos > 100) return
                    break
                }
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    addTrack(false, codec.outputFormat)
                    continue
                }
                if (o < 0) continue
                val buf = codec.getOutputBuffer(o)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                if (info.size > 0 && buf != null) writeSample(false, buf, info)
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
    }

    /** Lee un bloque de audio; con las dos fuentes, las mezcla. Devuelve el número de muestras. */
    private fun readAudio(micBuf: ShortArray, intBuf: ShortArray, mix: ShortArray): Int {
        val mic = micRecord
        val internal = internalRecord
        if (mic != null && internal != null) {
            // El micrófono marca el ritmo; el audio interno se lee sin bloquear.
            val a = max(mic.read(micBuf, 0, CHUNK), 0)
            if (a == 0) return 0
            val b = max(internal.read(intBuf, 0, a, AudioRecord.READ_NON_BLOCKING), 0)
            for (i in 0 until a) {
                val s = micBuf[i].toInt() + (if (i < b) intBuf[i].toInt() else 0)
                mix[i] = s.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            return a
        }
        val record = mic ?: internal ?: return 0
        return max(record.read(mix, 0, CHUNK), 0)
    }

    // ---------- Tiempos y archivo ----------

    /** Convierte la marca de tiempo al tiempo del video, quitando las pausas. -1 = descartar. */
    private fun adjustPts(rawUs: Long, video: Boolean): Long {
        synchronized(timeLock) {
            if (isPaused || rawUs < resumeAtUs) return -1
            if (startUs < 0) startUs = rawUs
            var p = rawUs - startUs - pausedTotalUs
            if (p < 0) return -1
            val last = if (video) lastVideoPts else lastAudioPts
            if (p <= last) p = last + 1
            if (video) lastVideoPts = p else lastAudioPts = p
            return p
        }
    }

    private fun addTrack(video: Boolean, format: MediaFormat) {
        synchronized(muxLock) {
            if (muxerStarted) return
            if (video) videoTrack = muxer.addTrack(format) else audioTrack = muxer.addTrack(format)
            val audioReady = audioCodec == null || audioTrack >= 0
            if (videoTrack >= 0 && audioReady) {
                muxer.start()
                muxerStarted = true
                for ((isVideo, sample) in pending) {
                    write(isVideo, sample.first, sample.second)
                }
                pending.clear()
            }
        }
    }

    private fun writeSample(video: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(muxLock) {
            buf.position(info.offset)
            buf.limit(info.offset + info.size)
            if (!muxerStarted) {
                if (pending.size < 500) {
                    val copy = ByteBuffer.allocateDirect(info.size).put(buf)
                    copy.flip()
                    val i = MediaCodec.BufferInfo().apply {
                        set(0, info.size, info.presentationTimeUs, info.flags)
                    }
                    pending.add(video to (copy to i))
                }
                return
            }
            write(video, buf, info)
        }
    }

    private fun write(video: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        muxer.writeSampleData(if (video) videoTrack else audioTrack, buf, info)
        if (video) videoSamples++
    }

    private inline fun safeRun(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "Error en el codificador", e)
        }
    }

    private fun nowUs() = System.nanoTime() / 1000

    companion object {
        const val FOLDER = "Grabador"
        private const val TAG = "ScreenRecorder"
        private const val MIME_VIDEO = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val MIME_AUDIO = MediaFormat.MIMETYPE_AUDIO_AAC
        private const val FPS = 30
        private const val SAMPLE_RATE = 44_100
        private const val CHUNK = 1024
    }
}
