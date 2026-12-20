package com.winlator.store.xbox

import com.winlator.ControllerActivity
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.winlator.R

/**
 * Entry point for the Xbox integration: sign in with a Microsoft account, then browse the PC games
 * the account owns or has through PC Game Pass.
 */
class XboxMainActivity : ControllerActivity() {
    private lateinit var loginCard: LinearLayout
    private lateinit var loggedInCard: LinearLayout
    private lateinit var nameView: TextView
    private lateinit var statsView: TextView
    private lateinit var backendView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF0D0D0D.toInt())
        loginCard = buildLoginCard()
        loggedInCard = buildLoggedInCard()
        root.addView(loginCard, FrameLayout.LayoutParams(-1, -1))
        root.addView(loggedInCard, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        refreshView()
    }

    override fun onResume() {
        super.onResume()
        refreshView()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun refreshView() {
        if (!::loginCard.isInitialized) return
        val signedIn = runCatching { XboxAccountStore.signedInAs(this) }.getOrNull()
        loginCard.visibility = if (signedIn == null) View.VISIBLE else View.GONE
        loggedInCard.visibility = if (signedIn == null) View.GONE else View.VISIBLE
        if (signedIn != null) {
            val name = runCatching { XboxAccountStore.displayName(this) }.getOrNull()
            nameView.text = name ?: XboxAccountStore.mask(signedIn)
            val installed = runCatching { XboxInstallState.installedIds(this).size }.getOrDefault(0)
            statsView.text = getString(R.string.xbox_installed_count, installed)
            Thread({
                if (XboxAccountStore.read(this)?.optString("gamertag").isNullOrBlank()) {
                    XboxAccountStore.refreshGamertag(applicationContext)
                    runOnUiThread {
                        if (!isFinishing) {
                            nameView.text = runCatching { XboxAccountStore.displayName(this) }.getOrNull()
                                ?: XboxAccountStore.mask(signedIn)
                        }
                    }
                }
            }, "xbox-gamertag").start()
        }
    }

    private fun buildLoginCard(): LinearLayout {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundColor(0xFF101A10.toInt())
        card.gravity = Gravity.CENTER
        val pad = dp(40)
        card.setPadding(pad, pad, pad, pad)

        val title = TextView(this)
        title.text = getString(R.string.xbox_title)
        title.setTextSize(32f)
        title.setTextColor(0xFF10A010.toInt())
        title.gravity = Gravity.CENTER
        title.setTypeface(null, Typeface.BOLD)
        card.addView(title)

        val sub = TextView(this)
        sub.setText(R.string.xbox_signin_sub)
        sub.setTextSize(14f)
        sub.setTextColor(0xFFAAAAAA.toInt())
        sub.gravity = Gravity.CENTER
        val subLp = LinearLayout.LayoutParams(-2, -2)
        subLp.topMargin = dp(16)
        card.addView(sub, subLp)

        val warning = TextView(this)
        warning.setText(R.string.xbox_experimental)
        warning.setTextSize(12f)
        warning.setTextColor(0xFFFFB74D.toInt())
        warning.gravity = Gravity.CENTER
        val warnLp = LinearLayout.LayoutParams(-2, -2)
        warnLp.topMargin = dp(10)
        card.addView(warning, warnLp)

        backendView = TextView(this)
        backendView.setTextSize(13f)
        backendView.setTextColor(0xFFFF6B6B.toInt())
        backendView.gravity = Gravity.CENTER
        val backendLp = LinearLayout.LayoutParams(-2, -2)
        backendLp.topMargin = dp(12)
        card.addView(backendView, backendLp)

        val loginBtn = Button(this)
        loginBtn.setText(R.string.xbox_login_btn)
        loginBtn.setBackgroundColor(0xFF107C10.toInt())
        loginBtn.setTextColor(0xFFFFFFFF.toInt())
        val btnLp = LinearLayout.LayoutParams(-2, dp(48))
        btnLp.topMargin = dp(24)
        loginBtn.setOnClickListener { startActivity(Intent(this, XboxLoginActivity::class.java)) }
        card.addView(loginBtn, btnLp)

        backendView.text = if (Xodus.isAvailable(this)) "" else getString(R.string.xbox_backend_missing)
        loginBtn.isEnabled = Xodus.isAvailable(this)
        return card
    }

    private fun buildLoggedInCard(): LinearLayout {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundColor(0xFF101A10.toInt())
        card.gravity = Gravity.CENTER
        val pad = dp(40)
        card.setPadding(pad, pad, pad, pad)

        val title = TextView(this)
        title.text = getString(R.string.xbox_title)
        title.setTextSize(32f)
        title.setTextColor(0xFF10A010.toInt())
        title.gravity = Gravity.CENTER
        title.setTypeface(null, Typeface.BOLD)
        card.addView(title)

        nameView = TextView(this)
        nameView.setTextSize(18f)
        nameView.setTextColor(0xFFFFFFFF.toInt())
        nameView.gravity = Gravity.CENTER
        val nameLp = LinearLayout.LayoutParams(-2, -2)
        nameLp.topMargin = dp(16)
        card.addView(nameView, nameLp)

        statsView = TextView(this)
        statsView.setTextSize(13f)
        statsView.setTextColor(0xFFAAAAAA.toInt())
        statsView.gravity = Gravity.CENTER
        val statsLp = LinearLayout.LayoutParams(-2, -2)
        statsLp.topMargin = dp(6)
        card.addView(statsView, statsLp)

        val libraryBtn = Button(this)
        libraryBtn.setText(R.string.xbox_view_library)
        libraryBtn.setBackgroundColor(0xFF107C10.toInt())
        libraryBtn.setTextColor(0xFFFFFFFF.toInt())
        val libLp = LinearLayout.LayoutParams(-2, dp(48))
        libLp.topMargin = dp(24)
        libraryBtn.setOnClickListener { startActivity(Intent(this, XboxGamesActivity::class.java)) }
        card.addView(libraryBtn, libLp)

        val signOutBtn = Button(this)
        signOutBtn.setText(R.string.store_sign_out)
        signOutBtn.setBackgroundColor(0xFF444444.toInt())
        signOutBtn.setTextColor(0xFFFFFFFF.toInt())
        val soLp = LinearLayout.LayoutParams(-2, dp(44))
        soLp.topMargin = dp(16)
        signOutBtn.setOnClickListener { confirmSignOut() }
        card.addView(signOutBtn, soLp)

        return card
    }

    private fun confirmSignOut() {
        com.winlator.widget.ControllerAlertDialogBuilder(this)
            .setTitle(R.string.xbox_sign_out_title)
            .setMessage(R.string.xbox_sign_out_message)
            .setPositiveButton(R.string.store_sign_out) { _, _ ->
                val app = applicationContext
                Thread({
                    runCatching {
                        XboxCredentials.invalidate(app) {
                            XboxLibraryCache.clear(app)
                            XboxRuntime.stop()
                        }
                    }
                    XboxDiag.log(app, "signed out")
                    runOnUiThread {
                        refreshView()
                        Toast.makeText(this, R.string.xbox_signed_out, Toast.LENGTH_LONG).show()
                    }
                }, "xbox-sign-out").start()
            }
            .setNegativeButton(R.string.store_cancel, null)
            .show()
    }
}
