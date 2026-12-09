package com.edutube.app

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// ======================= النموذج =======================

data class Note(
    val id: Long,
    val type: String,
    val title: String,
    val subject: String,
    val date: Long,
    val text: String,
    val score: Double?,
    val maxScore: Double?,
    val images: List<String>
) {
    /** النسبة المئوية لنتيجة الاختبار، أو null. */
    val percent: Int?
        get() {
            val s = score ?: return null
            val m = maxScore ?: return null
            if (m <= 0) return null
            return Math.round(s * 100 / m).toInt()
        }
}

/** أنواع المذكرات: (المعرّف، الاسم، الرمز). */
val NOTE_TYPES = listOf(
    Triple("grade", "نتيجة اختبار", "📊"),
    Triple("lesson", "ملاحظة درس", "📝"),
    Triple("paper", "ورقة اختبار", "📄"),
    Triple("docs", "أوراق مهمة", "🗂️"),
    Triple("general", "عام", "📌")
)

fun noteTypeLabel(id: String): String = NOTE_TYPES.firstOrNull { it.first == id }?.let { it.third + " " + it.second } ?: "📌 عام"

fun percentColor(p: Int): Int = when {
    p >= 85 -> Color.parseColor("#14633F")
    p >= 65 -> Color.parseColor("#B45309")
    else -> Color.parseColor("#B42318")
}

fun fmtNumber(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else d.toString()

fun Store.notes(): List<Note> {
    val a = runCatching { JSONArray(raw("notes") ?: "[]") }.getOrElse { JSONArray() }
    val out = mutableListOf<Note>()
    for (i in 0 until a.length()) {
        val o = a.optJSONObject(i) ?: continue
        val imgs = mutableListOf<String>()
        val ia = o.optJSONArray("images") ?: JSONArray()
        for (j in 0 until ia.length()) imgs.add(ia.optString(j))
        out.add(
            Note(
                o.optLong("id"), o.optString("type", "general"), o.optString("title"), o.optString("subject"),
                o.optLong("date"), o.optString("text"),
                if (o.has("score")) o.optDouble("score") else null,
                if (o.has("max")) o.optDouble("max") else null,
                imgs
            )
        )
    }
    return out.sortedByDescending { it.date }
}

fun Store.saveNotes(list: List<Note>) {
    val a = JSONArray()
    list.forEach { n ->
        val o = JSONObject().put("id", n.id).put("type", n.type).put("title", n.title).put("subject", n.subject)
            .put("date", n.date).put("text", n.text).put("images", JSONArray(n.images))
        n.score?.let { o.put("score", it) }
        n.maxScore?.let { o.put("max", it) }
        a.put(o)
    }
    putRaw("notes", a.toString())
}

fun Store.dismissedGradePrompts(): Set<String> = (raw("grade_prompts_done") ?: "").split(",").filter { it.isNotBlank() }.toSet()

fun Store.dismissGradePrompt(examId: Long) {
    putRaw("grade_prompts_done", (dismissedGradePrompts() + examId.toString()).joinToString(","))
}

/** امتحان انتهى ولم تُسجَّل درجته بعد. */
fun Store.pendingGradeExam(): Exam? {
    val done = dismissedGradePrompts()
    val grades = notes().filter { it.type == "grade" }
    return recentPastExams().sortedByDescending { it.at }.firstOrNull { e ->
        e.id.toString() !in done && grades.none { g ->
            normSubject(g.subject) == normSubject(e.subject) && g.date >= e.at - DAY_MS
        }
    }
}

// ======================= الصور والنسخ الاحتياطي =======================

object NoteFiles {
    fun dir(ctx: Context): File = File(ctx.filesDir, "notes").apply { mkdirs() }

    /** ينسخ صورة إلى مجلد المذكرات بعد تصغيرها (أقصى ضلع 1800 بكسل). */
    fun saveImage(ctx: Context, uri: Uri, noteId: Long): String? {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        var sample = 1
        while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
        val bmp = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val out = File(dir(ctx), "${noteId}_${System.currentTimeMillis()}.jpg")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return out.absolutePath
    }

    fun deleteImages(paths: List<String>) = paths.forEach { File(it).delete() }

    fun clearAll(ctx: Context) {
        dir(ctx).deleteRecursively()
        Store(ctx).saveNotes(emptyList())
    }

    fun totalSize(ctx: Context): Long = dir(ctx).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** نسخة احتياطية: ملف ZIP فيه المذكرات وصورها. */
    fun backup(ctx: Context, target: Uri) {
        val notes = Store(ctx).notes()
        ctx.contentResolver.openOutputStream(target)?.use { os ->
            ZipOutputStream(os).use { zip ->
                val a = JSONArray()
                notes.forEach { n ->
                    val o = JSONObject().put("id", n.id).put("type", n.type).put("title", n.title)
                        .put("subject", n.subject).put("date", n.date).put("text", n.text)
                        .put("images", JSONArray(n.images.map { File(it).name }))
                    n.score?.let { o.put("score", it) }
                    n.maxScore?.let { o.put("max", it) }
                    a.put(o)
                }
                zip.putNextEntry(ZipEntry("notes.json"))
                zip.write(a.toString().toByteArray())
                zip.closeEntry()
                notes.flatMap { it.images }.map { File(it) }.filter { it.exists() }.forEach { f ->
                    zip.putNextEntry(ZipEntry("images/" + f.name))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } ?: throw IllegalStateException("لا يمكن الكتابة")
    }

    /** استعادة من نسخة احتياطية (تُدمج مع المذكرات الحالية). يعيد عدد المذكرات المستعادة. */
    fun restore(ctx: Context, source: Uri): Int {
        val d = dir(ctx)
        var json = "[]"
        ctx.contentResolver.openInputStream(source)?.use { ins ->
            ZipInputStream(ins).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    if (e.name == "notes.json") {
                        json = zip.readBytes().toString(Charsets.UTF_8)
                    } else if (e.name.startsWith("images/") && !e.isDirectory) {
                        val name = File(e.name).name
                        if (!name.contains("..")) File(d, name).outputStream().use { zip.copyTo(it) }
                    }
                    e = zip.nextEntry
                }
            }
        } ?: throw IllegalStateException("لا يمكن القراءة")
        val a = JSONArray(json)
        val store = Store(ctx)
        val current = store.notes().associateBy { it.id }.toMutableMap()
        var count = 0
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val imgs = mutableListOf<String>()
            val ia = o.optJSONArray("images") ?: JSONArray()
            for (j in 0 until ia.length()) imgs.add(File(d, File(ia.optString(j)).name).absolutePath)
            val n = Note(
                o.optLong("id"), o.optString("type", "general"), o.optString("title"), o.optString("subject"),
                o.optLong("date"), o.optString("text"),
                if (o.has("score")) o.optDouble("score") else null,
                if (o.has("max")) o.optDouble("max") else null,
                imgs
            )
            current[n.id] = n
            count++
        }
        store.saveNotes(current.values.toList())
        return count
    }
}

