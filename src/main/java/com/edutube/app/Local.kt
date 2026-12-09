package com.edutube.app

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.io.File

/** إدارة الدروس المحفوظة (ملفات فيديو وصوت مستوردة من الهاتف) في مجلد واحد داخل التطبيق. */
object LocalLessons {
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "amr")

    fun dir(ctx: Context): File = File(ctx.filesDir, "lessons").apply { mkdirs() }

    /** ينسخ الملف إلى التطبيق ويصنع صورة مصغّرة. يُستدعى في الخلفية. */
    fun import(ctx: Context, uri: Uri, stage: String, subject: String, customName: String): LocalLesson {
        val cr = ctx.contentResolver
        var fileName = "درس"
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { fileName = it }
        }
        val ext = fileName.substringAfterLast('.', "mp4").lowercase().take(5)
        val id = System.currentTimeMillis() * 10 + (0..9).random()
        val out = File(dir(ctx), "$id.$ext")
        val input = cr.openInputStream(uri) ?: throw IllegalStateException("لا يمكن قراءة الملف")
        input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }

        val mime = cr.getType(uri) ?: ""
        val audio = mime.startsWith("audio/") || ext in AUDIO_EXT
        var duration = 0
        var thumbPath = ""
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(out.absolutePath)
            duration = ((r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000).toInt()
            if (!audio) {
                val frame = r.getFrameAtTime(2_000_000L) ?: r.frameAtTime
                if (frame != null) {
                    val w = 480
                    val h = (frame.height.toFloat() * w / frame.width).toInt().coerceAtLeast(1)
                    val small = Bitmap.createScaledBitmap(frame, w, h, true)
                    val tf = File(dir(ctx), "$id.jpg")
                    tf.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                    thumbPath = tf.absolutePath
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { r.release() }
        }
        val name = customName.ifBlank { fileName.substringBeforeLast('.') }
        return LocalLesson(id, name, stage.trim(), subject.trim(), out.absolutePath, thumbPath, out.length(), duration, audio)
    }

    fun delete(l: LocalLesson) {
        File(l.path).delete()
        if (l.thumb.isNotEmpty()) File(l.thumb).delete()
    }

    fun clearAll(ctx: Context) {
        dir(ctx).deleteRecursively()
        Store(ctx).saveLocalLessons(emptyList())
    }

    fun totalSize(ctx: Context): Long = dir(ctx).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun open(activity: AppCompatActivity, l: LocalLesson) {
        if (!File(l.path).exists()) {
            activity.toast("الملف غير موجود، ربما مُسح")
            return
        }
        activity.startActivity(
            Intent(activity, MediaActivity::class.java)
                .putExtra("type", "video")
                .putExtra("path", l.path)
                .putExtra("watch_id", l.watchId)
                .putExtra("watch_title", l.name)
        )
    }
}

class LocalAdapter(private val onClick: (LocalLesson) -> Unit) : RecyclerView.Adapter<LocalAdapter.VH>() {
    private var items: List<LocalLesson> = emptyList()
    private var counts: Map<String, Int> = emptyMap()

    class VH(v: View) : RecyclerView.ViewHolder(v)

    fun submit(list: List<LocalLesson>, counts: Map<String, Int>) {
        items = list
        this.counts = counts
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val l = items[position]
        val v = h.itemView
        val thumb = v.findViewById<ImageView>(R.id.thumb)
        thumb.clipToOutline = true
        if (l.thumb.isNotEmpty() && File(l.thumb).exists()) thumb.load(File(l.thumb)) else thumb.setImageDrawable(null)
        v.findViewById<TextView>(R.id.title).text = (if (l.audio) "🎧 " else "") + l.name
        val meta = listOf(l.subject, fmtDuration(l.duration), readableSize(l.size)).filter { it.isNotBlank() && it != "0:00" }
        v.findViewById<TextView>(R.id.meta).apply {
            text = meta.joinToString(" · ")
            visibility = View.VISIBLE
        }
        v.findViewById<TextView>(R.id.watched).text = viewsText(counts[l.watchId] ?: 0)
        v.setOnClickListener { onClick(l) }
    }
}

/** تبويب «محفوظ»: دروس تعمل دون إنترنت. */
class LocalPane(private val activity: AppCompatActivity, root: View) {
    private val store = Store(activity)
    private val chipsScroll: View = root.findViewById(R.id.localSubjectScroll)
    private val chips: ChipGroup = root.findViewById(R.id.localSubjectChips)
    private val empty: TextView = root.findViewById(R.id.localEmpty)
    private val adapter = LocalAdapter { LocalLessons.open(activity, it) }
    var subject = ""

    init {
        root.findViewById<RecyclerView>(R.id.localList).apply {
            layoutManager = LinearLayoutManager(activity)
            adapter = this@LocalPane.adapter
        }
    }

    fun refresh(stage: String) {
        val all = store.localLessons()
        val inStage = if (stage.isEmpty()) all else all.filter { it.stage.isBlank() || it.stage == stage }
        val subjects = inStage.map { it.subject.trim() }.filter { it.isNotEmpty() }.distinctBy { normSubject(it) }
        if (subject.isNotEmpty() && subjects.none { normSubject(it) == normSubject(subject) }) subject = ""
        val shown = if (subject.isEmpty()) {
            inStage.sortedWith(compareBy<LocalLesson>({ it.subject.isBlank() }, { normSubject(it.subject) }, { it.name }))
        } else {
            inStage.filter { normSubject(it.subject) == normSubject(subject) }.sortedBy { it.name }
        }

        chips.removeAllViews()
        chipsScroll.visibility = if (subjects.isEmpty()) View.GONE else View.VISIBLE
        (listOf("") + subjects).forEach { s ->
            chips.addView(Chip(activity).apply {
                id = View.generateViewId()
                text = if (s.isEmpty()) "الكل" else s
                isCheckable = true
                isChecked = if (s.isEmpty()) subject.isEmpty() else subject.isNotEmpty() && normSubject(s) == normSubject(subject)
                if (s.isNotEmpty()) {
                    val (fg, _) = subjectColors(s)
                    setTextColor(fg)
                }
                setOnClickListener {
                    subject = s
                    refresh(stage)
                }
            })
        }

        adapter.submit(shown, store.watchCounts())
        empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
    }
}
