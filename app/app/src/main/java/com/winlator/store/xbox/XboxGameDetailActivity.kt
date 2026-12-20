package com.winlator.store.xbox

import com.winlator.ControllerActivity
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.winlator.R
import com.winlator.store.StarLaunchBridge
import java.io.File

/**
 * One Xbox PC game: Install (with a package choice when the offer has several PC packages), progress,
 * Add to Games (a shortcut in a container of the user's choice), Update / verify and Uninstall.
 * Playing goes through the shortcut: each launch prepares a licensed launch view inside the Wine session.
 */
class XboxGameDetailActivity : ControllerActivity() {
    private lateinit var game: XboxGame
    private var installed: XboxInstallState.Installed? = null
    private var downloading = false

    private lateinit var cover: ImageView
    private lateinit var titleView: TextView
    private lateinit var statusView: TextView
    private lateinit var metaView: TextView
    private lateinit var descriptionView: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var progressView: TextView
    private lateinit var primary: Button
    private lateinit var updateButton: Button
    private lateinit var uninstallButton: Button
    private lateinit var storeButton: Button
    private val main = Handler(Looper.getMainLooper())

    private val listener = object : XboxDownloads.Listener {
        override fun onProgress(progress: XboxDownloads.Progress) {
            if (!downloading) return
            progressBar.visibility = View.VISIBLE
            progressBar.progress = progress.pct
            val total = if (progress.total > 0) Formatter.formatShortFileSize(this@XboxGameDetailActivity, progress.total) else "?"
            val done = Formatter.formatShortFileSize(this@XboxGameDetailActivity, progress.done)
            val speed = if (progress.speedBps > 0) Formatter.formatShortFileSize(this@XboxGameDetailActivity, progress.speedBps) + "/s" else ""
            progressView.text = getString(R.string.xbox_download_progress, progress.pct, done, total, speed)
            progressView.visibility = View.VISIBLE
        }

        override fun onComplete(installed: XboxInstallState.Installed) {
            downloading = false
            this@XboxGameDetailActivity.installed = installed
            main.post {
                refresh()
                Toast.makeText(this@XboxGameDetailActivity, R.string.xbox_install_complete, Toast.LENGTH_LONG).show()
            }
        }

        override fun onFailed(message: String) {
            downloading = false
            main.post {
                refresh()
                Toast.makeText(this@XboxGameDetailActivity,
                    getString(R.string.xbox_download_failed, message), Toast.LENGTH_LONG).show()
            }
        }

        override fun onCancelled() {
            downloading = false
            main.post {
                refresh()
                Toast.makeText(this@XboxGameDetailActivity, R.string.store_download_cancelled, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = intent
        game = XboxGame(
            intent.getStringExtra("id").orEmpty(),
            intent.getStringExtra("title").orEmpty(),
            intent.getStringExtra("hero"),
            intent.getStringExtra("poster"),
            intent.getStringExtra("publisher").orEmpty(),
            intent.getStringExtra("developer").orEmpty(),
            intent.getStringExtra("description").orEmpty(),
            intent.getLongExtra("size", 0L),
            intent.getStringExtra("market") ?: Xodus.market(),
            intent.getStringExtra("access").orEmpty(),
            intent.getBooleanExtra("pc", true),
            intent.getBooleanExtra("cloud", false),
            intent.getStringExtra("cloudId"),
        )
        buildUi()
        if (XboxDownloads.isRunning(game.id)) {
            downloading = true
            XboxDownloads.setListener(game.id, listener)
            XboxDownloads.progress(game.id)?.let(listener::onProgress)
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        if (XboxDownloads.isRunning(game.id)) XboxDownloads.setListener(game.id, null)
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = ScrollView(this)
        root.setBackgroundColor(0xFF0D0D0D.toInt())
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(16), dp(16), dp(16), dp(24))
        root.addView(content, ViewGroup.LayoutParams(-1, -2))

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val back = Button(this)
        back.text = "←"
        back.setOnClickListener { finish() }
        header.addView(back, LinearLayout.LayoutParams(dp(48), dp(44)))
        content.addView(header)

        cover = ImageView(this)
        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        content.addView(cover, LinearLayout.LayoutParams(-1, dp(200)))

        titleView = TextView(this)
        titleView.setTextSize(24f)
        titleView.setTextColor(0xFFFFFFFF.toInt())
        titleView.setTypeface(null, Typeface.BOLD)
        val titleLp = LinearLayout.LayoutParams(-1, -2)
        titleLp.topMargin = dp(12)
        content.addView(titleView, titleLp)

        statusView = TextView(this)
        statusView.setTextSize(13f)
        statusView.setTextColor(0xFF9CCC65.toInt())
        val statusLp = LinearLayout.LayoutParams(-1, -2)
        statusLp.topMargin = dp(6)
        content.addView(statusView, statusLp)

        metaView = TextView(this)
        metaView.setTextSize(12f)
        metaView.setTextColor(0xFFAAAAAA.toInt())
        val metaLp = LinearLayout.LayoutParams(-1, -2)
        metaLp.topMargin = dp(4)
        content.addView(metaView, metaLp)

        val buttons = LinearLayout(this)
        buttons.orientation = LinearLayout.VERTICAL
        val buttonsLp = LinearLayout.LayoutParams(-1, -2)
        buttonsLp.topMargin = dp(14)
        content.addView(buttons, buttonsLp)

        primary = Button(this)
        primary.setTextColor(0xFFFFFFFF.toInt())
        primary.setBackgroundColor(0xFF107C10.toInt())
        primary.setOnClickListener { primaryAction() }
        buttons.addView(primary, LinearLayout.LayoutParams(-1, dp(48)))

        updateButton = Button(this)
        updateButton.setText(R.string.xbox_update_verify)
        updateButton.setOnClickListener { update() }
        val updateLp = LinearLayout.LayoutParams(-1, dp(44))
        updateLp.topMargin = dp(8)
        buttons.addView(updateButton, updateLp)

        uninstallButton = Button(this)
        uninstallButton.setText(R.string.store_uninstall)
        uninstallButton.setBackgroundColor(0xFF444444.toInt())
        uninstallButton.setTextColor(0xFFFFFFFF.toInt())
        uninstallButton.setOnClickListener { confirmUninstall() }
        val uninstallLp = LinearLayout.LayoutParams(-1, dp(44))
        uninstallLp.topMargin = dp(8)
        buttons.addView(uninstallButton, uninstallLp)

        storeButton = Button(this)
        storeButton.setText(R.string.xbox_view_in_store)
        storeButton.setBackgroundColor(0xFF333333.toInt())
        storeButton.setTextColor(0xFFFFFFFF.toInt())
        storeButton.setOnClickListener {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(game.storeUrl))) }
        }
        val storeLp = LinearLayout.LayoutParams(-1, dp(44))
        storeLp.topMargin = dp(8)
        buttons.addView(storeButton, storeLp)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progressBar.max = 100
        val barLp = LinearLayout.LayoutParams(-1, dp(10))
        barLp.topMargin = dp(14)
        content.addView(progressBar, barLp)

        progressView = TextView(this)
        progressView.setTextSize(12f)
        progressView.setTextColor(0xFFCCCCCC.toInt())
        val progressLp = LinearLayout.LayoutParams(-1, -2)
        progressLp.topMargin = dp(6)
        content.addView(progressView, progressLp)

        val how = TextView(this)
        how.setText(R.string.xbox_how_it_runs)
        how.setTextSize(12f)
        how.setTextColor(0xFFAAAAAA.toInt())
        val howLp = LinearLayout.LayoutParams(-1, -2)
        howLp.topMargin = dp(16)
        content.addView(how, howLp)

        descriptionView = TextView(this)
        descriptionView.setTextSize(13f)
        descriptionView.setTextColor(0xFFCCCCCC.toInt())
        val descLp = LinearLayout.LayoutParams(-1, -2)
        descLp.topMargin = dp(14)
        content.addView(descriptionView, descLp)

        setContentView(root)
        titleView.text = game.title
        cover.visibility = if (game.heroUrl.isNullOrBlank() && game.posterUrl.isNullOrBlank()) View.GONE else View.VISIBLE
        XboxImages.load(game.heroUrl ?: game.posterUrl, cover, android.R.color.darker_gray)
        val meta = ArrayList<String>()
        if (game.developer.isNotBlank()) meta.add(game.developer)
        if (game.publisher.isNotBlank() && game.publisher != game.developer) meta.add(game.publisher)
        if (game.sizeBytes > 0) meta.add(Formatter.formatShortFileSize(this, game.sizeBytes))
        meta.add(getString(R.string.xbox_product_id, game.id))
        metaView.text = meta.joinToString(" · ")
        descriptionView.text = game.description
        descriptionView.visibility = if (game.description.isBlank()) View.GONE else View.VISIBLE
    }

