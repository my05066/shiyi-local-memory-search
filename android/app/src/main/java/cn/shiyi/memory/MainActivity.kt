package cn.shiyi.memory

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.await
import cn.shiyi.memory.core.SearchFusion
import cn.shiyi.memory.data.IndexDb
import cn.shiyi.memory.index.IndexSchedule
import cn.shiyi.memory.index.IndexWatchService
import cn.shiyi.memory.index.MediaIndexer
import cn.shiyi.memory.index.WATCH_SERVICE_ENABLED
import cn.shiyi.memory.index.refreshBatteryWhitelist
import cn.shiyi.memory.index.requestBatteryWhitelist
import cn.shiyi.memory.model.ClipEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var query: EditText
    private lateinit var results: ResultAdapter
    private var currentSearch: Job? = null
    private var statusJob: Job? = null
    private var lastQuery = ""
    private var permissionBefore = false
    private var usingSamples = false
    private var immediate = emptyList<WorkInfo>()
    private var manual = emptyList<WorkInfo>()
    private var submittingIndex = false
    private var lastCompleted: WorkInfo? = null
    private var periodic = emptyList<WorkInfo>()
    private val preferences by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val watchNotificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && preferences.getBoolean(WATCH_SERVICE_ENABLED, false)) {
            Toast.makeText(this, "未允许通知。监听仍可运行，可在系统的活跃应用列表查看。", Toast.LENGTH_LONG).show()
        }
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scheduleAfterGrant()
        updateIntro()
        refreshCounts()
    }

    private fun checkGalleryOnResume() {
        if (submittingIndex) return
        submittingIndex = true
        lifecycleScope.launch {
            try {
                val query = WorkQuery.fromUniqueWorkNames(
                    listOf(IndexSchedule.ONCE, IndexSchedule.MANUAL, IndexSchedule.PERIODIC)
                )
                val work = WorkManager.getInstance(this@MainActivity).getWorkInfosFlow(query).first()
                val alreadyScheduled = work.any {
                    it.state == WorkInfo.State.RUNNING ||
                        (it.periodicityInfo == null && !it.state.isFinished)
                }
                if (!alreadyScheduled && MediaIndexer.canReadGallery(this@MainActivity)) {
                    IndexSchedule.scheduleImmediate(this@MainActivity).await()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                text(R.id.index_detail).apply {
                    visibility = View.VISIBLE
                    text = "暂时无法安排索引，请稍后重试。"
                }
            } finally {
                submittingIndex = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.setDecorFitsSystemWindowsIfSupported()
        findViewById<View>(R.id.screen).applyScreenInsets()
        usingSamples = savedInstanceState?.getBoolean("usingSamples") ?: false
        query = findViewById(R.id.query)
        results = ResultAdapter(lifecycleScope) { row -> startActivity(ViewerActivity.intent(this, row.media)) }
        findViewById<RecyclerView>(R.id.results).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            adapter = results
            itemAnimator = null
        }
        findViewById<View>(R.id.search).setOnClickListener { search(query.text.toString()) }
        query.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                search(query.text.toString())
                true
            } else false
        }
        for (id in listOf(R.id.example_python, R.id.example_lab, R.id.example_class, R.id.example_photo)) {
            findViewById<Button>(id).setOnClickListener {
                val text = (it as Button).text.toString()
                query.setText(text)
                search(text)
            }
        }
        findViewById<View>(R.id.grant).setOnClickListener {
            val storage = MediaIndexer.permission()
            if (preferences.getBoolean("asked", false) && !shouldShowRequestPermissionRationale(storage)) {
                startActivity(GuideActivity.settingsIntent(this))
            } else {
                preferences.edit().putBoolean("asked", true).apply()
                permission.launch(storage)
            }
        }
        findViewById<View>(R.id.use_samples).setOnClickListener {
            usingSamples = true
            updateIntro()
            schedule()
            findViewById<Button>(R.id.example_python).performClick()
        }
        findViewById<View>(R.id.delete_samples).setOnClickListener(::removeSamples)
        findViewById<View>(R.id.run_index).setOnClickListener { runIndex() }
        findViewById<Button>(R.id.battery_whitelist).setOnClickListener { requestBatteryWhitelist() }
        refreshBatteryWhitelist(R.id.battery_whitelist)
        setupIndexWatch()
        findViewById<View>(R.id.guide).setOnClickListener { startActivity(Intent(this, GuideActivity::class.java)) }
        observeIndex()
        permissionBefore = MediaIndexer.canReadGallery(this)
        schedule()
        checkModel()
        savedInstanceState?.getString("query")?.takeIf(String::isNotBlank)?.let(::search)
    }

    private fun setupIndexWatch() {
        val service = Intent(this, IndexWatchService::class.java)
        findViewById<Switch>(R.id.watch_service).apply {
            isChecked = preferences.getBoolean(WATCH_SERVICE_ENABLED, false)
            if (isChecked) startIndexWatch(service)
            setOnCheckedChangeListener { _, enabled ->
                preferences.edit().putBoolean(WATCH_SERVICE_ENABLED, enabled).apply()
                if (enabled) {
                    startIndexWatch(service)
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        watchNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                } else {
                    stopService(service)
                }
            }
        }
    }

    private fun startIndexWatch(service: Intent) {
        try {
            startForegroundService(service)
        } catch (_: IllegalStateException) {
            Toast.makeText(this, "系统暂时无法启动后台监听，请稍后重新打开拾忆。", Toast.LENGTH_SHORT).show()
        }
    }

    private fun android.view.Window.setDecorFitsSystemWindowsIfSupported() {
        if (android.os.Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
    }

    override fun onResume() {
        super.onResume()
        refreshBatteryWhitelist(R.id.battery_whitelist)
        val granted = MediaIndexer.canReadGallery(this)
        if (granted && !permissionBefore) scheduleAfterGrant()
        if (!granted && permissionBefore && lastQuery.isNotBlank()) search(lastQuery)
        permissionBefore = granted
        updateIntro()
        refreshCounts()
        if (granted) checkGalleryOnResume()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("query", lastQuery)
        outState.putBoolean("usingSamples", usingSamples)
        super.onSaveInstanceState(outState)
    }

    private fun scheduleAfterGrant() {
        if (!permissionBefore) schedule(true)
        permissionBefore = true
    }

    private fun schedule(afterGrant: Boolean = false) {
        try {
            IndexSchedule.scheduleAll(this, afterGrant)
        } catch (_: IllegalArgumentException) {
            text(R.id.index_detail).apply {
                visibility = View.VISIBLE
                text = "暂时无法安排索引，请稍后重试。"
            }
        }
    }

    private fun updateIntro() {
        val hasPermission = MediaIndexer.canReadGallery(this)
        findViewById<View>(R.id.intro).visibility = if (hasPermission) View.GONE else View.VISIBLE
        val removed = preferences.getBoolean(MediaIndexer.SAMPLES_REMOVED, false)
        val showSamples = usingSamples && !removed
        findViewById<View>(R.id.intro_copy).visibility = if (showSamples) View.GONE else View.VISIBLE
        findViewById<View>(R.id.use_samples).visibility = if (showSamples || removed) View.GONE else View.VISIBLE
        text(R.id.intro_title).text = if (showSamples) "当前使用示例相册" else "让拾忆认识你的相册"
    }

    private fun removeSamples(button: View) {
        button.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { MediaIndexer(applicationContext).removeSamples() }
                usingSamples = false
                Toast.makeText(this@MainActivity, "示例图片已删除", Toast.LENGTH_SHORT).show()
                updateIntro()
                refreshSearch()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(this@MainActivity, "暂时无法删除示例图片，请重试。", Toast.LENGTH_SHORT).show()
                refreshCounts()
            } finally {
                button.isEnabled = true
            }
        }
    }

    private fun checkModel() {
        lifecycleScope.launch {
            text(R.id.model_status).text = withContext(Dispatchers.IO) {
                try {
                    ClipEncoder.get(this@MainActivity)
                    "本地语义模型已就绪"
                } catch (failure: IllegalStateException) {
                    failure.message ?: "本地语义模型加载失败"
                }
            }
        }
    }

    private fun observeIndex() {
        val manager = WorkManager.getInstance(this)
        manager.getWorkInfosForUniqueWorkLiveData(IndexSchedule.ONCE).observe(this) {
            val previous = immediate
            immediate = it.orEmpty()
            onImmediateChanged(previous, immediate)
        }
        manager.getWorkInfosForUniqueWorkLiveData(IndexSchedule.MANUAL).observe(this) {
            val previous = manual
            manual = it.orEmpty()
            onImmediateChanged(previous, manual)
        }
        manager.getWorkInfosForUniqueWorkLiveData(IndexSchedule.PERIODIC).observe(this) {
            val finished = periodic.any { item -> item.state == WorkInfo.State.RUNNING } &&
                it.orEmpty().none { item -> item.state == WorkInfo.State.RUNNING }
            periodic = it.orEmpty()
            renderProgress()
            if (finished) refreshSearch()
        }
    }

    private fun onImmediateChanged(previous: List<WorkInfo>, current: List<WorkInfo>) {
        val unfinished = previous.filter { !it.state.isFinished }.map { it.id }.toSet()
        val completed = current.filter { it.state.isFinished && it.id in unfinished }
        val latest = completed.lastOrNull() ?: current.lastOrNull { it.state.isFinished }
        if (completed.isNotEmpty() || lastCompleted == null) lastCompleted = latest
        renderProgress()
        if (completed.isNotEmpty()) {
            if (completed.any { it.state == WorkInfo.State.SUCCEEDED }) checkModel()
            refreshSearch()
        }
    }

    private fun activeIndex() = (manual + immediate + periodic).firstOrNull { it.state == WorkInfo.State.RUNNING }

    private fun batteryStatus(): String {
        val percent = getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (percent != null && percent in 0..100) "当前电量 $percent%" else "当前电量未知"
    }

    private fun runIndex() {
        val active = activeIndex()
        if (active != null) {
            val total = active.progress.getInt("total", 0)
            val done = active.progress.getInt("done", 0)
            val message = if (total > 0) "正在索引第 ${(done + 1).coerceAtMost(total)} / $total 张"
                else "正在准备图片索引…"
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            return
        }
        if (submittingIndex || manual.any { !it.state.isFinished }) {
            Toast.makeText(this, "正在等待系统安排索引（${batteryStatus()}）。", Toast.LENGTH_SHORT).show()
            return
        }

        val automaticQueued = immediate.any { !it.state.isFinished }
        submittingIndex = true
        lifecycleScope.launch {
            try {
                IndexSchedule.scheduleImmediate(this@MainActivity).await()
                val message = if (automaticQueued) "正在等待系统安排索引（${batteryStatus()}）。" else "开始索引相册…"
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(this@MainActivity, "暂时无法安排索引，请稍后重试。", Toast.LENGTH_SHORT).show()
            } finally {
                submittingIndex = false
            }
        }
    }

    private fun refreshSearch() {
        refreshCounts()
        if (lastQuery.isNotBlank()) search(lastQuery, automatic = true)
    }

    private fun renderProgress() {
        val active = activeIndex()
        val waiting = manual + immediate
        val progress = findViewById<ProgressBar>(R.id.progress)
        val total = active?.progress?.getInt("total", 0) ?: 0
        val done = active?.progress?.getInt("done", 0) ?: 0
        progress.visibility = if (active == null) View.GONE else View.VISIBLE
        progress.isIndeterminate = total == 0
        progress.max = total.coerceAtLeast(1)
        progress.progress = done
        val latest = lastCompleted
        val detail = when {
            active != null && total > 0 -> "已处理 $done / $total 张  ${active.progress.getString("name").orEmpty()}"
            active != null -> "正在准备图片索引…"
            waiting.any { it.state == WorkInfo.State.ENQUEUED } -> "索引已排队，等待系统安排（${batteryStatus()}）。"
            waiting.any { it.state == WorkInfo.State.BLOCKED } -> "索引被系统暂缓（${batteryStatus()}），稍后会自动开始。"
            latest?.state == WorkInfo.State.FAILED -> latest.outputData.getString("message").orEmpty()
            else -> (latest?.outputData?.getInt("skipped", 0) ?: 0).takeIf { it > 0 }
                ?.let { "$it 张图片暂时无法读取，下次索引会重试。" }.orEmpty()
        }
        text(R.id.index_detail).apply {
            text = detail
            visibility = if (detail.isBlank()) View.GONE else View.VISIBLE
        }
    }

    private fun refreshCounts() {
        statusJob?.cancel()
        statusJob = lifecycleScope.launch {
            try {
                val (summary, samples) = withContext(Dispatchers.IO) {
                    val granted = MediaIndexer.canReadGallery(this@MainActivity)
                    val db = IndexDb.get(this@MainActivity)
                    val samples = db.count(includeGallery = false)
                    val count = if (granted) db.count(includeGallery = true) else samples
                    val total = MediaIndexer(this@MainActivity).galleryCount()
                    val includesSamples = if (samples > 0 && total != null) "（含示例）" else ""
                    val galleryTotal = if (total == null) "" else " · 相册共 $total 张"
                    "已索引 $count 张$includesSamples$galleryTotal" to samples
                }
                text(R.id.counts).text = summary
                findViewById<View>(R.id.delete_samples).visibility = if (samples > 0) View.VISIBLE else View.GONE
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                text(R.id.counts).text = "暂时无法读取索引数量。"
            }
        }
    }

    private fun search(value: String, automatic: Boolean = false) {
        val term = value.trim()
        if (term.isEmpty()) {
            query.error = "请输入记得的文字或画面线索"
            return
        }
        lastQuery = term
        if (!automatic) {
            query.clearFocus()
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(query.windowToken, 0)
        }
        currentSearch?.cancel()
        currentSearch = lifecycleScope.launch {
            showMessage("正在查找相关图片…")
            try {
                val hits = withContext(Dispatchers.IO) {
                    val embedding = ClipEncoder.get(this@MainActivity).encodeText(term)
                    val items = IndexDb.get(this@MainActivity).searchItems(MediaIndexer.canReadGallery(this@MainActivity))
                    val byId = items.associateBy { it.candidate.sourceId }
                    SearchFusion.search(term, items.map { it.candidate }, embedding, limit = 16).map {
                        ResultRow(byId.getValue(it.candidate.sourceId).media, it.score)
                    }
                }
                text(R.id.model_status).text = "本地语义模型已就绪"
                results.submitList(hits)
                text(R.id.results_title).text = if (hits.isEmpty()) "搜索结果" else "搜索结果 · ${hits.size} 张"
                if (hits.isEmpty()) {
                    val indexing = activeIndex() != null || (manual + immediate).any { !it.state.isFinished }
                    val message = if (indexing) {
                        "图片正在整理，索引完成后会自动更新结果。"
                    } else {
                        "没有找到相关图片。可以换一个画面线索，或试试截图里写着的词。"
                    }
                    showMessage(message)
                } else {
                    findViewById<View>(R.id.message).visibility = View.GONE
                }
                if (!automatic) findViewById<View>(R.id.screen).post {
                    val title = findViewById<View>(R.id.results_title)
                    (findViewById<View>(R.id.screen) as android.widget.ScrollView).smoothScrollTo(0, title.top)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                checkModel()
                showMessage(if (failure is IllegalStateException && failure.message?.startsWith("本地语义模型") == true)
                    failure.message.orEmpty() else "这次搜索没有完成，请再试一次。")
            }
        }
    }

    private fun showMessage(message: String) {
        results.submitList(emptyList())
        text(R.id.results_title).text = "搜索结果"
        text(R.id.empty).text = message
        findViewById<View>(R.id.message).visibility = View.VISIBLE
    }

    private fun text(id: Int) = findViewById<TextView>(id)
}
