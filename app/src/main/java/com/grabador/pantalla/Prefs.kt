package com.grabador.pantalla

import android.content.Context

enum class AudioMode { MIC, INTERNAL, BOTH, NONE }

/** Ajustes del usuario guardados entre usos de la app. */
object Prefs {
    private const val FILE = "ajustes"
    private const val KEY_AUDIO = "audio"
    private const val KEY_QUALITY = "calidad"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun audioMode(ctx: Context): AudioMode =
        runCatching { AudioMode.valueOf(prefs(ctx).getString(KEY_AUDIO, AudioMode.MIC.name)!!) }
            .getOrDefault(AudioMode.MIC)

    fun setAudioMode(ctx: Context, mode: AudioMode) =
        prefs(ctx).edit().putString(KEY_AUDIO, mode.name).apply()

    /** 720 o 1080 (lado corto del video, en píxeles). */
    fun quality(ctx: Context): Int = prefs(ctx).getInt(KEY_QUALITY, 1080)

    fun setQuality(ctx: Context, quality: Int) =
        prefs(ctx).edit().putInt(KEY_QUALITY, quality).apply()
}
