package com.winlator.store.xbox

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.winlator.store.StorePaths
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Xbox installs: `xodus-cli resolve-package` picks the PC package, `xodus-cli streaming` downloads it
 * with fresh licensing and reports NEXUS_PROGRESS lines. Games go to rootfs/xbox_games/<productId>,
 * which every container sees as Z:\xbox_games\<productId>. A game becomes installed only when the
 * backend reports completion and its MicrosoftGame.config names a PC executable.
 */
object XboxDownloads {
    /** Live progress, safe to read from the UI thread. */
    data class Progress(val pct: Int, val done: Long, val total: Long, val speedBps: Long, val etaSeconds: Long)

    interface Listener {
        fun onProgress(progress: Progress)
        fun onComplete(installed: XboxInstallState.Installed)
        fun onFailed(message: String)
        fun onCancelled()
    }

    private class Job(val fresh: Boolean, @Volatile var listener: Listener?) {
        val cancelled = AtomicBoolean(false)
        @Volatile var child: Xodus.Child? = null
    }

    private val jobs = ConcurrentHashMap<String, Job>()
    private val progress = ConcurrentHashMap<String, Progress>()
    private val main = Handler(Looper.getMainLooper())

    fun root(app: Context): File = StorePaths.storeDir(app, StorePaths.XBOX_DIR).apply { mkdirs() }
    fun folder(app: Context, id: String): File = File(root(app), id)

    @JvmStatic
    fun isRunning(id: String): Boolean = jobs.containsKey(id)

    @JvmStatic
    fun progress(id: String): Progress? = progress[id]

    fun setListener(id: String, listener: Listener?) {
        jobs[id]?.listener = listener
    }

    /** One PC package the offer contains (DLC and other kinds are left out). */
    data class PackageChoice(val contentId: String, val label: String, val json: JSONObject)

    /** The PC game packages of an offer. One means install straight away; several need the user to choose. */
    fun resolve(app: Context, game: XboxGame): List<PackageChoice> {
        val plan = Xodus.run(app, listOf("resolve-package", game.id, "--json", "--market", game.market))
        require(plan.getInt("schema") == 1 && plan.getString("rootProductId") == game.id)
        val choices = XboxCatalog.objects(plan.getJSONArray("choices"))
            .filter { it.optBoolean("supported") && it.optString("kind") == "Game" }
            .map { c ->
                PackageChoice(c.getString("contentId"),
                    listOf(c.optString("title"), c.optString("packageName"), c.optString("version"))
                        .filter { it.isNotBlank() && it != "null" }
                        .joinToString(" · ").ifBlank { c.getString("contentId") }, c)
            }
        check(choices.isNotEmpty()) { "This offer has no supported PC package." }
        return choices
    }

