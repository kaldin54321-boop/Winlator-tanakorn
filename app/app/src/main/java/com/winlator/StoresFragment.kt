package com.winlator

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import com.winlator.store.AmazonCredentialStore
import com.winlator.store.EpicCredentialStore
import com.winlator.ui.theme.WinlatorTheme
import java.util.Locale

private enum class StoreId { Steam, Gog, Epic, Amazon, Xbox }

private data class StoreEntry(
    val id: StoreId,
    val name: String,
    val description: Int,
    val loggedIn: Boolean,
    val accent: Color,
    val logoRes: Int,
)

/**
 * Game-store hub rebuilt in Compose while keeping the existing credential
 * checks, legacy-store migration and per-store activities untouched.
 */
class StoresFragment : Fragment() {
    private var storesState = mutableStateOf<List<StoreEntry>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(false)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                WinlatorTheme {
                    val stores by storesState
                    StoresScreen(
                        stores = stores,
                        onOpen = ::openStore,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.game_stores)
        refreshStores()

        // One-time (idempotent) repair of store data installed under filesDir
        // by older builds; Wine only sees the rootfs tree.
        Thread({
            try {
                val ctx = context ?: return@Thread
                val moved = com.winlator.store.StorePaths.migrateLegacyStores(ctx)
                val fixed = com.winlator.store.StorePaths.repairStoreShortcuts(ctx)
                if (moved > 0 || fixed > 0) {
                    activity?.runOnUiThread { refreshStores() }
                }
            }
            catch (_: Exception) {
            }
        }, "store-path-migration").start()
    }

    private fun refreshStores() {
        val ctx = context ?: return
        storesState.value = listOf(
            StoreEntry(
                id = StoreId.Steam,
                name = "Steam",
                description = R.string.stores_desc_steam,
                loggedIn = isSteamLoggedIn(ctx),
                accent = Color(0xFF66C0F4),
                logoRes = R.drawable.store_logo_steam,
            ),
            StoreEntry(
                id = StoreId.Gog,
                name = "GOG.com",
                description = R.string.stores_desc_gog,
                loggedIn = isGogLoggedIn(ctx),
                accent = Color(0xFFA27BF5),
                logoRes = R.drawable.store_logo_gog,
            ),
            StoreEntry(
                id = StoreId.Epic,
                name = "Epic Games",
                description = R.string.stores_desc_epic,
                loggedIn = EpicCredentialStore.isLoggedIn(ctx),
                accent = Color(0xFFB7C2D0),
                logoRes = R.drawable.store_logo_epic,
            ),
            StoreEntry(
                id = StoreId.Amazon,
                name = "Amazon Games",
                description = R.string.stores_desc_amazon,
                loggedIn = AmazonCredentialStore.isLoggedIn(ctx),
                accent = Color(0xFFFFB84D),
                logoRes = R.drawable.store_logo_amazon,
            ),
            StoreEntry(
                id = StoreId.Xbox,
                name = "Xbox",
                description = R.string.stores_desc_xbox,
                loggedIn = isXboxLoggedIn(ctx),
                accent = Color(0xFF6BCB77),
                logoRes = R.drawable.store_logo_xbox,
            ),
        )
    }

    private fun openStore(id: StoreId) {
        val ctx = context ?: return
        val cls = when (id) {
            StoreId.Steam -> com.winlator.store.SteamMainActivity::class.java
            StoreId.Gog -> com.winlator.store.GogMainActivity::class.java
            StoreId.Epic -> com.winlator.store.EpicMainActivity::class.java
            StoreId.Amazon -> com.winlator.store.AmazonMainActivity::class.java
            StoreId.Xbox -> com.winlator.store.xbox.XboxMainActivity::class.java
        }
        startActivity(Intent(ctx, cls))
    }

    companion object {
        private fun isGogLoggedIn(ctx: Context): Boolean {
            return try {
                val sp: SharedPreferences = ctx.getSharedPreferences("bh_gog_prefs", Context.MODE_PRIVATE)
                val token = sp.getString("access_token", null)
                !token.isNullOrEmpty()
            }
            catch (_: Exception) {
                false
            }
        }

        private fun isSteamLoggedIn(ctx: Context): Boolean {
            return try {
                val sp: SharedPreferences = ctx.getSharedPreferences("steam_prefs", Context.MODE_PRIVATE)
                val token = sp.getString("refresh_token", null)
                val user = sp.getString("username", null)
                !token.isNullOrEmpty() && !user.isNullOrEmpty()
            }
            catch (_: Exception) {
                false
            }
        }

        private fun isXboxLoggedIn(ctx: Context): Boolean {
            return try {
                com.winlator.store.xbox.XboxAccountStore.signedInAs(ctx) != null
            }
            catch (_: Exception) {
                false
            }
        }
    }
}

@Composable
private fun StoresScreen(stores: List<StoreEntry>, onOpen: (StoreId) -> Unit) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.stores_header),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        items(stores, key = { it.id.name }) { store ->
            StoreCard(store = store, onOpen = { onOpen(store.id) })
        }
    }
}

@Composable
private fun StoreCard(store: StoreEntry, onOpen: () -> Unit) {
    val statusColor = if (store.loggedIn) Color(0xFF6BCB77) else Color(0xFFFFB84D)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(store.accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(store.logoRes),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(store.accent),
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = store.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusColor),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (store.loggedIn) R.string.stores_status_in else R.string.stores_status_out,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(store.description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onOpen,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = store.accent,
                    contentColor = Color(0xFF0B1118),
                ),
            ) {
                Text(
                    text = stringResource(
                        if (store.loggedIn) R.string.stores_open_library else R.string.store_sign_in,
                    ),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
