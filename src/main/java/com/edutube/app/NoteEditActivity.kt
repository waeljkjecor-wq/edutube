package com.edutube.app

import android.app.ActivityManager
import android.app.DatePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.widget.doAfterTextChanged
import coil.load
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import java.io.File
import java.util.Calendar

/** إضافة أو تعديل مذكرة. */
class NoteEditActivity : AppCompatActivity() {
    private lateinit var store: Store
    private var noteId = 0L
    private var existing: Note? = null
    private var type = "lesson"
    private var date = System.currentTimeMillis()
    private var examId = 0L
    private val images = mutableListOf<String>()
    private val addedThisSession = mutableListOf<String>()
    private val removedThisSession = mutableListOf<String>()
    private var camFile: File? = null

    private lateinit var typeChips: ChipGroup
    private lateinit var titleIn: TextInputEditText
    private lateinit var subjectIn: MaterialAutoCompleteTextView
    private lateinit var dateBtn: MaterialButton
    private lateinit var gradeRow: View
    private lateinit var scoreIn: TextInputEditText
    private lateinit var maxIn: TextInputEditText
    private lateinit var percentView: TextView
    private lateinit var textIn: TextInputEditText
    private lateinit var imagesBox: LinearLayout

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = camFile
        if (ok && f != null && f.exists()) addImage(Uri.fromFile(f))
        f?.delete()
        camFile = null
    }

    private val pickImages = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        uris.forEach { addImage(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_note_edit)
        store = Store(this)

        typeChips = findViewById(R.id.neTypes)
        titleIn = findViewById(R.id.neTitle)
        subjectIn = findViewById(R.id.neSubject)
        dateBtn = findViewById(R.id.neDate)
        gradeRow = findViewById(R.id.neGradeRow)
        scoreIn = findViewById(R.id.neScore)
        maxIn = findViewById(R.id.neMax)
        percentView = findViewById(R.id.nePercent)
        textIn = findViewById(R.id.neText)
        imagesBox = findViewById(R.id.neImages)

        val id = intent.getLongExtra("note_id", 0L)
        existing = if (id != 0L) store.notes().firstOrNull { it.id == id } else null
        val n = existing
        if (n != null) {
            noteId = n.id
            type = n.type
            date = n.date
            titleIn.setText(n.title)
            subjectIn.setText(n.subject, false)
            textIn.setText(n.text)
            n.score?.let { scoreIn.setText(fmtNumber(it)) }
            n.maxScore?.let { maxIn.setText(fmtNumber(it)) }
            images.addAll(n.images)
            findViewById<TextView>(R.id.neHeader).text = "تعديل المذكرة"
            findViewById<View>(R.id.neDelete).visibility = View.VISIBLE
        } else {
            noteId = System.currentTimeMillis()
            intent.getStringExtra("type")?.takeIf { it.isNotBlank() }?.let { type = it }
            intent.getStringExtra("subject")?.takeIf { it.isNotBlank() }?.let { subjectIn.setText(it, false) }
            intent.getLongExtra("date", 0L).takeIf { it > 0 }?.let { date = it }
            examId = intent.getLongExtra("exam_id", 0L)
            if (type == "grade" && examId != 0L) {
                val s = subjectIn.text.toString()
                titleIn.setText(store.exams().firstOrNull { it.id == examId }?.let { "${it.type} ${it.subject}".trim() } ?: "اختبار $s")
            }
        }

        // الأنواع
        NOTE_TYPES.forEach { (tid, label, icon) ->
            typeChips.addView(Chip(this).apply {
                this.id = View.generateViewId()
                text = "$icon $label"
                isCheckable = true
                isChecked = tid == type
                setOnClickListener {
                    type = tid
                    updateGradeRow()
                }
            })
        }

        // المواد
        val subjects = (store.subjectsInUse() + store.subjects() + DEFAULT_SUBJECTS).map { it.trim() }
            .filter { it.isNotBlank() }.distinctBy { normSubject(it) }
        subjectIn.setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1, subjects))

        dateBtn.setOnClickListener { pickDate() }
        updateDateText()

        scoreIn.doAfterTextChanged { updatePercent() }
        maxIn.doAfterTextChanged { updatePercent() }
        updateGradeRow()

        findViewById<View>(R.id.neBack).setOnClickListener { finish() }
        findViewById<View>(R.id.neSave).setOnClickListener { save() }
        findViewById<View>(R.id.neDelete).setOnClickListener { confirmDelete() }
        findViewById<View>(R.id.neCamera).setOnClickListener { openCamera() }
        findViewById<View>(R.id.neGallery).setOnClickListener {
            leaveLockTask()
            pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        renderImages()
    }

    // ---------- الحقول ----------

    private fun updateGradeRow() {
        gradeRow.visibility = if (type == "grade") View.VISIBLE else View.GONE
        updatePercent()
    }

    private fun parse(t: CharSequence?): Double? = t?.toString()?.trim()?.replace('٫', '.')?.replace(',', '.')
        ?.let { s -> s.map { c -> if (c in '٠'..'٩') ('0' + (c - '٠')) else c }.joinToString("") }
        ?.toDoubleOrNull()

    private fun updatePercent() {
        val s = parse(scoreIn.text)
        val m = parse(maxIn.text)
        if (s != null && m != null && m > 0) {
            val p = Math.round(s * 100 / m).toInt()
            percentView.text = "$p%"
            percentView.setTextColor(percentColor(p))
        } else {
            percentView.text = ""
        }
    }

    private fun updateDateText() {
        val c = Calendar.getInstance().apply { timeInMillis = date }
        dateBtn.text = "${c.get(Calendar.DAY_OF_MONTH)} ${monthName(date)}"
    }

    private fun pickDate() {
        val c = Calendar.getInstance().apply { timeInMillis = date }
        DatePickerDialog(this, { _, y, mo, d ->
            val n = Calendar.getInstance().apply {
                timeInMillis = date
                set(y, mo, d)
            }
            date = n.timeInMillis
            updateDateText()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    // ---------- الصور ----------

    /** شاشة التثبيت تمنع فتح الكاميرا والمعرض، فنوقفها مؤقتاً وتعود عند الرجوع للرئيسية. */
    private fun leaveLockTask() {
        val am = getSystemService(ActivityManager::class.java)
        if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) runCatching { stopLockTask() }
    }

    private fun openCamera() {
        val dir = File(cacheDir, "cam").apply { mkdirs() }
        val f = File(dir, "shot_${System.currentTimeMillis()}.jpg")
        camFile = f
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        leaveLockTask()
        try {
            takePicture.launch(uri)
        } catch (e: Exception) {
            toast("لا يوجد تطبيق كاميرا")
        }
    }

    private fun addImage(uri: Uri) {
        val path = runCatching { NoteFiles.saveImage(this, uri, noteId) }.getOrNull()
        if (path == null) {
            toast("تعذّر حفظ الصورة")
            return
        }
        images.add(path)
        addedThisSession.add(path)
        renderImages()
    }

    private fun renderImages() {
        imagesBox.removeAllViews()
        val d = resources.displayMetrics.density
        val size = (92 * d).toInt()
        images.forEach { p ->
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_thumb)
                clipToOutline = true
                load(File(p))
                setOnClickListener {
                    startActivity(Intent(this@NoteEditActivity, MediaActivity::class.java).putExtra("path", p).putExtra("type", "image"))
                }
                setOnLongClickListener {
                    MaterialAlertDialogBuilder(this@NoteEditActivity)
                        .setMessage("حذف هذه الصورة من المذكرة؟")
                        .setPositiveButton("حذف") { _, _ ->
                            images.remove(p)
                            if (addedThisSession.remove(p)) File(p).delete() else removedThisSession.add(p)
                            renderImages()
                        }
                        .setNegativeButton("إلغاء", null)
                        .show()
                    true
                }
            }
            imagesBox.addView(iv, LinearLayout.LayoutParams(size, size).apply { marginEnd = (8 * d).toInt() })
        }
    }

    // ---------- الحفظ ----------

    private fun save() {
        val title = titleIn.text.toString().trim()
        val subject = subjectIn.text.toString().trim()
        val text = textIn.text.toString().trim()
        var score: Double? = null
        var max: Double? = null
        if (type == "grade") {
            score = parse(scoreIn.text)
            max = parse(maxIn.text)
            if (score == null || max == null || max <= 0) {
                toast("اكتب الدرجة والدرجة العظمى")
                return
            }
        }
        val finalTitle = title.ifBlank {
            when {
                type == "grade" -> "اختبار $subject".trim()
                text.isNotBlank() -> text.lineSequence().first().take(40)
                images.isNotEmpty() -> noteTypeLabel(type).substringAfter(' ')
                else -> ""
            }
        }
        if (finalTitle.isBlank()) {
            toast("اكتب عنواناً أو ملاحظة")
            return
        }
        val note = Note(noteId, type, finalTitle, subject, date, text, score, max, images.toList())
        val list = store.notes().filter { it.id != noteId } + note
        store.saveNotes(list)
        NoteFiles.deleteImages(removedThisSession)
        addedThisSession.clear()
        if (examId != 0L) store.dismissGradePrompt(examId)
        toast("تم الحفظ")
        finish()
    }

    private fun confirmDelete() {
        MaterialAlertDialogBuilder(this)
            .setTitle("حذف المذكرة")
            .setMessage("ستُحذف المذكرة وصورها نهائياً.")
            .setPositiveButton("حذف") { _, _ ->
                store.saveNotes(store.notes().filter { it.id != noteId })
                NoteFiles.deleteImages(images + removedThisSession + (existing?.images ?: emptyList()))
                addedThisSession.clear()
                finish()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        // صور أُضيفت ولم تُحفظ المذكرة
        if (isFinishing) NoteFiles.deleteImages(addedThisSession)
    }
}
