package com.edutube.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.dialog.MaterialAlertDialogBuilder

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun openPlayer(ctx: Context, video: Video, sourceKey: String) {
    ctx.startActivity(
        Intent(ctx, PlayerActivity::class.java)
            .putExtra("video_id", video.id)
            .putExtra("video_title", video.title)
            .putExtra("source_key", sourceKey)
    )
}

fun openSource(ctx: Context, s: Source) {
    if (s.type == SourceType.VIDEO) {
        openPlayer(ctx, Video(s.id, s.display), s.key)
    } else {
        ctx.startActivity(Intent(ctx, VideosActivity::class.java).putExtra("source_key", s.key))
    }
}

private val PALETTE = listOf(
    "#E6E9FB" to "#2A379A",
    "#E3F4EC" to "#14633F",
    "#FDEFD9" to "#8A4B08",
    "#FBE4EC" to "#8E1C47",
    "#E4F1FB" to "#0B5588",
    "#EFE7FB" to "#5B2A9A"
)

/** يملأ بطاقة فيديو (تُستخدم في القوائم وفي «أكمل من حيث توقفت»). */
fun bindVideoRow(view: View, v: Video, count: Int) {
    val thumb = view.findViewById<ImageView>(R.id.thumb)
    thumb.clipToOutline = true
    thumb.load(v.thumb) {
        crossfade(true)
        placeholder(R.drawable.bg_thumb)
        error(R.drawable.bg_thumb)
    }
    view.findViewById<TextView>(R.id.title).text = v.title
    val meta = view.findViewById<TextView>(R.id.meta)
    val date = v.published.take(10)
    meta.text = date
    meta.visibility = if (date.isEmpty()) View.GONE else View.VISIBLE
    view.findViewById<TextView>(R.id.watched).text = viewsText(count)
}

class VideoAdapter(private val onClick: (Video) -> Unit) : RecyclerView.Adapter<VideoAdapter.VH>() {
    private var items: List<Video> = emptyList()

    /** ضغطة مطوّلة (تُستخدم لتغيير اسم الدرس بواسطة المشرف). */
    var onLongClick: ((Video) -> Unit)? = null
    private var counts: Map<String, Int> = emptyMap()

    class VH(v: View) : RecyclerView.ViewHolder(v)

    fun submit(list: List<Video>, counts: Map<String, Int>) {
        items = list
        this.counts = counts
        notifyDataSetChanged()
    }

    fun updateCounts(counts: Map<String, Int>) {
        this.counts = counts
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val v = items[position]
        bindVideoRow(h.itemView, v, counts[v.id] ?: 0)
        h.itemView.setOnClickListener { onClick(v) }
        val lc = onLongClick
        if (lc != null) h.itemView.setOnLongClickListener { lc(v); true } else h.itemView.setOnLongClickListener(null)
    }
}

class SourceAdapter(private val onClick: (Source) -> Unit) : RecyclerView.Adapter<SourceAdapter.VH>() {
    private var items: List<Source> = emptyList()
    private var subs: Map<String, String> = emptyMap()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.name)
        val sub: TextView = v.findViewById(R.id.sub)
        val subjectLabel: TextView = v.findViewById(R.id.subjectLabel)
    }

    fun submit(list: List<Source>, subs: Map<String, String>) {
        items = list
        this.subs = subs
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_source, parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val s = items[position]
        h.name.text = s.display
        if (s.subject.isBlank()) {
            h.subjectLabel.visibility = View.GONE
        } else {
            val (fg, bg) = subjectColors(s.subject)
            h.subjectLabel.visibility = View.VISIBLE
            h.subjectLabel.text = s.subject
            h.subjectLabel.setTextColor(fg)
            h.subjectLabel.backgroundTintList = ColorStateList.valueOf(bg)
        }
        h.sub.text = subs[s.key] ?: s.type.label
        h.itemView.setOnClickListener { onClick(s) }
    }
}

class AdminSourceAdapter(
    private val onEdit: (Source) -> Unit,
    private val onDelete: (Source) -> Unit
) : RecyclerView.Adapter<AdminSourceAdapter.VH>() {
    private var items: List<Source> = emptyList()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tag: TextView = v.findViewById(R.id.tag)
        val name: TextView = v.findViewById(R.id.name)
        val del: ImageButton = v.findViewById(R.id.btnDelete)
        val edit: ImageButton = v.findViewById(R.id.btnEdit)
    }

    fun submit(list: List<Source>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_admin_source, parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val s = items[position]
        h.tag.text = s.type.label
        val meta = listOf(s.stage, s.subject).filter { it.isNotBlank() }.joinToString(" · ")
        val lines = mutableListOf(s.display)
        if (s.name.isNotBlank()) lines.add("(يوتيوب: ${s.title})")
        lines.add(if (meta.isEmpty()) "⚠️ بلا مرحلة أو مادة" else meta)
        h.name.text = lines.joinToString("\n")
        h.del.setOnClickListener { onDelete(s) }
        h.edit.setOnClickListener { onEdit(s) }
    }
}

/** نافذة تغيير الاسم الظاهر. يعيد نصاً فارغاً عند اختيار «الاسم الأصلي». */
fun askName(activity: Activity, title: String, current: String, original: String, onSave: (String) -> Unit) {
    val input = EditText(activity).apply {
        setText(current)
        setSelection(current.length)
        hint = original.ifBlank { "اكتب الاسم الذي يظهر للطالب" }
        maxLines = 3
    }
    val box = FrameLayout(activity).apply {
        val pad = (24 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad / 2, pad, 0)
        addView(input)
    }
    val dialog = MaterialAlertDialogBuilder(activity)
        .setTitle(title)
        .setView(box)
        .setPositiveButton("حفظ") { _, _ -> onSave(input.text.toString().trim()) }
        .setNeutralButton("الاسم الأصلي") { _, _ -> onSave("") }
        .setNegativeButton("إلغاء", null)
        .create()
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    dialog.show()
    input.requestFocus()
}

/** نوافذ رمز PIN. */
object Pin {
    fun ask(activity: Activity, title: String, onOk: (String) -> Unit) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            gravity = Gravity.CENTER
            textSize = 24f
            hint = "••••"
            filters = arrayOf(InputFilter.LengthFilter(8))
        }
        val box = FrameLayout(activity).apply {
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("موافق") { _, _ -> onOk(input.text.toString()) }
            .setNegativeButton("إلغاء", null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    /** يطلب رمز المشرف (وينشئه أول مرة) ثم ينفّذ [onSuccess]. */
    fun requireAdmin(activity: Activity, store: Store, onSuccess: () -> Unit) {
        val pin = store.pin
        if (pin.isNullOrEmpty()) {
            ask(activity, "أنشئ رمز PIN للمشرف (4 أرقام على الأقل)") { p ->
                if (p.length >= 4) {
                    store.pin = p
                    activity.toast("تم حفظ الرمز. لا تعطه للطالب.")
                    onSuccess()
                } else activity.toast("الرمز قصير جداً")
            }
        } else {
            ask(activity, "أدخل رمز PIN للمشرف") { p ->
                if (p == pin) onSuccess() else activity.toast("رمز غير صحيح")
            }
        }
    }
}
