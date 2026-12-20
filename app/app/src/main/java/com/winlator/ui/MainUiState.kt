package com.winlator.ui

import com.winlator.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class StorageSnapshot(
    val usedBytes: Long = 0L,
    val totalBytes: Long = 0L,
) {
    val usedPercent: Int
        get() = if (totalBytes > 0L) ((usedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
}

/**
 * Small state bridge between the Java [com.winlator.MainActivity] and the
 * Compose app shell. Java writes, Compose observes.
 */
object MainUiState {
    val selectedMenuId = MutableStateFlow(R.id.menu_item_containers)
    val wizardActive = MutableStateFlow(false)
    val drawerOpenRequest = MutableStateFlow(0)
    val drawerFocusRequest = MutableStateFlow(0)
    val showAboutDialog = MutableStateFlow(false)
    val storage = MutableStateFlow(StorageSnapshot())

    @JvmStatic
    fun setSelectedMenu(menuId: Int) {
        selectedMenuId.value = menuId
    }

    @JvmStatic
    fun getSelectedMenu(): Int = selectedMenuId.value

    @JvmStatic
    fun setWizardActive(active: Boolean) {
        wizardActive.value = active
    }

    @JvmStatic
    fun isWizardActive(): Boolean = wizardActive.value

    @JvmStatic
    fun requestOpenDrawer() {
        drawerOpenRequest.value = drawerOpenRequest.value + 1
    }

    @JvmStatic
    fun requestDrawerFocus() {
        drawerFocusRequest.value = drawerFocusRequest.value + 1
    }

    @JvmStatic
    fun showAbout() {
        showAboutDialog.value = true
    }

    @JvmStatic
    fun hideAbout() {
        showAboutDialog.value = false
    }

    @JvmStatic
    fun setStorage(usedBytes: Long, totalBytes: Long) {
        storage.value = StorageSnapshot(usedBytes, totalBytes)
    }
}
