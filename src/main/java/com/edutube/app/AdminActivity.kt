package com.edutube.app

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AdminActivity : AppCompatActivity() {
    private lateinit var store: Store

    private val notesBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) lifecycleScope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { NoteFiles.backup(this@AdminActivity, uri) } }
            toast(if (r.isSuccess) "تم حفظ النسخة الاحتياطية" else "تعذّر الحفظ")
        }
    }
    private val notesRestore = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { NoteFiles.restore(this@AdminActivity, uri) } }
            toast(r.getOrNull()?.let { "تمت استعادة $it مذكرة" } ?: "الملف غير صالح")
            renderStorage()
        }
    }

    private val pickLocal = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) askLocalMeta(uris)
    }
    private lateinit var sourcesAdapter: AdminSourceAdapter
    private lateinit var typeGroup: MaterialButtonToggleGroup
    private lateinit var input: TextInputEditText
    private lateinit var inputLayout: TextInputLayout
    private lateinit var inputHelp: TextView
    private lateinit var btnAdd: MaterialButton
    private lateinit var progress: LinearProgressIndicator
    private lateinit var adminEmpty: TextView
    private lateinit var sourcesTitle: TextView
    private lateinit var statsBox: LinearLayout
    private lateinit var statsTitle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_admin)
        store = Store(this)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        typeGroup = findViewById(R.id.typeGroup)
        input = findViewById(R.id.input)
        inputLayout = findViewById(R.id.inputLayout)
        inputHelp = findViewById(R.id.inputHelp)
        btnAdd = findViewById(R.id.btnAdd)
        progress = findViewById(R.id.addProgress)
        adminEmpty = findViewById(R.id.adminEmpty)
        sourcesTitle = findViewById(R.id.sourcesTitle)
        statsBox = findViewById(R.id.statsBox)
        statsTitle = findViewById(R.id.statsTitle)

        findViewById<MaterialAutoCompleteTextView>(R.id.addStage).apply {
            setSimpleItems(stageOptions())
            setText(store.lastAddStage, false)
        }
        findViewById<MaterialAutoCompleteTextView>(R.id.addSubject).setSimpleItems(subjectOptions())

        typeGroup.addOnButtonCheckedListener { _, _, isChecked -> if (isChecked) updateHint() }
        updateHint()
        btnAdd.setOnClickListener { addSource() }

        sourcesAdapter = AdminSourceAdapter(
            onEdit = { s -> editSource(s) },
            onDelete = { s -> confirmDelete(s) }
        )
        findViewById<RecyclerView>(R.id.adminSources).apply {
            layoutManager = LinearLayoutManager(this@AdminActivity)
            adapter = sourcesAdapter
            isNestedScrollingEnabled = false
        }

        findViewById<MaterialSwitch>(R.id.switchLock).apply {
            isChecked = store.lockScreen
            setOnCheckedChangeListener { _, c ->
                store.lockScreen = c
                if (c) toast("سيُثبَّت التطبيق على الشاشة عند العودة للرئيسية")
            }
        }
        findViewById<MaterialSwitch>(R.id.switchPinExit).apply {
            isChecked = store.pinOnExit
            setOnCheckedChangeListener { _, c -> store.pinOnExit = c }
        }
        findViewById<MaterialSwitch>(R.id.switchShorts).apply {
            isChecked = store.hideShorts
            setOnCheckedChangeListener { _, c ->
                store.hideShorts = c
                store.clearVideoCaches()
            }
        }

        findViewById<View>(R.id.btnChangePin).setOnClickListener {
            Pin.ask(this, "رمز PIN الجديد (4 أرقام على الأقل)") { p ->
                if (p.length >= 4) {
                    store.pin = p
                    toast("تم تغيير الرمز")
                } else toast("الرمز قصير جداً")
            }
        }

        val apiKey = findViewById<TextInputEditText>(R.id.apiKey)
        apiKey.setText(store.apiKey)
        findViewById<View>(R.id.btnSaveKey).setOnClickListener {
            store.apiKey = apiKey.text?.toString().orEmpty()
            store.clearVideoCaches()
            toast(if (store.apiKey.isEmpty()) "تم حذف المفتاح" else "تم حفظ المفتاح")
        }

        findViewById<View>(R.id.btnResetStats).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("تصفير عداد المشاهدات؟")
                .setMessage("ستُحذف كل أعداد المشاهدات المسجلة في التطبيق.")
                .setPositiveButton("تصفير") { _, _ ->
                    store.resetWatch()
                    renderStats()
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }

        setupTelegram()
        setupWhatsApp()
        setupStorage()
        setupLocal()
        refreshSources()
        renderStats()
    }

    override fun onResume() {
        super.onResume()
        renderTgStatus(Tg.state.value)
    }

    // ---------- تيليجرام ----------

    private lateinit var tgStatus: TextView
    private lateinit var tgAllowed: TextView
    private lateinit var btnTgLogin: View
    private lateinit var btnTgPick: View
    private lateinit var btnTgLogout: View

    private fun setupTelegram() {
        tgStatus = findViewById(R.id.tgStatus)
        tgAllowed = findViewById(R.id.tgAllowed)
        btnTgLogin = findViewById(R.id.btnTgLogin)
        btnTgPick = findViewById(R.id.btnTgPick)
        btnTgLogout = findViewById(R.id.btnTgLogout)
        val apiId = findViewById<TextInputEditText>(R.id.tgApiId)
        val apiHash = findViewById<TextInputEditText>(R.id.tgApiHash)
        if (store.tgApiId > 0) apiId.setText(store.tgApiId.toString())
        apiHash.setText(store.tgApiHash)

        findViewById<View>(R.id.btnTgSaveKeys).setOnClickListener {
            val id = apiId.text?.toString()?.trim()?.toIntOrNull() ?: 0
            val hash = apiHash.text?.toString()?.trim().orEmpty()
            if (id <= 0 || hash.length < 20) {
                toast("تأكد من api_id (أرقام) و api_hash (32 حرفاً)")
                return@setOnClickListener
            }
            store.tgApiId = id
            store.tgApiHash = hash
            Tg.restart(this)
            toast("تم حفظ المفاتيح")
        }
        val proxyInput = findViewById<TextInputEditText>(R.id.tgProxy)
        proxyInput.setText(store.tgProxy)
        findViewById<View>(R.id.btnTgSaveProxy).setOnClickListener {
            val link = proxyInput.text?.toString()?.trim().orEmpty()
            if (link.isNotEmpty() && Tg.parseProxy(link) == null) {
                toast("رابط البروكسي غير صحيح. يجب أن يحتوي server و port")
                return@setOnClickListener
            }
            store.tgProxy = link
            if (link.isEmpty()) {
                Tg.reapplyProxy()
                toast("أُلغي البروكسي")
                return@setOnClickListener
            }
            if (!Tg.isConfigured(this)) {
                toast("حُفظ البروكسي. احفظ مفاتيح تيليجرام ليُستخدم.")
                return@setOnClickListener
            }
            Tg.start(this)
            toast("جارٍ اختبار البروكسي…")
            lifecycleScope.launch {
                val err = Tg.testProxy(link)
                Tg.reapplyProxy()
                toast(if (err == null) "✓ البروكسي يعمل وتم تفعيله" else "✗ البروكسي لا يعمل: $err")
            }
        }

        btnTgLogin.setOnClickListener {
            if (!Tg.isConfigured(this)) {
                toast("احفظ مفاتيح تيليجرام أولاً (api_id و api_hash)")
                return@setOnClickListener
            }
            startActivity(android.content.Intent(this, TgLoginActivity::class.java))
        }
        btnTgPick.setOnClickListener { startActivity(android.content.Intent(this, TgPickActivity::class.java)) }
        btnTgLogout.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("إلغاء ربط تيليجرام؟")
                .setMessage("سيخرج التطبيق من حساب تيليجرام، وتبقى قائمة المجموعات محفوظة.")
                .setPositiveButton("إلغاء الربط") { _, _ ->
                    lifecycleScope.launch { runCatching { Tg.logOut() } }
                }
                .setNegativeButton("رجوع", null)
                .show()
        }

        if (Tg.isConfigured(this)) Tg.start(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Tg.state.collect { renderTgStatus(it) }
            }
        }
    }

    private fun renderTgStatus(s: TgState) {
        val n = store.tgChats().size
        tgAllowed.text = if (n == 0) "لم تُختر أي مجموعة بعد" else "المجموعات والقنوات المسموحة: $n"
        val ready = s is TgState.Ready
        tgStatus.text = when (s) {
            is TgState.Off -> "غير مفعّل: أدخل مفاتيح تيليجرام بالأسفل"
            is TgState.Loading -> "جارٍ الاتصال…"
            is TgState.Ready -> "✓ الحساب مربوط"
            is TgState.Error -> "خطأ: ${s.message}"
            else -> "الحساب غير مربوط"
        }
        btnTgLogin.visibility = if (ready) View.GONE else View.VISIBLE
        btnTgPick.visibility = if (ready) View.VISIBLE else View.GONE
        btnTgLogout.visibility = if (ready) View.VISIBLE else View.GONE
    }

    // ---------- التخزين ونهاية السنة ----------

    private fun setupStorage() {
        findViewById<MaterialSwitch>(R.id.switchAutoDl).apply {
            isChecked = store.autoDownload
            setOnCheckedChangeListener { _, c ->
                store.autoDownload = c
                if (c) Tg.autoDownloadScan(this@AdminActivity)
            }
        }
        findViewById<View>(R.id.btnClearFiles).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("مسح الملفات المنزّلة؟")
                .setMessage("تُحذف الصور والملفات والفيديو المحفوظة. تبقى الرسائل، ويُعاد تنزيل أي ملف عند فتحه مع وجود إنترنت.")
                .setPositiveButton("مسح") { _, _ ->
                    lifecycleScope.launch {
                        runCatching { Tg.clearFiles(this@AdminActivity) }
                        toast("تم مسح الملفات")
                        renderStorage()
                    }
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
        findViewById<View>(R.id.btnNewYear).setOnClickListener { newYear() }
        findViewById<View>(R.id.btnNotesBackup).setOnClickListener {
            leaveLock()
            val c = java.util.Calendar.getInstance()
            notesBackup.launch("doroosi-notes-${c.get(java.util.Calendar.YEAR)}-${c.get(java.util.Calendar.MONTH) + 1}-${c.get(java.util.Calendar.DAY_OF_MONTH)}.zip")
        }
        findViewById<View>(R.id.btnNotesRestore).setOnClickListener {
            leaveLock()
            notesRestore.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
        }
        renderStorage()
    }

    private fun renderStorage() {
        val info = findViewById<TextView>(R.id.storageInfo)
        lifecycleScope.launch {
            val size = runCatching { Tg.filesSize(this@AdminActivity) }.getOrDefault(0L)
            val local = runCatching { withContext(Dispatchers.IO) { LocalLessons.totalSize(this@AdminActivity) } }.getOrDefault(0L)
            val notes = runCatching { withContext(Dispatchers.IO) { NoteFiles.totalSize(this@AdminActivity) } }.getOrDefault(0L)
            info.text = "ملفات تيليجرام: " + readableSize(size) + "\nالدروس المحفوظة: " + readableSize(local) +
                "\nالمذكرات (" + store.notes().size + "): " + readableSize(notes)
        }
    }

    private fun leaveLock() {
        val am = getSystemService(ActivityManager::class.java)
        if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) runCatching { stopLockTask() }
    }

    /** بداية سنة جديدة: يختار المشرف ما يُمسح. */
    private fun newYear() {
        val labels = arrayOf(
            "ملفات تيليجرام المنزّلة", "الامتحانات", "عدّاد المشاهدات",
            "الجدول الأسبوعي", "قنوات وقوائم يوتيوب", "اختيار مجموعات تيليجرام واختصارات واتساب",
            "الدروس المحفوظة (MP4 وصوت)", "المذكرات وصورها (الدرجات والملاحظات)"
        )
        val checked = booleanArrayOf(true, true, true, false, false, false, true, false)
        MaterialAlertDialogBuilder(this)
            .setTitle("بداية سنة دراسية جديدة: ماذا تمسح؟")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("التالي") { _, _ ->
                if (checked.none { it }) return@setPositiveButton
                val chosen = labels.filterIndexed { i, _ -> checked[i] }.joinToString("\n• ", prefix = "• ")
                MaterialAlertDialogBuilder(this)
                    .setTitle("هل أنت متأكد؟")
                    .setMessage("سيُمسح نهائياً:\n$chosen")
                    .setPositiveButton("نعم، امسح") { _, _ -> doNewYear(checked) }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun doNewYear(c: BooleanArray) {
        lifecycleScope.launch {
            if (c[0]) runCatching { Tg.clearFiles(this@AdminActivity) }
            if (c[1]) {
                store.saveExams(emptyList())
                Reminders.scheduleAll(this@AdminActivity)
            }
            if (c[2]) {
                store.resetWatch()
                store.putRaw("last", null)
            }
            if (c[3]) for (d in 0..4) store.saveSchedule(d, emptyList())
            if (c[4]) {
                store.clearSources()
                store.selectedStage = ""
                store.selectedSubject = ""
            }
            if (c[6]) withContext(Dispatchers.IO) { LocalLessons.clearAll(this@AdminActivity) }
            if (c[7]) withContext(Dispatchers.IO) { NoteFiles.clearAll(this@AdminActivity) }
            if (c[5]) {
                store.saveTgChats(emptyList())
                store.saveWaLinks(emptyList())
            }
            refreshSources()
            renderStats()
            renderWa()
            renderStorage()
            renderLocal()
            renderTgStatus(Tg.state.value)
            toast("تم. سنة دراسية موفّقة 🎓")
        }
    }

    // ---------- الدروس المحفوظة ----------

    private fun setupLocal() {
        findViewById<View>(R.id.btnImportLocal).setOnClickListener {
            // قفل الشاشة يمنع فتح منتقي الملفات، فنوقفه مؤقتاً (يعود عند الرجوع للرئيسية)
            try {
                val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) stopLockTask()
            } catch (_: Exception) {
            }
            try {
                pickLocal.launch(arrayOf("video/*", "audio/*"))
            } catch (_: Exception) {
                toast("تعذّر فتح الملفات")
            }
        }
        renderLocal()
    }

    /** بعد اختيار الملفات: تحديد المرحلة والمادة (والاسم إن كان ملفاً واحداً) ثم الاستيراد. */
    private fun askLocalMeta(uris: List<Uri>) {
        val dialog = BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.dialog_source, null)
        dialog.setContentView(v)
        v.findViewById<TextView>(R.id.dsOriginal).text =
            if (uris.size == 1) "ملف واحد" else "${uris.size} ملفات: تُستخدم أسماء الملفات أسماءً للدروس"
        val name = v.findViewById<TextInputEditText>(R.id.dsName)
        if (uris.size > 1) (name.parent?.parent as? View)?.visibility = View.GONE
        val stage = v.findViewById<MaterialAutoCompleteTextView>(R.id.dsStage)
        stage.setSimpleItems(stageOptions())
        stage.setText(store.lastAddStage, false)
        val subject = v.findViewById<MaterialAutoCompleteTextView>(R.id.dsSubject)
        subject.setSimpleItems(subjectOptions())
        v.findViewById<com.google.android.material.button.MaterialButton>(R.id.dsSave).text = "استيراد"
        v.findViewById<View>(R.id.dsSave).setOnClickListener {
            val st = stage.text?.toString()?.trim().orEmpty()
            val sb = subject.text?.toString()?.trim().orEmpty()
            val nm = name.text?.toString()?.trim().orEmpty()
            if (st.isNotEmpty()) store.lastAddStage = st
            dialog.dismiss()
            importLocal(uris, st, sb, nm)
        }
        dialog.show()
    }

    private fun importLocal(uris: List<Uri>, stage: String, subject: String, name: String) {
        val status = TextView(this).apply {
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            textSize = 15f
            text = "جارٍ الاستيراد…"
        }
        val progress = MaterialAlertDialogBuilder(this)
            .setTitle("استيراد الدروس")
            .setView(status)
            .setCancelable(false)
            .create()
        progress.show()
        lifecycleScope.launch {
            var ok = 0
            uris.forEachIndexed { i, uri ->
                status.text = "جارٍ نسخ الملف ${i + 1} من ${uris.size}…\nالملفات الكبيرة تأخذ وقتاً."
                val r = runCatching {
                    withContext(Dispatchers.IO) {
                        LocalLessons.import(this@AdminActivity, uri, stage, subject, if (uris.size == 1) name else "")
                    }
                }
                r.onSuccess { l ->
                    store.saveLocalLessons(store.localLessons() + l)
                    ok++
                }
            }
            progress.dismiss()
            toast(if (ok == uris.size) "تم استيراد $ok درس" else "تم استيراد $ok من ${uris.size}")
            renderLocal()
            renderStorage()
        }
    }

    private fun renderLocal() {
        val box = findViewById<LinearLayout>(R.id.localAdminList)
        box.removeAllViews()
        val list = store.localLessons()
        findViewById<TextView>(R.id.localTitle).text = "الدروس المحفوظة (${list.size})"
        list.forEach { l ->
            val row = layoutInflater.inflate(R.layout.item_admin_source, box, false)
            row.findViewById<TextView>(R.id.tag).text = if (l.audio) "صوت" else "فيديو"
            val meta = listOf(l.stage, l.subject, readableSize(l.size)).filter { it.isNotBlank() }.joinToString(" · ")
            row.findViewById<TextView>(R.id.name).text = l.name + "\n" + meta
            row.findViewById<View>(R.id.btnEdit).setOnClickListener { editLocal(l) }
            row.findViewById<View>(R.id.btnDelete).setOnClickListener {
                MaterialAlertDialogBuilder(this)
                    .setTitle("حذف «${l.name}»؟")
                    .setMessage("سيُحذف الملف من الهاتف نهائياً.")
                    .setPositiveButton("حذف") { _, _ ->
                        LocalLessons.delete(l)
                        store.saveLocalLessons(store.localLessons().filter { it.id != l.id })
                        renderLocal()
                        renderStorage()
                    }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            box.addView(row)
        }
    }

    private fun editLocal(l: LocalLesson) {
        val dialog = BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.dialog_source, null)
        dialog.setContentView(v)
        v.findViewById<TextView>(R.id.dsOriginal).text = (if (l.audio) "صوت" else "فيديو") + " · " + readableSize(l.size)
        val name = v.findViewById<TextInputEditText>(R.id.dsName)
        name.setText(l.name)
        val stage = v.findViewById<MaterialAutoCompleteTextView>(R.id.dsStage)
        stage.setSimpleItems(stageOptions())
        stage.setText(l.stage, false)
        val subject = v.findViewById<MaterialAutoCompleteTextView>(R.id.dsSubject)
        subject.setSimpleItems(subjectOptions())
        subject.setText(l.subject, false)
        v.findViewById<View>(R.id.dsSave).setOnClickListener {
            val updated = l.copy(
                name = name.text?.toString()?.trim().orEmpty().ifBlank { l.name },
                stage = stage.text?.toString()?.trim().orEmpty(),
                subject = subject.text?.toString()?.trim().orEmpty()
            )
            store.saveLocalLessons(store.localLessons().map { if (it.id == l.id) updated else it })
            dialog.dismiss()
            renderLocal()
            toast("تم الحفظ")
        }
        dialog.show()
    }

    // ---------- واتساب ----------

    private fun setupWhatsApp() {
        val name = findViewById<TextInputEditText>(R.id.waName)
        val link = findViewById<TextInputEditText>(R.id.waLink)
        findViewById<View>(R.id.btnWaAdd).setOnClickListener {
            val n = name.text?.toString()?.trim().orEmpty()
            val l = link.text?.toString()?.trim().orEmpty()
            if (n.isEmpty() || !l.contains("whatsapp.com")) {
                toast("اكتب اسماً ورابط دعوة صحيحاً (chat.whatsapp.com/...)")
                return@setOnClickListener
            }
            store.saveWaLinks(store.waLinks() + WaLink(n, l))
            name.setText("")
            link.setText("")
            renderWa()
            toast("أُضيف الاختصار")
        }
        renderWa()
    }

    private fun renderWa() {
        val box = findViewById<LinearLayout>(R.id.waList)
        box.removeAllViews()
        store.waLinks().forEachIndexed { i, w ->
            val row = layoutInflater.inflate(R.layout.item_admin_source, box, false)
            row.findViewById<TextView>(R.id.tag).text = "واتساب"
            row.findViewById<TextView>(R.id.name).text = w.name
            row.findViewById<View>(R.id.btnEdit).visibility = View.GONE
            row.findViewById<View>(R.id.btnDelete).setOnClickListener {
                store.saveWaLinks(store.waLinks().filterIndexed { j, _ -> j != i })
                renderWa()
            }
            box.addView(row)
        }
    }

    private fun selectedType(): SourceType = when (typeGroup.checkedButtonId) {
        R.id.typePlaylist -> SourceType.PLAYLIST
        R.id.typeVideo -> SourceType.VIDEO
        else -> SourceType.CHANNEL
    }

    private fun updateHint() {
        when (selectedType()) {
            SourceType.CHANNEL -> {
                inputLayout.hint = "رابط القناة أو @اسمها"
                inputHelp.text = "مثال: youtube.com/@name أو @name. يمكنك أيضاً لصق رابط أي فيديو من القناة."
            }
            SourceType.PLAYLIST -> {
                inputLayout.hint = "رابط قائمة التشغيل"
                inputHelp.text = "مثال: youtube.com/playlist?list=PL..."
            }
            SourceType.VIDEO -> {
                inputLayout.hint = "رابط الفيديو"
                inputHelp.text = "مثال: youtu.be/abc123xyz00"
            }
        }
    }

    private fun addSource() {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            toast("اكتب الرابط أو الاسم أولاً")
            return
        }
        val type = selectedType()
        btnAdd.isEnabled = false
        progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = runCatching { YouTube.resolve(type, text, store.apiKey) }
            btnAdd.isEnabled = true
            progress.visibility = View.GONE
            result.onSuccess { found ->
                val custom = findViewById<TextInputEditText>(R.id.customName).text?.toString()?.trim().orEmpty()
                val stage = findViewById<MaterialAutoCompleteTextView>(R.id.addStage).text?.toString()?.trim().orEmpty()
                val subject = findViewById<MaterialAutoCompleteTextView>(R.id.addSubject).text?.toString()?.trim().orEmpty()
                val s = found.copy(name = custom, stage = stage, subject = subject)
                if (stage.isNotEmpty()) store.lastAddStage = stage
                findViewById<MaterialAutoCompleteTextView>(R.id.addSubject).setText("", false)
                store.addSource(s)
                input.setText("")
                findViewById<TextInputEditText>(R.id.customName).setText("")
                refreshSources()
                toast("أُضيف: ${s.display}")
                if (s.type != SourceType.VIDEO) {
                    launch { runCatching { Repo.refresh(store, s) } }
                }
            }.onFailure { e ->
                val msg = if (e is UserError) e.message else "تعذّر الإضافة. تحقق من الإنترنت والرابط."
                toast(msg ?: "تعذّر الإضافة")
            }
        }
    }

    private fun stageOptions(): Array<String> = (store.stagesInUse() + DEFAULT_STAGES).distinct().toTypedArray()

    private fun subjectOptions(): Array<String> =
        (store.subjectsInUse() + store.subjects() + DEFAULT_SUBJECTS).distinctBy { normSubject(it) }.toTypedArray()

    /** تعديل الاسم والمرحلة والمادة لقناة أو قائمة أو فيديو. */
    private fun editSource(s: Source) {
        val dialog = BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.dialog_source, null)
        dialog.setContentView(v)
        v.findViewById<TextView>(R.id.dsOriginal).text = "${s.type.label} · عنوان يوتيوب: ${s.title}"
        val name = v.findViewById<TextInputEditText>(R.id.dsName)
        name.setText(s.name)
        val stage = v.findViewById<MaterialAutoCompleteTextView>(R.id.dsStage)
        stage.setSimpleItems(stageOptions())
        stage.setText(s.stage, false)
        val subject = v.findViewById<MaterialAutoCompleteTextView>(R.id.dsSubject)
        subject.setSimpleItems(subjectOptions())
        subject.setText(s.subject, false)
        v.findViewById<View>(R.id.dsSave).setOnClickListener {
            store.updateSourceMeta(
                s.key,
                name.text?.toString().orEmpty(),
                stage.text?.toString().orEmpty(),
                subject.text?.toString().orEmpty()
            )
            dialog.dismiss()
            refreshSources()
            toast("تم الحفظ")
        }
        dialog.show()
    }

    private fun confirmDelete(s: Source) {
        MaterialAlertDialogBuilder(this)
            .setTitle("حذف «${s.display}»؟")
            .setMessage("لن يظهر هذا المحتوى للطالب بعد الآن.")
            .setPositiveButton("حذف") { _, _ ->
                store.removeSource(s.key)
                refreshSources()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun refreshSources() {
        val list = store.sources()
        sourcesAdapter.submit(list)
        sourcesTitle.text = "المحتوى المسموح (${list.size})"
        adminEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun renderStats() {
        statsBox.removeAllViews()
        val stats = store.watchStats()
        val total = stats.sumOf { it.count }
        statsTitle.text = "المشاهدات عبر التطبيق ($total)"
        if (stats.isEmpty()) {
            statsBox.addView(TextView(this).apply {
                text = "لا توجد مشاهدات بعد."
                setTextColor(ContextCompat.getColor(this@AdminActivity, R.color.muted))
                setPadding(dp(4), dp(10), dp(4), dp(10))
            })
            return
        }
        stats.take(50).forEach { st ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(0, dp(8), 0, dp(8))
            }
            row.addView(TextView(this).apply {
                text = store.videoName(st.id) ?: st.title
                maxLines = 2
                setTextColor(ContextCompat.getColor(this@AdminActivity, R.color.ink))
                textSize = 13.5f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(this).apply {
                text = viewsText(st.count).removePrefix("شوهد ")
                setTextColor(ContextCompat.getColor(this@AdminActivity, R.color.accent_dark))
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(10), 0, 0, 0)
            })
            statsBox.addView(row)
        }
    }
}
