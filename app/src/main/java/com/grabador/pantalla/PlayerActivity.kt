package com.grabador.pantalla

import android.app.Activity
import android.os.Bundle
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView

/** Reproduce un video de la galería. */
class PlayerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        val uri = intent.data ?: run { finish(); return }
        val video = findViewById<VideoView>(R.id.video)
        val controller = MediaController(this)
        controller.setAnchorView(video)
        video.setMediaController(controller)
        video.setVideoURI(uri)
        video.setOnPreparedListener { video.start(); controller.show(3000) }
        video.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "No se pudo reproducir el video", Toast.LENGTH_SHORT).show()
            true
        }
    }
}
