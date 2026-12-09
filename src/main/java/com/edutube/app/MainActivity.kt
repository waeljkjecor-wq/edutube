package com.edutube.app

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var store: Store
    private lateinit var sourceAdapter: SourceAdapter
    private lateinit var searchAdapter: VideoAdapter
    private lateinit var search: EditText
    private lateinit var mainContent: View
    private lateinit var searchList: RecyclerView
    private lateinit var emptyText: TextView
    private lateinit var continueSection: View
    private lateinit var continueCard: View
    private lateinit var tabYt: TextView
    private lateinit var tabTg: TextView
    private lateinit var tabLocal: TextView
    private lateinit var localPaneView: View
    private lateinit var localPane: LocalPane
    private lateinit var searchRow: View
    private lateinit var lessonsExtras: View
    private lateinit var tgPaneView: View
    private lateinit var examsPaneView: View
    private lateinit var schedulePaneView: View
    private lateinit var notesPaneView: View
    private lateinit var notesPane: NotesPane
    private lateinit var headerTitle: TextView
    private lateinit var headerSub: TextView
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var stageScroll: View
    private lateinit var stageChips: ChipGroup
    private lateinit var subjectScroll: View
    private lateinit var subjectChips: ChipGroup
    private lateinit var lessonsTitle: TextView

    private lateinit var examsPane: ExamsPane
    private lateinit var schedulePane: SchedulePane
    private lateinit var telegramPane: TelegramPane

    private val searchKeys = HashMap<String, String>()
    private var prefetching = false
    private var section = "lessons"
    private var lessonsTab = "yt"

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toast("لن تصلك التذكيرات حتى تسمح بالإشعارات من إعدادات الهاتف")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)
        Reminders.ensureChannel(this)

        search = findViewById(R.id.search)
        mainContent = findViewById(R.id.mainContent)
        searchList = findViewById(R.id.searchList)
        emptyText = findViewById(R.id.emptyText)
        continueSection = findViewById(R.id.continueSection)
        continueCard = findViewById(R.id.continueCard)
        tabYt = findViewById(R.id.tabYt)
        tabTg = findViewById(R.id.tabTg)
        tabLocal = findViewById(R.id.tabLocal)
        localPaneView = findViewById(R.id.localPane)
        searchRow = findViewById(R.id.searchRow)
        lessonsExtras = findViewById(R.id.lessonsExtras)
        tgPaneView = findViewById(R.id.tgPane)
        examsPaneView = findViewById(R.id.examsPane)
        schedulePaneView = findViewById(R.id.schedulePane)
        notesPaneView = findViewById(R.id.notesPane)
        headerTitle = findViewById(R.id.headerTitle)
        headerSub = findViewById(R.id.headerSub)
        bottomNav = findViewById(R.id.bottomNav)
        stageScroll = findViewById(R.id.stageScroll)
        stageChips = findViewById(R.id.stageChips)
        subjectScroll = findViewById(R.id.subjectScroll)
        subjectChips = findViewById(R.id.subjectChips)
        lessonsTitle = findViewById(R.id.lessonsTitle)

        sourceAdapter = SourceAdapter { openSource(this, it) }
        findViewById<RecyclerView>(R.id.sourcesList).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            adapter = sourceAdapter
            isNestedScrollingEnabled = false
        }

        searchAdapter = VideoAdapter { v -> openPlayer(this, v, searchKeys[v.id] ?: "") }
        searchList.layoutManager = LinearLayoutManager(this)
        searchList.adapter = searchAdapter
        search.doAfterTextChanged { runSearch(it?.toString().orEmpty()) }

        examsPane = ExamsPane(
            activity = this, root = examsPaneView,
            onOpenSubject = { openSubject(it) },
            askNotify = { askNotificationPermission() }
        )
        schedulePane = SchedulePane(this, schedulePaneView) { openSubject(it) }
        notesPane = NotesPane(this, notesPaneView)
        telegramPane = TelegramPane(this, tgPaneView)
        localPane = LocalPane(this, localPaneView)

        tabYt.setOnClickListener { setLessonsTab("yt") }
        tabTg.setOnClickListener { setLessonsTab("tg") }
        tabLocal.setOnClickListener { setLessonsTab("local") }

        bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_exams -> showSection("exams")
                R.id.nav_schedule -> showSection("schedule")
                R.id.nav_notes -> showSection("notes")
                else -> showSection("lessons")
            }
            true
        }

        findViewById<View>(R.id.btnAdmin).setOnClickListener {
            Pin.requireAdmin(this, store) { startActivity(Intent(this, AdminActivity::class.java)) }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (section != "lessons") {
                    bottomNav.selectedItemId = R.id.nav_lessons
                    return
                }
                if (search.text.isNotEmpty()) {
                    search.setText("")
                    return
                }
                if (store.pinOnExit || store.lockScreen) {
                    Pin.requireAdmin(this@MainActivity, store) { exitApp() }
                } else exitApp()
            }
        })

        // تحديث قسم تيليجرام عند اكتمال الاتصال
        if (Tg.isConfigured(this)) Tg.start(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Tg.state.collect {
                    if (it is TgState.Ready) {
                        Tg.autoDownloadScan(this@MainActivity)
                        if (lessonsTab == "tg") telegramPane.refresh()
                    }
                }
            }
        }

        setLessonsTab("yt")
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getStringExtra("tab") == "exams") bottomNav.selectedItemId = R.id.nav_exams
    }

    override fun onResume() {
        super.onResume()
        refresh()
        when (section) {
            "exams" -> examsPane.refresh()
            "schedule" -> schedulePane.refresh()
            "notes" -> notesPane.refresh()
        }
        if (lessonsTab == "tg") telegramPane.refresh()
        if (lessonsTab == "local") localPane.refresh(currentStage())
        applyLock()
        prefetch()
        Tg.autoDownloadScan(this)
    }

    // ---------- التنقل ----------

    private fun showSection(s: String) {
        section = s
        val lessons = s == "lessons"
        lessonsExtras.visibility = if (lessons) View.VISIBLE else View.GONE
        examsPaneView.visibility = if (s == "exams") View.VISIBLE else View.GONE
        schedulePaneView.visibility = if (s == "schedule") View.VISIBLE else View.GONE
        notesPaneView.visibility = if (s == "notes") View.VISIBLE else View.GONE
        when (s) {
            "exams" -> {
                headerTitle.text = "الامتحانات"
                headerSub.text = "تذكير تلقائي قبل كل امتحان"
                hideLessons()
                examsPane.refresh()
            }
            "schedule" -> {
                headerTitle.text = "جدول الدروس"
                headerSub.text = "الحصص الأسبوعية"
                hideLessons()
                schedulePane.refresh()
            }
            "notes" -> {
                headerTitle.text = "مذكراتي"
                headerSub.text = "الدرجات والملاحظات والأوراق المهمة"
                hideLessons()
                notesPane.refresh()
            }
            else -> {
                headerTitle.text = getString(R.string.app_name)
                headerSub.text = "يوتيوب وتيليجرام بأمان"
                setLessonsTab(lessonsTab)
            }
        }
    }

    private fun hideLessons() {
        mainContent.visibility = View.GONE
        searchList.visibility = View.GONE
        tgPaneView.visibility = View.GONE
        localPaneView.visibility = View.GONE
    }

    private fun setLessonsTab(t: String) {
        lessonsTab = t
        styleTab(tabYt, t == "yt")
        styleTab(tabTg, t == "tg")
        styleTab(tabLocal, t == "local")
        searchRow.visibility = if (t == "yt") View.VISIBLE else View.GONE
        if (section != "lessons") return
        mainContent.visibility = View.GONE
        searchList.visibility = View.GONE
        tgPaneView.visibility = View.GONE
        localPaneView.visibility = View.GONE
        when (t) {
            "tg" -> {
                tgPaneView.visibility = View.VISIBLE
                telegramPane.refresh()
            }
            "local" -> {
                localPaneView.visibility = View.VISIBLE
                localPane.refresh(currentStage())
            }
            else -> runSearch(search.text.toString())
        }
    }

    /** المرحلة المختارة (فارغة إن وُجدت مرحلة واحدة فقط). */
    private fun currentStage(): String = if (store.stagesInUse().size > 1) store.selectedStage else ""

    private fun styleTab(v: TextView, on: Boolean) {
        if (on) {
            v.setBackgroundResource(R.drawable.bg_toggle_on)
            v.setTextColor(ContextCompat.getColor(this, R.color.primary_dark))
        } else {
            v.background = null
            v.setTextColor(ContextCompat.getColor(this, R.color.white))
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !Reminders.canNotify(this)) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // ---------- يوتيوب ----------

    private fun refresh() {
        val sources = store.sources()
        val subs = HashMap<String, String>()
        sources.forEach { s ->
            val n = store.cachedVideos(s.key).size
            subs[s.key] = when {
                s.type == SourceType.VIDEO -> "فيديو واحد"
                n > 0 -> "${s.type.label} · $n درس"
                else -> s.type.label
            }
        }
        // ---- تصفية حسب المرحلة والمادة ----
        val stages = store.stagesInUse()
        var stage = ""
        if (stages.size > 1) {
            stage = store.selectedStage
            if (stage !in stages) {
                stage = stages.first()
                store.selectedStage = stage
            }
        }
        val inStage = if (stage.isEmpty()) sources else sources.filter { it.stage.isBlank() || it.stage == stage }
        val subjects = inStage.map { it.subject.trim() }.filter { it.isNotEmpty() }.distinctBy { normSubject(it) }
        var subject = store.selectedSubject
        if (subject.isNotEmpty() && subjects.none { normSubject(it) == normSubject(subject) }) {
            subject = ""
            store.selectedSubject = ""
        }
        val shown = if (subject.isEmpty()) {
            inStage.sortedWith(compareBy<Source>({ it.subject.isBlank() }, { normSubject(it.subject) }))
        } else {
            inStage.filter { normSubject(it.subject) == normSubject(subject) }
        }

        stageScroll.visibility = if (stages.size > 1) View.VISIBLE else View.GONE
        buildChips(stageChips, stages, stage) {
            store.selectedStage = it
            store.selectedSubject = ""
            refresh()
        }
        subjectScroll.visibility = if (subjects.isNotEmpty()) View.VISIBLE else View.GONE
        buildChips(subjectChips, listOf("") + subjects, subject) {
            store.selectedSubject = it
            refresh()
        }
        lessonsTitle.text = if (subject.isEmpty()) "قنواتي الدراسية" else subject

        sourceAdapter.submit(shown, subs)
        emptyText.visibility = if (sources.isEmpty()) View.VISIBLE else View.GONE

        val last = store.last()
        if (last != null && store.source(last.second) != null) {
            val (video, key) = last
            continueSection.visibility = View.VISIBLE
            bindVideoRow(continueCard, video, store.watchCount(video.id))
            continueCard.setOnClickListener { openPlayer(this, video, key) }
        } else {
            continueSection.visibility = View.GONE
        }
        if (section == "lessons" && lessonsTab == "yt" && search.text.isNotEmpty()) runSearch(search.text.toString())
    }

    private fun buildChips(group: ChipGroup, values: List<String>, selected: String, onPick: (String) -> Unit) {
        group.removeAllViews()
        values.forEach { v ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = if (v.isEmpty()) "الكل" else v
                isCheckable = true
                isChecked = if (v.isEmpty()) selected.isEmpty() else selected.isNotEmpty() && normSubject(v) == normSubject(selected)
                setOnClickListener { onPick(v) }
            }
            group.addView(chip)
        }
    }

    /** يفتح دروس مادة معيّنة (من الجدول أو بطاقة الامتحان). */
    fun openSubject(subject: String) {
        val match = store.sources().firstOrNull { it.subject.isNotBlank() && normSubject(it.subject) == normSubject(subject) }
        if (match == null && store.hasLocalFor(subject)) {
            // لا يوجد في يوتيوب، لكن توجد دروس محفوظة لهذه المادة
            localPane.subject = subject
            lessonsTab = "local"
            if (section == "lessons") setLessonsTab("local") else bottomNav.selectedItemId = R.id.nav_lessons
            return
        }
        if (match == null) {
            toast("لا توجد دروس مضافة لمادة $subject")
            return
        }
        if (match.stage.isNotBlank()) store.selectedStage = match.stage
        store.selectedSubject = match.subject
        search.setText("")
        lessonsTab = "yt"
        if (section == "lessons") setLessonsTab("yt") else bottomNav.selectedItemId = R.id.nav_lessons
        refresh()
    }

    /** يحدّث قوائم الفيديوهات في الخلفية حتى يعمل البحث والعدّ. */
    private fun prefetch() {
        if (prefetching) return
        val stale = store.sources().filter {
            it.type != SourceType.VIDEO && store.cacheAgeMs(it.key) > 6 * 60 * 60 * 1000L
        }
        if (stale.isEmpty()) return
        prefetching = true
        lifecycleScope.launch {
            for (s in stale) runCatching { Repo.refresh(store, s) }
            prefetching = false
            refresh()
        }
    }

    private fun runSearch(q: String) {
        if (section != "lessons" || lessonsTab != "yt") return
        val query = q.trim()
        if (query.isEmpty()) {
            searchList.visibility = View.GONE
            mainContent.visibility = View.VISIBLE
            return
        }
        searchKeys.clear()
        val results = mutableListOf<Video>()
        for (s in store.sources()) {
            for (v in store.videosOf(s)) {
                if (v.title.contains(query, ignoreCase = true) && !searchKeys.containsKey(v.id)) {
                    searchKeys[v.id] = s.key
                    results.add(v)
                }
            }
        }
        searchAdapter.submit(results, store.watchCounts())
        mainContent.visibility = View.GONE
        searchList.visibility = View.VISIBLE
    }

    // ---------- القفل ----------

    private fun inLockTask(): Boolean {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
    }

    private fun applyLock() {
        try {
            if (store.lockScreen && !inLockTask()) startLockTask()
            if (!store.lockScreen && inLockTask()) stopLockTask()
        } catch (_: Exception) {
        }
    }

    private fun exitApp() {
        try {
            if (inLockTask()) stopLockTask()
        } catch (_: Exception) {
        }
        finishAffinity()
    }
}
