package com.winlator.store.xbox

import com.winlator.ControllerActivity
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.winlator.R

/**
 * The Xbox library and Microsoft Store search. The library lists the PC games the signed-in account
 * owns or has through PC Game Pass; searching queries the Microsoft Store catalog.
 */
class XboxGamesActivity : ControllerActivity() {
    private lateinit var accountView: TextView
    private lateinit var statusView: TextView
    private lateinit var searchField: EditText
    private lateinit var listView: ListView
    private val adapter = GameAdapter()

    private var library: List<XboxGame> = emptyList()
    private var results: List<XboxGame>? = null
    private var access: Map<String, String> = emptyMap()
    private var installed: Set<String> = emptySet()
    private var syncing = false
    private var searching = false
    private var market: String = Xodus.market()
    private lateinit var account: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        account = runCatching { XboxAccountStore.signedInAs(this) }.getOrNull() ?: run {
            Toast.makeText(this, R.string.xbox_login_required, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF0D0D0D.toInt())

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val headerPad = dp(12)
        header.setPadding(headerPad, headerPad, headerPad, headerPad)

        val back = Button(this)
        back.text = "←"
        back.setOnClickListener { finish() }
        header.addView(back, LinearLayout.LayoutParams(dp(48), dp(44)))

        val title = TextView(this)
        title.setText(R.string.xbox_title)
        title.setTextSize(20f)
        title.setTextColor(0xFFFFFFFF.toInt())
        title.setTypeface(null, Typeface.BOLD)
        val titleLp = LinearLayout.LayoutParams(0, -2, 1f)
        titleLp.leftMargin = dp(8)
        header.addView(title, titleLp)

        accountView = TextView(this)
        accountView.setTextSize(12f)
        accountView.setTextColor(0xFF9CCC65.toInt())
        header.addView(accountView, LinearLayout.LayoutParams(-2, -2))

        val refresh = Button(this)
        refresh.setText(R.string.xbox_refresh)
        refresh.setOnClickListener { sync(true) }
        val refreshLp = LinearLayout.LayoutParams(-2, dp(44))
        refreshLp.leftMargin = dp(8)
        header.addView(refresh, refreshLp)
        root.addView(header)

        val searchRow = LinearLayout(this)
        searchRow.orientation = LinearLayout.HORIZONTAL
        searchRow.gravity = Gravity.CENTER_VERTICAL
        searchRow.setPadding(headerPad, 0, headerPad, dp(4))

        searchField = EditText(this)
        searchField.setSingleLine(true)
        searchField.setHint(R.string.xbox_search_hint)
        searchField.setTextSize(14f)
        searchField.setTextColor(0xFFFFFFFF.toInt())
        searchField.setHintTextColor(0xFF888888.toInt())
        searchRow.addView(searchField, LinearLayout.LayoutParams(0, dp(44), 1f))

        val search = Button(this)
        search.setText(R.string.xbox_search_store)
        search.setOnClickListener { searchStore() }
        searchRow.addView(search, LinearLayout.LayoutParams(-2, dp(44)))

        val libraryButton = Button(this)
        libraryButton.setText(R.string.xbox_library_button)
        libraryButton.setOnClickListener {
            searchField.setText("")
            results = null
            statusView.text = if (library.isEmpty()) getString(R.string.xbox_library_empty)
                else getString(R.string.xbox_library_count, library.size)
            render()
        }
        searchRow.addView(libraryButton, LinearLayout.LayoutParams(-2, dp(44)))
        root.addView(searchRow)

        statusView = TextView(this)
        statusView.setTextSize(12f)
        statusView.setTextColor(0xFFAAAAAA.toInt())
        statusView.setPadding(headerPad * 2, 0, headerPad * 2, dp(6))
        root.addView(statusView)

        listView = ListView(this)
        listView.divider = android.graphics.drawable.ColorDrawable(0xFF222222.toInt())
        listView.dividerHeight = dp(1)
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, position, _ ->
            val game = shownGames().getOrNull(position) ?: return@setOnItemClickListener
            startActivity(XboxGameDetailActivity.intent(this, game))
        }
        root.addView(listView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        accountView.text = runCatching { XboxAccountStore.displayName(this) }.getOrNull() ?: XboxAccountStore.mask(account)
        val cached = XboxLibraryCache.read(this, account, market)
        if (cached != null) {
            library = cached.games.filter { it.pc }
            access = library.associate { it.id to it.access }
            statusView.text = if (library.isEmpty()) getString(R.string.xbox_library_empty)
                else getString(R.string.xbox_library_count, library.size)
            render()
            if (cached.needsRefresh(false)) sync(false)
        } else {
            render()
            sync(false)
        }
    }

