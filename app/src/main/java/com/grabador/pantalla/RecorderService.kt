package com.grabador.pantalla

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.widget.Toast

/** Servicio en primer plano que mantiene viva la grabación y muestra el botón flotante. */
class RecorderService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var recorder: ScreenRecorder? = null
    private var overlay: OverlayController? = null
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (!isRunning && recorder == null) startRecording(intent)
            ACTION_STOP -> stopRecording()
            ACTION_TOGGLE_PAUSE -> togglePause()
        }
        return START_NOT_STICKY
    }

    private fun startRecording(intent: Intent) {
        createChannels()

        var audioMode = Prefs.audioMode(this)
        if (audioMode != AudioMode.NONE &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            audioMode = AudioMode.NONE
        }

        // Android 14 exige estar en primer plano antes de pedir la proyección.
        val baseType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        try {
            val type = if (audioMode != AudioMode.NONE) {
                baseType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else baseType
            startForeground(NOTIF_ID, buildNotification(false), type)
        } catch (e: Exception) {
            Log.w(TAG, "Sin tipo micrófono, se intenta solo pantalla", e)
            try {
                startForeground(NOTIF_ID, buildNotification(false), baseType)
            } catch (e2: Exception) {
                fail("No se pudo iniciar la grabación")
                return
            }
        }

        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null) {
            fail("Falta el permiso de captura de pantalla")
            return
        }

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = runCatching { mpm.getMediaProjection(code, data) }.getOrNull()
        if (mp == null) {
            fail("No se pudo acceder a la pantalla")
            return
        }
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                handler.post { stopRecording() }
            }
        }, handler)

        val (realW, realH, dpi) = screenSize()
        try {
            val rec = ScreenRecorder(this, realW, realH, Prefs.quality(this), audioMode, mp)
            rec.prepare()
            virtualDisplay = mp.createVirtualDisplay(
                "Grabador", rec.width, rec.height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                rec.inputSurface, null, null
            )
            rec.start()
            recorder = rec
            if (rec.audioFailed) {
                Toast.makeText(this, "No se pudo grabar el audio; se grabará solo video", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error al iniciar", e)
            fail("No se pudo iniciar la grabación: ${e.message}")
            return
        }

        isRunning = true
        current = this
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(false))
        overlay = OverlayController(
            this,
            onPauseToggle = { togglePause() },
            onStop = { stopRecording() },
            elapsedMs = { recorder?.elapsedMs() ?: 0L }
        ).also {
            try {
                it.show()
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo mostrar el botón flotante", e)
                Toast.makeText(this, "Sin permiso para el botón flotante. Detén desde la notificación.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun togglePause() {
        val rec = recorder ?: return
        if (rec.isPaused) rec.resume() else rec.pause()
        overlay?.setPaused(rec.isPaused)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, buildNotification(rec.isPaused))
    }

    private fun stopRecording() {
        if (stopping) return
        stopping = true
        isRunning = false
        current = null
        overlay?.hide()
        overlay = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        val rec = recorder
        recorder = null

        Thread {
            val uri = runCatching { rec?.stop() }.getOrNull()
            handler.post {
                runCatching { projection?.stop() }
                projection = null
                if (uri != null) {
                    Toast.makeText(this, "Video guardado en Películas/Grabador", Toast.LENGTH_LONG).show()
                    showSavedNotification()
                } else if (rec != null) {
                    Toast.makeText(this, "No se pudo guardar el video", Toast.LENGTH_LONG).show()
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.start()
    }

    private fun fail(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        isRunning = false
        runCatching { virtualDisplay?.release() }
        runCatching { projection?.stop() }
        projection = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (recorder != null) {
            overlay?.hide()
            runCatching { virtualDisplay?.release() }
            runCatching { recorder?.stop() }
            runCatching { projection?.stop() }
        }
        isRunning = false
        current = null
        super.onDestroy()
    }

    private fun screenSize(): Triple<Int, Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        val dpi = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Triple(b.width(), b.height(), dpi)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels, dm.heightPixels, dpi)
        }
    }

    // ---------- Notificaciones ----------

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_REC, "Grabación en curso", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, "Videos guardados", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun servicePending(action: String, req: Int) = PendingIntent.getService(
        this, req,
        Intent(this, RecorderService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotification(paused: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val elapsed = recorder?.elapsedMs() ?: 0L
        val builder = Notification.Builder(this, CHANNEL_REC)
            .setSmallIcon(R.drawable.ic_videocam)
        if (paused) {
            builder.setContentTitle("Grabación en pausa · ${OverlayController.formatTime(elapsed)}")
                .setShowWhen(false)
        } else {
            // El cronómetro de la notificación cuenta el tiempo de grabación.
            builder.setContentTitle("Grabando la pantalla")
                .setUsesChronometer(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis() - elapsed)
        }
        return builder
            .setContentText("Usa la bola flotante o estos botones")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, if (paused) R.drawable.ic_play else R.drawable.ic_pause),
                    if (paused) "Continuar" else "Pausar",
                    servicePending(ACTION_TOGGLE_PAUSE, 1)
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stop),
                    "Detener",
                    servicePending(ACTION_STOP, 2)
                ).build()
            )
            .build()
    }

    private fun showSavedNotification() {
        val open = PendingIntent.getActivity(
            this, 3, Intent(this, GalleryActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_videocam)
            .setContentTitle("Video guardado")
            .setContentText("Toca para ver tus grabaciones")
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_DONE, n) }
    }

    companion object {
        private const val TAG = "RecorderService"
        const val ACTION_START = "com.grabador.pantalla.START"
        const val ACTION_STOP = "com.grabador.pantalla.STOP"
        const val ACTION_TOGGLE_PAUSE = "com.grabador.pantalla.PAUSE"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val CHANNEL_REC = "grabacion"
        private const val CHANNEL_DONE = "guardados"
        private const val NOTIF_ID = 1
        private const val NOTIF_DONE = 2

        @Volatile
        var isRunning = false
            private set

        @Volatile
        private var current: RecorderService? = null

        /** Tiempo grabado hasta ahora (0 si no se está grabando). */
        fun elapsedMs(): Long = current?.recorder?.elapsedMs() ?: 0L

        fun isPaused(): Boolean = current?.recorder?.isPaused == true

        fun start(ctx: Context, resultCode: Int, data: Intent) {
            val i = Intent(ctx, RecorderService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)
            ctx.startForegroundService(i)
        }
    }
}
