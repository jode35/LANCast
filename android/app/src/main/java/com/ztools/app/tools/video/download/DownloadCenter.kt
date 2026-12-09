package com.ztools.app.tools.video.download

import android.content.Context
import com.ztools.app.core.Kind
import com.ztools.app.core.Option
import com.ztools.app.core.Prefs
import com.ztools.app.core.Storage
import com.ztools.app.core.Txt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

enum class DlState { QUEUED, RUNNING, DONE, FAILED, CANCELED }

data class DlTask(
    val id: String,
    val title: String,
    val label: String,
    val kind: Kind,
    val state: DlState = DlState.QUEUED,
    /** 0..1；负数表示进度未知 */
    val progress: Float = -1f,
    val message: String = "",
    val uri: String? = null,
    val mime: String = "",
    val platform: String = "",
    val opt: Option? = null,
)

/** 全局下载队列：最多同时下载 2 个，状态通过 StateFlow 暴露给界面与前台通知 */
object DownloadCenter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 没有独立的 Application 类做初始化：enqueue/retry 传进来的 Context 在这里存一份给 runTask 用。 */
    private var appCtx: Context? = null
    private val gate = Semaphore(2)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val counter = AtomicInteger(0)

    private val _tasks = MutableStateFlow(loadDone())
    val tasks: StateFlow<List<DlTask>> = _tasks.asStateFlow()

    private fun patch(id: String, f: (DlTask) -> DlTask) {
        _tasks.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    fun enqueue(ctx: Context, platform: String, title: String, opt: Option) {
        appCtx = ctx.applicationContext
        val id = "z" + System.currentTimeMillis() + "_" + counter.incrementAndGet()
        val task = DlTask(id = id, title = title, label = opt.label, kind = opt.kind, platform = platform, opt = opt)
        _tasks.update { listOf(task) + it }
        DownloadService.start(ctx.applicationContext)
        val job = scope.launch { gate.withPermit { runTask(id, title, opt) } }
        jobs[id] = job
        job.invokeOnCompletion { jobs.remove(id) }
    }

    fun cancel(id: String) {
        jobs[id]?.cancel()
        patch(id) {
            if (it.state == DlState.QUEUED || it.state == DlState.RUNNING) {
                it.copy(state = DlState.CANCELED, message = "已取消")
            } else {
                it
            }
        }
    }

    fun remove(id: String) {
        cancel(id)
        _tasks.update { list -> list.filter { it.id != id } }
        persist()
    }

    fun retry(ctx: Context, task: DlTask) {
        appCtx = ctx.applicationContext
        val o = task.opt ?: return
        remove(task.id)
        enqueue(ctx, task.platform, task.title, o)
    }

    private fun buildName(title: String, opt: Option, ext: String): String {
        val base = Txt.fileSafe(title, 60)
        val suffix = if (opt.kind == Kind.IMAGE && opt.index > 0) "_" + opt.index else ""
        return "$base$suffix.$ext"
    }

    private suspend fun direct(
        id: String,
        url: String,
        headers: Map<String, String>,
        dest: File,
        kind: Kind,
    ): Pair<File, String> {
        val out = DirectDownloader.download(url, headers, dest, kind) { done, total ->
            val p = if (total > 0) done.toFloat() / total.toFloat() else -1f
            val msg = "下载中 " + Txt.fmtSize(done) + (if (total > 0) " / " + Txt.fmtSize(total) else "")
            patch(id) { it.copy(progress = p, message = msg) }
        }
        return Pair(out.file, out.ext)
    }

    private suspend fun runTask(id: String, title: String, opt: Option) {
        val app = appCtx ?: return
        val dir = File(app.cacheDir, "dl")
        dir.mkdirs()
        patch(id) { it.copy(state = DlState.RUNNING, message = "准备中…", progress = -1f) }
        try {
            val result = direct(id, opt.url, opt.headers, File(dir, "$id.tmp"), opt.kind)
            val file = result.first
            val ext = result.second

            patch(id) { it.copy(message = "保存到相册…", progress = 1f) }
            val mime = Storage.mimeOf(ext, opt.kind)
            val uri = Storage.save(app, file, buildName(title, opt, ext), mime, opt.kind)
            file.delete()
            patch(id) {
                it.copy(
                    state = DlState.DONE, progress = 1f,
                    message = "已保存到 " + Storage.folderLabel(opt.kind),
                    uri = uri.toString(), mime = mime,
                )
            }
            persist()
        } catch (e: CancellationException) {
            patch(id) { it.copy(state = DlState.CANCELED, message = "已取消") }
            cleanup(dir, id)
            throw e
        } catch (e: Throwable) {
            patch(id) { it.copy(state = DlState.FAILED, progress = -1f, message = e.message ?: e.toString()) }
            cleanup(dir, id)
        }
    }

    private fun cleanup(dir: File, id: String) {
        dir.listFiles { f -> f.name.startsWith(id) }?.forEach { it.delete() }
    }

    // ---- 已完成记录的持久化（只保存最近 60 条） ----

    private fun persist() {
        val arr = JSONArray()
        for (t in _tasks.value.filter { it.state == DlState.DONE && it.uri != null }.take(60)) {
            val o = JSONObject()
            o.put("id", t.id)
            o.put("title", t.title)
            o.put("label", t.label)
            o.put("kind", t.kind.name)
            o.put("uri", t.uri)
            o.put("mime", t.mime)
            o.put("msg", t.message)
            arr.put(o)
        }
        Prefs.doneTasks = arr.toString()
    }

    private fun loadDone(): List<DlTask> {
        val out = ArrayList<DlTask>()
        try {
            val arr = JSONArray(Prefs.doneTasks)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    DlTask(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        label = o.optString("label"),
                        kind = try { Kind.valueOf(o.optString("kind")) } catch (e: Exception) { Kind.VIDEO },
                        state = DlState.DONE,
                        progress = 1f,
                        message = o.optString("msg"),
                        uri = o.optString("uri"),
                        mime = o.optString("mime"),
                    )
                )
            }
        } catch (e: Exception) {
            // 记录损坏则忽略
        }
        return out
    }
}