    /** Starts (or resumes, with the same folder) a download. Callbacks arrive on the main thread. */
    @JvmStatic
    fun start(app: Context, game: XboxGame, contentId: String, listener: Listener?) {
        require(contentId.matches(Regex("[a-fA-F0-9-]{36}"))) { "Select a PC game package before installing." }
        if (jobs.containsKey(game.id)) return
        val job = Job(!XboxInstallState.isInstalled(app, game.id), listener)
        jobs[game.id] = job
        progress[game.id] = Progress(0, 0, game.sizeBytes.coerceAtLeast(0), 0, -1)
        XboxDiag.log(app, "download start: ${game.id} fresh=${job.fresh}")
        Thread({
            try {
                check(!XboxRuntime.isActive(game.id)) { "Close this Xbox game before updating it." }
                check(XboxAccountStore.signedInAs(app) != null) { "Sign in to Xbox before installing." }
                val folder = folder(app, game.id)
                folder.mkdirs()
                var complete = false
                var sequence = -1L
                Xodus.start(app, listOf("streaming", game.id, folder.path, "--market", game.market,
                    "--progress-json", "--control-stdin", "--selected-content-id", contentId, "--parallel", "16")).use { process ->
                    job.child = process
                    val diagnostics = Xodus.diagnostics(app, process)
                    if (job.cancelled.get()) process.process.destroy()
                    process.process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (!line.startsWith("NEXUS_PROGRESS ")) return@forEach
                            val p = JSONObject(line.removePrefix("NEXUS_PROGRESS "))
                            if (p.optInt("schema") != 1 || p.optLong("sequence") <= sequence) return@forEach
                            sequence = p.getLong("sequence")
                            when (p.optString("phase")) {
                                "complete" -> complete = true
                                "downloading", "download", "transfer" -> {
                                    val done = p.optLong("completedBytes")
                                    val total = p.optLong("totalBytes").takeIf { it > 0 } ?: game.sizeBytes
                                    val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 99) else 0
                                    val rate = p.optLong("bytesPerSecond").coerceAtLeast(0L)
                                    val eta = if (rate > 0 && total > done) (total - done) / rate else -1L
                                    val value = Progress(pct, done, total, rate, eta)
                                    progress[game.id] = value
                                    val target = job.listener
                                    if (target != null) main.post { target.onProgress(value) }
                                }
                            }
                        }
                    }
                    check(process.process.waitFor(15, TimeUnit.SECONDS)) { "Xbox installer did not exit." }
                    diagnostics.join(2000)
                    if (job.cancelled.get()) return@use
                    val code = process.process.exitValue()
                    XboxDiag.log(app, "download ${game.id} exited $code complete=$complete")
                    check(code == 0 && complete) {
                        process.lastError ?: "Xbox download did not complete. Try again to resume with fresh licenses."
                    }
                }
                if (job.cancelled.get()) {
                    if (job.fresh) folder.deleteRecursively()
                    progress.remove(game.id)
                    val target = job.listener
                    if (target != null) main.post { target.onCancelled() }
                    return@Thread
                }
                val exe = XboxManifest.executable(folder)
                val info = XboxManifest.read(folder)
                val installed = XboxInstallState.Installed(game.id, game.title, folder.path, exe, info.version, contentId,
                    game.market, game.access, game.posterUrl, game.heroUrl, System.currentTimeMillis())
                XboxInstallState.put(app, installed)
                progress[game.id] = Progress(100, game.sizeBytes.coerceAtLeast(0), game.sizeBytes.coerceAtLeast(0), 0, 0)
                XboxDiag.log(app, "installed ${game.id} exe=${exe.substringAfterLast('/')} version=${info.version}")
                val target = job.listener
                if (target != null) main.post { target.onComplete(installed) }
            } catch (e: Exception) {
                XboxDiag.log(app, "download ${game.id} failed: ${e.javaClass.simpleName}")
                progress.remove(game.id)
                if (job.cancelled.get()) {
                    if (job.fresh) folder(app, game.id).deleteRecursively()
                    val target = job.listener
                    if (target != null) main.post { target.onCancelled() }
                } else {
                    val target = job.listener
                    if (target != null) main.post { target.onFailed(e.message ?: "Xbox download failed.") }
                }
            } finally {
                job.child = null
                jobs.remove(game.id)
            }
        }, "xbox-download-${game.id}").start()
    }

    /** Stops a download: asks the backend to pause (it keeps verified checkpoints), then ends it. */
    @JvmStatic
    fun cancel(id: String) {
        val job = jobs[id] ?: return
        job.cancelled.set(true)
        val process = job.child ?: return
        Thread({
            runCatching { process.send(JSONObject().put("schema", 1).put("command", "pause")) }
            Thread.sleep(1500)
            process.close()
        }, "xbox-download-stop").start()
    }

    /** Removes an installed game's files and records. */
    @JvmStatic
    fun uninstall(app: Context, id: String) {
        check(!XboxRuntime.isActive(id)) { "Close this Xbox game first." }
        val record = XboxInstallState.get(app, id)
        val dir = record?.let { File(it.folder) } ?: folder(app, id)
        val root = root(app)
        if (dir.canonicalPath.startsWith(root.canonicalPath + File.separator)) dir.deleteRecursively()
        XboxInstallState.remove(app, id)
        progress.remove(id)
        XboxDiag.log(app, "uninstalled $id")
    }
}
