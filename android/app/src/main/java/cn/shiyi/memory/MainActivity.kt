package cn.shiyi.memory

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.work.WorkInfo
import androidx.work.WorkManager
import cn.shiyi.memory.core.SearchFusion
import cn.shiyi.memory.data.IndexDb
import cn.shiyi.memory.index.IndexSchedule
import cn.shiyi.memory.index.MediaIndexer
import cn.shiyi.memory.model.ClipEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private var periodic = emptyList<WorkInfo>()
    private val preferences by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scheduleAfterGrant()
        updateIntro()
        refreshCounts()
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
        findViewById<View>(R.id.run_index).setOnClickListener { schedule() }
        findViewById<View>(R.id.guide).setOnClickListener { startActivity(Intent(this, GuideActivity::class.java)) }
        observeIndex()
        permissionBefore = MediaIndexer.canReadGallery(this)
        schedule()
        checkModel()
        savedInstanceState?.getString("query")?.takeIf(String::isNotBlank)?.let(::search)
    }

    private fun android.view.Window.setDecorFitsSystemWindowsIfSupported() {
        if (android.os.Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
    }

    override fun onResume() {
        super.onResume()
        val granted = MediaIndexer.canReadGallery(this)
        if (granted && !permissionBefore) scheduleAfterGrant()
        if (!granted && permissionBefore && lastQuery.isNotBlank()) search(lastQuery)
        permissionBefore = granted
        updateIntro()
        refreshCounts()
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
        findViewById<View>(R.id.intro_copy).visibility = if (usingSamples) View.GONE else View.VISIBLE
        findViewById<View>(R.id.use_samples).visibility = if (usingSamples) View.GONE else View.VISIBLE
        text(R.id.intro_title).text = if (usingSamples) "当前使用示例相册" else "让拾忆认识你的相册"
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
            val finished = immediate.any { item -> !item.state.isFinished } && it.orEmpty().all { item -> item.state.isFinished }
            immediate = it.orEmpty()
            renderProgress()
            if (finished) {
                if (it.orEmpty().any { item -> item.state == WorkInfo.State.SUCCEEDED }) checkModel()
                refreshSearch()
            }
        }
        manager.getWorkInfosForUniqueWorkLiveData(IndexSchedule.PERIODIC).observe(this) {
            val finished = periodic.any { item -> item.state == WorkInfo.State.RUNNING } &&
                it.orEmpty().none { item -> item.state == WorkInfo.State.RUNNING }
            periodic = it.orEmpty()
            renderProgress()
            if (finished) refreshSearch()
        }
    }

    private fun refreshSearch() {
        refreshCounts()
        if (lastQuery.isNotBlank()) search(lastQuery, automatic = true)
    }

    private fun renderProgress() {
        val active = (immediate + periodic).firstOrNull { it.state == WorkInfo.State.RUNNING }
        val queued = immediate.any { !it.state.isFinished }
        val progress = findViewById<ProgressBar>(R.id.progress)
        val total = active?.progress?.getInt("total", 0) ?: 0
        val done = active?.progress?.getInt("done", 0) ?: 0
        progress.visibility = if (active == null) View.GONE else View.VISIBLE
        progress.isIndeterminate = total == 0
        progress.max = total.coerceAtLeast(1)
        progress.progress = done
        findViewById<View>(R.id.run_index).isEnabled = !queued && active == null
        val latest = immediate.lastOrNull()
        val detail = when {
            active != null && total > 0 -> "已处理 $done / $total 张  ${active.progress.getString("name").orEmpty()}"
            active != null -> "正在准备图片索引…"
            queued -> "索引已排队，将在电量充足时开始。"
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
            text(R.id.counts).text = withContext(Dispatchers.IO) {
                try {
                    val granted = MediaIndexer.canReadGallery(this@MainActivity)
                    val count = IndexDb.get(this@MainActivity).count(granted)
                    val total = MediaIndexer(this@MainActivity).galleryCount()
                    if (total == null) "已索引 $count 张" else "已索引 $count 张（含示例） · 相册共 $total 张"
                } catch (_: Exception) {
                    "暂时无法读取索引数量。"
                }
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
                    SearchFusion.search(term, items.map { it.candidate }, embedding, limit = 30).map {
                        ResultRow(byId.getValue(it.candidate.sourceId).media, it.score)
                    }
                }
                text(R.id.model_status).text = "本地语义模型已就绪"
                results.submitList(hits)
                text(R.id.results_title).text = if (hits.isEmpty()) "搜索结果" else "搜索结果 · ${hits.size} 张"
                if (hits.isEmpty()) showMessage(if ((immediate + periodic).any { it.state == WorkInfo.State.RUNNING } ||
                    immediate.any { !it.state.isFinished }) "图片正在整理，索引完成后会自动更新结果。"
                    else "没有找到相关图片。可以换一个画面线索，或试试截图里写着的词。")
                else findViewById<View>(R.id.message).visibility = View.GONE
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