    private fun refresh() {
        installed = runCatching {
            XboxInstallState.get(this, game.id)?.takeIf { File(it.folder, it.exe).isFile }
        }.getOrNull()
        progressBar.visibility = if (downloading) View.VISIBLE else View.GONE
        progressView.visibility = if (downloading) View.VISIBLE else View.GONE
        updateButton.visibility = if (installed != null && !downloading) View.VISIBLE else View.GONE
        uninstallButton.visibility = if (installed != null && !downloading) View.VISIBLE else View.GONE
        storeButton.visibility = if (game.access.isEmpty() && !downloading) View.VISIBLE else View.GONE

        primary.isEnabled = true
        when {
            downloading -> {
                primary.setText(R.string.store_cancel)
                primary.setBackgroundColor(0xFF8B1A1A.toInt())
            }
            installed != null -> {
                primary.setText(R.string.store_add_launcher)
                primary.setBackgroundColor(0xFF107C10.toInt())
            }
            game.access.isEmpty() -> {
                primary.setText(R.string.xbox_not_in_library)
                primary.isEnabled = false
                primary.setBackgroundColor(0xFF333333.toInt())
            }
            !game.pc -> {
                primary.setText(R.string.xbox_pc_only)
                primary.isEnabled = false
                primary.setBackgroundColor(0xFF333333.toInt())
            }
            else -> {
                primary.setText(R.string.store_install)
                primary.setBackgroundColor(0xFF107C10.toInt())
            }
        }

        val status = when {
            installed != null -> getString(R.string.xbox_installed_version, installed!!.exe.substringAfterLast('/'),
                installed!!.version.takeIf { it.isNotBlank() }?.let { " · v$it" } ?: "")
            game.gamePass -> if (game.pc) getString(R.string.xbox_in_pc_game_pass) else getString(R.string.xbox_not_in_library)
            game.owned -> getString(R.string.xbox_owned)
            else -> getString(R.string.xbox_not_in_library)
        }
        statusView.text = status
    }

