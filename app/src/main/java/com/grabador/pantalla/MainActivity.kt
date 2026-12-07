package com.grabador.pantalla

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var btnStart: Button
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnStart = findViewById(R.id.btn_start)
        status = findViewById(R.id.status)

        val audioGroup = findViewById<RadioGroup>(R.id.audio_group)
        audioGroup.check(
            when (Prefs.audioMode(this)) {
                AudioMode.MIC -> R.id.audio_mic
                AudioMode.INTERNAL -> R.id.audio_internal
                AudioMode.BOTH -> R.id.audio_both
                AudioMode.NONE -> R.id.audio_none
            }
        )
        audioGroup.setOnCheckedChangeListener { _, id ->
            val mode = when (id) {
                R.id.audio_internal -> AudioMode.INTERNAL
                R.id.audio_both -> AudioMode.BOTH
                R.id.audio_none -> AudioMode.NONE
                else -> AudioMode.MIC
            }
            Prefs.setAudioMode(this, mode)
        }

        val qualityGroup = findViewById<RadioGroup>(R.id.quality_group)
        qualityGroup.check(if (Prefs.quality(this) >= 1080) R.id.quality_1080 else R.id.quality_720)
        qualityGroup.setOnCheckedChangeListener { _, id ->
            Prefs.setQuality(this, if (id == R.id.quality_1080) 1080 else 720)
        }

        btnStart.setOnClickListener {
            if (RecorderService.isRunning) {
                startService(
                    Intent(this, RecorderService::class.java).setAction(RecorderService.ACTION_STOP)
                )
                btnStart.postDelayed({ updateUi() }, 600)
            } else {
                startFlow()
            }
        }
        findViewById<Button>(R.id.btn_gallery).setOnClickListener {
            startActivity(Intent(this, GalleryActivity::class.java))
        }
    }

    // Refresca el tiempo solo mientras hay una grabación y esta pantalla está al frente.
    private val ticker = object : Runnable {
        override fun run() {
            updateUi()
            if (RecorderService.isRunning) btnStart.postDelayed(this, 1000)
        }
    }

    override fun onResume() {
        super.onResume()
        btnStart.removeCallbacks(ticker)
        ticker.run()
    }

    override fun onPause() {
        btnStart.removeCallbacks(ticker)
        super.onPause()
    }

    private fun updateUi() {
        val running = RecorderService.isRunning
        val label = getString(if (running) R.string.stop_recording else R.string.start_recording)
        if (btnStart.text.toString() != label) btnStart.text = label
        val visibility = if (running) View.VISIBLE else View.GONE
        if (status.visibility != visibility) status.visibility = visibility
        if (running) {
            val time = OverlayController.formatTime(RecorderService.elapsedMs())
            val text = if (RecorderService.isPaused()) "⏸ En pausa · $time" else "● Grabando · $time"
            if (status.text.toString() != text) status.text = text
        }
    }

    /** Pide, en orden, los permisos necesarios y luego la captura de pantalla. */
    private fun startFlow() {
        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("Permiso necesario")
                .setMessage(
                    "Para mostrar el botón flotante y la capa de dibujo, activa " +
                        "\"Mostrar sobre otras apps\" para Grabador de Pantalla."
                )
                .setPositiveButton("Abrir ajustes") { _, _ ->
                    startActivityForResult(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        ),
                        REQ_OVERLAY
                    )
                }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }

        val needed = mutableListOf<String>()
        if (Prefs.audioMode(this) != AudioMode.NONE &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 && !askedNotifications &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
            askedNotifications = true
        }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), REQ_PERMS)
            return
        }
        requestCapture()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        val audioIdx = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
        if (audioIdx >= 0 && grantResults.getOrNull(audioIdx) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Sin permiso de micrófono se grabará sin audio", Toast.LENGTH_LONG).show()
        }
        requestCapture()
    }

    private fun requestCapture() {
        btnStart.removeCallbacks(ticker)
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_OVERLAY -> if (Settings.canDrawOverlays(this)) startFlow()
            REQ_CAPTURE -> {
                if (resultCode == RESULT_OK && data != null) {
                    RecorderService.start(this, resultCode, data)
                    moveTaskToBack(true)
                } else {
                    Toast.makeText(this, "Grabación cancelada", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    companion object {
        private const val REQ_PERMS = 1
        private const val REQ_CAPTURE = 2
        private const val REQ_OVERLAY = 3
        private var askedNotifications = false
    }
}