// ======================= القائمة =======================

class NoteAdapter(private val onClick: (Note) -> Unit) : RecyclerView.Adapter<NoteAdapter.VH>() {
    private var items: List<Note> = emptyList()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val badge: TextView = v.findViewById(R.id.noteBadge)
        val thumb: ImageView = v.findViewById(R.id.noteThumb)
        val title: TextView = v.findViewById(R.id.noteTitle)
        val meta: TextView = v.findViewById(R.id.noteMeta)
        val side: TextView = v.findViewById(R.id.noteSide)
    }

    fun submit(list: List<Note>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_note, parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val n = items[position]
        val ctx = h.itemView.context
        val img = n.images.firstOrNull { File(it).exists() }
        if (img != null) {
            h.thumb.visibility = View.VISIBLE
            h.badge.visibility = View.GONE
            h.thumb.clipToOutline = true
            h.thumb.load(File(img))
        } else {
            h.thumb.visibility = View.GONE
            h.badge.visibility = View.VISIBLE
            val (fg, bg) = if (n.subject.isNotBlank()) subjectColors(n.subject)
            else ContextCompat.getColor(ctx, R.color.primary_dark) to ContextCompat.getColor(ctx, R.color.primary_soft)
            h.badge.backgroundTintList = ColorStateList.valueOf(bg)
            h.badge.setTextColor(fg)
            h.badge.text = if (n.type == "grade" && n.score != null && n.maxScore != null) {
                fmtNumber(n.score) + "\n" + fmtNumber(n.maxScore)
            } else NOTE_TYPES.firstOrNull { it.first == n.type }?.third ?: "📌"
        }
        h.title.text = n.title
        val parts = mutableListOf<String>()
        if (n.subject.isNotBlank()) parts.add(n.subject)
        parts.add(shortDate((n.date / 1000).toInt()))
        if (n.images.size > 1) parts.add("${n.images.size} صور")
        h.meta.text = parts.joinToString(" · ")
        val p = n.percent
        if (n.type == "grade" && p != null) {
            h.side.visibility = View.VISIBLE
            h.side.text = "$p%"
            h.side.setTextColor(percentColor(p))
        } else {
            h.side.visibility = View.GONE
        }
        h.itemView.setOnClickListener { onClick(n) }
    }
}

