package com.grabador.pantalla

import android.app.Activity
import android.app.AlertDialog
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.Size
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Lista los videos grabados por la app: reproducir, compartir o eliminar. */
class GalleryActivity : Activity() {

    private data class Video(
        val uri: Uri,
        val name: String,
        val dateSec: Long,
        val durationMs: Long,
        val size: Long,
    )

    private val videos = ArrayList<Video>()
    private val thumbs = HashMap<Uri, Bitmap?>()
    private val executor = Executors.newFixedThreadPool(2)
    private lateinit var adapter: VideoAdapter
    private lateinit var empty: TextView
    private var pendingDelete: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        empty = findViewById(R.id.empty)
        adapter = VideoAdapter()
        val list = findViewById<ListView>(R.id.list)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            startActivity(Intent(this, PlayerActivity::class.java).setData(videos[pos].uri))
        }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun load() {
        executor.execute {
            val result = ArrayList<Video>()
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATE_ADDED,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE,
            )
            val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
            val args = arrayOf("${Environment.DIRECTORY_MOVIES}/${ScreenRecorder.FOLDER}%")
            runCatching {
                contentResolver.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, selection, args,
                    "${MediaStore.Video.Media.DATE_ADDED} DESC"
                )?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        result.add(
                            Video(
                                ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id),
                                c.getString(1) ?: "Video",
                                c.getLong(2),
                                c.getLong(3),
                                c.getLong(4),
                            )
                        )
                    }
                }
            }
            runOnUiThread {
                videos.clear()
                videos.addAll(result)
                adapter.notifyDataSetChanged()
                empty.visibility = if (videos.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun share(video: Video) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("video/mp4")
            .putExtra(Intent.EXTRA_STREAM, video.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Compartir video"))
    }

    private fun confirmDelete(video: Video) {
        AlertDialog.Builder(this)
            .setTitle("¿Eliminar video?")
            .setMessage(video.name)
            .setPositiveButton("Eliminar") { _, _ -> delete(video.uri) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun delete(uri: Uri) {
        try {
            contentResolver.delete(uri, null, null)
            thumbs.remove(uri)
            load()
        } catch (e: SecurityException) {
            // El video lo creó una instalación anterior de la app: Android pide confirmación.
            pendingDelete = uri
            val sender = when {
                Build.VERSION.SDK_INT >= 30 ->
                    MediaStore.createDeleteRequest(contentResolver, listOf(uri)).intentSender
                e is RecoverableSecurityException -> e.userAction.actionIntent.intentSender
                else -> null
            }
            if (sender != null) {
                startIntentSenderForResult(sender, REQ_DELETE, null, 0, 0, 0)
            } else {
                Toast.makeText(this, "No se pudo eliminar", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_DELETE && resultCode == RESULT_OK) {
            val uri = pendingDelete
            pendingDelete = null
            // En Android 10 hay que volver a intentar tras la confirmación.
            if (uri != null && Build.VERSION.SDK_INT < 30) runCatching { contentResolver.delete(uri, null, null) }
            load()
        }
    }

    private inner class VideoAdapter : BaseAdapter() {
        override fun getCount() = videos.size
        override fun getItem(position: Int) = videos[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.item_video, parent, false)
            val video = videos[position]
            view.findViewById<TextView>(R.id.title).text = video.name
            val date = DateUtils.formatDateTime(
                this@GalleryActivity, video.dateSec * 1000,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
            )
            val duration = DateUtils.formatElapsedTime(video.durationMs / 1000)
            val size = Formatter.formatShortFileSize(this@GalleryActivity, video.size)
            view.findViewById<TextView>(R.id.info).text = "$date · $duration · $size"
            view.findViewById<ImageButton>(R.id.btn_share).setOnClickListener { share(video) }
            view.findViewById<ImageButton>(R.id.btn_delete).setOnClickListener { confirmDelete(video) }

            val thumb = view.findViewById<ImageView>(R.id.thumb)
            thumb.tag = video.uri
            if (thumbs.containsKey(video.uri)) {
                thumb.setImageBitmap(thumbs[video.uri])
            } else {
                thumb.setImageDrawable(null)
                executor.execute {
                    val bmp = runCatching {
                        contentResolver.loadThumbnail(video.uri, Size(320, 480), null)
                    }.getOrNull()
                    runOnUiThread {
                        thumbs[video.uri] = bmp
                        if (thumb.tag == video.uri) thumb.setImageBitmap(bmp)
                    }
                }
            }
            return view
        }
    }

    companion object {
        private const val REQ_DELETE = 10
    }
}