    private fun primaryAction() {
        when {
            downloading -> XboxDownloads.cancel(game.id)
            installed != null -> addToGames()
            game.access.isEmpty() -> Unit
            !game.pc -> Unit
            else -> install()
        }
    }

    private fun install() {
        if (game.access.isEmpty()) return
        statusView.text = getString(R.string.xbox_checking_package)
        Thread({
            val choices = runCatching { XboxDownloads.resolve(applicationContext, game) }
            runOnUiThread {
                choices.onFailure {
                    statusView.text = getString(R.string.store_error, it.message ?: "")
                }.onSuccess { list ->
                    if (list.size == 1) {
                        startDownload(list.single().contentId)
                    } else {
                        com.winlator.widget.ControllerAlertDialogBuilder(this)
                            .setTitle(R.string.xbox_package_choice)
                            .setItems(list.map { it.label }.toTypedArray()) { _, which ->
                                startDownload(list[which].contentId)
                            }
                            .setNegativeButton(R.string.store_cancel, null)
                            .show()
                    }
                }
            }
        }, "xbox-resolve-package").start()
    }

    private fun startDownload(contentId: String) {
        downloading = true
        refresh()
        progressBar.progress = 0
        progressView.text = getString(R.string.store_downloading)
        runCatching {
            XboxDownloads.start(applicationContext, game, contentId, listener)
            XboxDownloads.setListener(game.id, listener)
        }.onFailure {
            downloading = false
            refresh()
            Toast.makeText(this, getString(R.string.store_error, it.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    private fun update() {
        val record = installed ?: return
        val source = if (record.contentId.isBlank()) game else game.copy(
            market = record.market,
            access = record.access.ifBlank { game.access },
        )
        if (record.contentId.isBlank()) {
            install()
            return
        }
        downloading = true
        refresh()
        runCatching {
            XboxDownloads.start(applicationContext, source, record.contentId, listener)
            XboxDownloads.setListener(game.id, listener)
        }.onFailure {
            downloading = false
            refresh()
            Toast.makeText(this, getString(R.string.store_error, it.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    private fun addToGames() {
        val record = installed ?: return
        val exe = File(record.folder, record.exe).path
        val extras = HashMap<String, String>()
        extras["storeSource"] = "xbox"
        extras["xboxProductId"] = game.id
        StarLaunchBridge.addToLauncher(this, game.title, exe, game.posterUrl ?: game.heroUrl, extras)
    }

    private fun confirmUninstall() {
        com.winlator.widget.ControllerAlertDialogBuilder(this)
            .setTitle(getString(R.string.xbox_uninstall_title, game.title))
            .setMessage(R.string.xbox_uninstall_message)
            .setPositiveButton(R.string.store_uninstall) { _, _ ->
                Thread({
                    val result = runCatching { XboxDownloads.uninstall(applicationContext, game.id) }
                    runOnUiThread {
                        downloading = false
                        refresh()
                        result.onFailure {
                            Toast.makeText(this, getString(R.string.store_error, it.message ?: ""), Toast.LENGTH_LONG).show()
                        }
                    }
                }, "xbox-uninstall").start()
            }
            .setNegativeButton(R.string.store_cancel, null)
            .show()
    }

    companion object {
        fun intent(context: Context, game: XboxGame): Intent = Intent(context, XboxGameDetailActivity::class.java)
            .putExtra("id", game.id)
            .putExtra("title", game.title)
            .putExtra("hero", game.heroUrl)
            .putExtra("poster", game.posterUrl)
            .putExtra("publisher", game.publisher)
            .putExtra("developer", game.developer)
            .putExtra("description", game.description)
            .putExtra("size", game.sizeBytes)
            .putExtra("market", game.market)
            .putExtra("access", game.access)
            .putExtra("pc", game.pc)
            .putExtra("cloud", game.cloud)
            .putExtra("cloudId", game.cloudId)
    }
}