/** قسم «مذكرات» في الشاشة الرئيسية. */
class NotesPane(private val activity: AppCompatActivity, root: View) {
    private val store = Store(activity)
    private val chips: ChipGroup = root.findViewById(R.id.noteTypeChips)
    private val search: EditText = root.findViewById(R.id.noteSearch)
    private val banner: View = root.findViewById(R.id.gradeBanner)
    private val bannerText: TextView = root.findViewById(R.id.gradeBannerText)
    private val avgTitle: View = root.findViewById(R.id.avgTitle)
    private val avgBox: LinearLayout = root.findViewById(R.id.avgBox)
    private val avgScroll: View = root.findViewById(R.id.avgScroll)
    private val empty: View = root.findViewById(R.id.notesEmpty)
    private val adapter = NoteAdapter { openNote(it.id) }
    private var type = "all"

    init {
        root.findViewById<RecyclerView>(R.id.notesList).apply {
            layoutManager = LinearLayoutManager(activity)
            adapter = this@NotesPane.adapter
            isNestedScrollingEnabled = false
        }
        root.findViewById<View>(R.id.fabAddNote).setOnClickListener { newNote() }
        search.doAfterTextChanged { renderList() }
    }

    private fun openNote(id: Long) {
        activity.startActivity(Intent(activity, NoteEditActivity::class.java).putExtra("note_id", id))
    }

    private fun newNote(type: String = "", subject: String = "", date: Long = 0L, examId: Long = 0L) {
        activity.startActivity(
            Intent(activity, NoteEditActivity::class.java)
                .putExtra("type", type).putExtra("subject", subject)
                .putExtra("date", date).putExtra("exam_id", examId)
        )
    }

    fun refresh() {
        // شرائح الأنواع
        chips.removeAllViews()
        (listOf(Triple("all", "الكل", "")) + NOTE_TYPES).forEach { (id, label, icon) ->
            chips.addView(Chip(activity).apply {
                this.id = View.generateViewId()
                text = if (icon.isEmpty()) label else "$icon $label"
                isCheckable = true
                isChecked = id == type
                setOnClickListener {
                    type = id
                    refresh()
                }
            })
        }

        // تنبيه تسجيل الدرجة
        val pending = store.pendingGradeExam()
        if (pending != null) {
            banner.visibility = View.VISIBLE
            bannerText.text = "انتهى امتحان ${pending.subject} ${daysAgoText(pending.at)}. سجّل درجتك ليُحسب معدلك."
            banner.findViewById<View>(R.id.gradeBannerGo).setOnClickListener {
                newNote("grade", pending.subject, pending.at, pending.id)
            }
            banner.findViewById<View>(R.id.gradeBannerClose).setOnClickListener {
                store.dismissGradePrompt(pending.id)
                refresh()
            }
        } else {
            banner.visibility = View.GONE
        }

        renderAverages()
        renderList()
    }

    private fun daysAgoText(at: Long): String = when (val d = -daysUntil(at)) {
        0 -> "اليوم"
        1 -> "أمس"
        2 -> "قبل يومين"
        else -> "قبل $d أيام"
    }

    /** معدل كل مادة من نتائج الاختبارات، مع اتجاه آخر نتيجة. */
    private fun renderAverages() {
        avgBox.removeAllViews()
        val grades = store.notes().filter { it.type == "grade" && it.percent != null && it.subject.isNotBlank() }
        val bySubject = grades.groupBy { normSubject(it.subject) }
        avgTitle.visibility = if (bySubject.isEmpty()) View.GONE else View.VISIBLE
        avgScroll.visibility = avgTitle.visibility
        val d = activity.resources.displayMetrics.density
        bySubject.values.sortedByDescending { it.size }.forEach { list ->
            val sorted = list.sortedBy { it.date }
            val pcts = sorted.mapNotNull { it.percent }
            val avg = pcts.average().toInt()
            val last = pcts.last()
            val prev = pcts.dropLast(1)
            val trend = if (prev.isEmpty()) "" else {
                val pa = prev.average()
                when {
                    last > pa + 2 -> " ↑"
                    last < pa - 2 -> " ↓"
                    else -> ""
                }
            }
            val subject = sorted.last().subject
            val (fg, _) = subjectColors(subject)
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
                minimumWidth = (104 * d).toInt()
            }
            card.addView(TextView(activity).apply {
                text = subject
                setTextColor(fg)
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            card.addView(TextView(activity).apply {
                text = "$avg%"
                setTextColor(percentColor(avg))
                textSize = 22f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            card.addView(TextView(activity).apply {
                text = "${pcts.size} اختبار$trend"
                setTextColor(ContextCompat.getColor(activity, R.color.muted))
                textSize = 11f
            })
            avgBox.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (8 * d).toInt()
            })
        }
    }

    private fun renderList() {
        val q = search.text.toString().trim()
        val all = store.notes()
        val list = all.filter { n ->
            (type == "all" || n.type == type) &&
                (q.isEmpty() || n.title.contains(q, true) || n.text.contains(q, true) || n.subject.contains(q, true))
        }
        adapter.submit(list)
        empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }
}