    override fun onResume() {
        super.onResume()
        val signedIn = runCatching { XboxAccountStore.signedInAs(this) }.getOrNull()
        if (signedIn == null) {
            Toast.makeText(this, R.string.xbox_login_required, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        installed = runCatching { XboxInstallState.installedIds(this) }.getOrDefault(emptySet())
        adapter.notifyDataSetChanged()
    }

    private fun shownGames(): List<XboxGame> = results ?: library

    private fun searchStore() {
        val query = searchField.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) {
            results = null
            statusView.text = if (library.isEmpty()) getString(R.string.xbox_library_empty)
                else getString(R.string.xbox_library_count, library.size)
            render()
            return
        }
        if (searching) return
        searching = true
        statusView.text = getString(R.string.store_fetching)
        Thread({
            val found = runCatching {
                XboxCatalog.search(query, access).filter { it.pc }.sortedBy { it.title.lowercase() }
            }
            runOnUiThread {
                searching = false
                found.onSuccess {
                    results = it
                    statusView.text = if (it.isEmpty()) getString(R.string.xbox_search_no_results) else getString(R.string.xbox_search_count, it.size)
                    render()
                }.onFailure {
                    statusView.text = getString(R.string.xbox_search_failed, it.message ?: "")
                }
            }
        }, "xbox-search").start()
    }

    private fun sync(force: Boolean) {
        if (syncing) return
        if (!force) {
            val cached = XboxLibraryCache.read(this, account, market)
            if (cached != null && !cached.needsRefresh(false)) {
                library = cached.games.filter { it.pc }
                access = library.associate { it.id to it.access }
                statusView.text = if (library.isEmpty()) getString(R.string.xbox_library_empty)
                    else getString(R.string.xbox_library_count, library.size)
                render()
                return
            }
        }
        syncing = true
        statusView.text = getString(R.string.xbox_loading_library)
        render()
        Thread({
            val result = runCatching {
                val response = Xodus.run(this, listOf("library", "--json", "--market", market))
                val licenses = XboxCatalog.access(response, account, market) { XboxDiag.log(this, it) }
                val products = XboxCatalog.rawProducts(licenses.keys.toList(), market)
                val list = products.mapNotNull { XboxCatalog.product(it, licenses, market, null) }
                    .filter { it.pc }
                    .sortedBy { it.title.lowercase() }
                runCatching { XboxLibraryCache.write(this, account, market, list) }
                licenses to list
            }
            runOnUiThread {
                syncing = false
                result.onSuccess { (licenses, list) ->
                    access = licenses
                    library = list
                    statusView.text = if (list.isEmpty()) getString(R.string.xbox_library_empty)
                        else getString(R.string.xbox_library_count, list.size)
                    render()
                }.onFailure {
                    val cached = XboxLibraryCache.read(this, account, market)
                    if (cached != null) {
                        library = cached.games.filter { it.pc }
                        access = library.associate { it.id to it.access }
                    }
                    statusView.text = getString(R.string.xbox_library_failed, it.message ?: "")
                    render()
                }
            }
        }, "xbox-library").start()
    }

    private fun render() {
        adapter.notifyDataSetChanged()
    }

    private class Row(val cover: ImageView, val name: TextView, val tags: TextView, val info: TextView)

    private inner class GameAdapter : BaseAdapter() {
        override fun getCount(): Int = shownGames().size
        override fun getItem(position: Int): XboxGame = shownGames()[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row: LinearLayout
            val holder: Row
            if (convertView == null) {
                row = LinearLayout(this@XboxGamesActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.setPadding(dp(12), dp(8), dp(12), dp(8))
                row.setBackgroundColor(0xFF161616.toInt())

                val cover = ImageView(this@XboxGamesActivity)
                cover.scaleType = ImageView.ScaleType.CENTER_CROP
                row.addView(cover, LinearLayout.LayoutParams(dp(84), dp(112)))

                val column = LinearLayout(this@XboxGamesActivity)
                column.orientation = LinearLayout.VERTICAL
                val colLp = LinearLayout.LayoutParams(0, -2, 1f)
                colLp.leftMargin = dp(12)
                row.addView(column, colLp)

                val name = TextView(this@XboxGamesActivity)
                name.setTextSize(16f)
                name.setTextColor(0xFFFFFFFF.toInt())
                name.setTypeface(null, Typeface.BOLD)
                name.maxLines = 2
                name.ellipsize = TextUtils.TruncateAt.END
                column.addView(name)

                val tags = TextView(this@XboxGamesActivity)
                tags.setTextSize(12f)
                tags.setTextColor(0xFF9CCC65.toInt())
                val tagsLp = LinearLayout.LayoutParams(-2, -2)
                tagsLp.topMargin = dp(4)
                column.addView(tags, tagsLp)

                val info = TextView(this@XboxGamesActivity)
                info.setTextSize(12f)
                info.setTextColor(0xFFAAAAAA.toInt())
                info.maxLines = 1
                info.ellipsize = TextUtils.TruncateAt.END
                val infoLp = LinearLayout.LayoutParams(-2, -2)
                infoLp.topMargin = dp(3)
                column.addView(info, infoLp)

                holder = Row(cover, name, tags, info)
                row.tag = holder
            } else {
                row = convertView as LinearLayout
                holder = row.tag as Row
            }

            val game = getItem(position)
            holder.name.text = game.title
            val tagParts = ArrayList<String>()
            when (game.access) {
                "owned" -> tagParts.add(getString(R.string.xbox_owned))
                "gamepass" -> tagParts.add(getString(R.string.xbox_game_pass))
            }
            if (game.id in installed) tagParts.add(getString(R.string.xbox_installed))
            if (game.access.isEmpty()) tagParts.add(getString(R.string.xbox_not_in_library))
            holder.tags.text = tagParts.joinToString(" · ")
            val infoParts = ArrayList<String>()
            if (game.developer.isNotBlank()) infoParts.add(game.developer)
            if (game.sizeBytes > 0) infoParts.add(Formatter.formatShortFileSize(this@XboxGamesActivity, game.sizeBytes))
            if (installed.contains(game.id)) infoParts.add(getString(R.string.xbox_open_game))
            holder.info.text = infoParts.joinToString(" · ")
            XboxImages.load(game.posterUrl ?: game.heroUrl, holder.cover, android.R.color.darker_gray)
            return row
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
