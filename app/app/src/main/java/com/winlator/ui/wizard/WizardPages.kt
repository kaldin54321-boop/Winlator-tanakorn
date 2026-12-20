package com.winlator.ui.wizard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.winlator.R
import com.winlator.ui.theme.WinlatorTheme
import java.util.function.Consumer

/**
 * Compose binders for the startup wizard chrome and simple pages. All wizard
 * logic stays in the Java fragment; these only render [WizardUiState] and
 * forward click callbacks as [Runnable]/[Consumer]s.
 */
object WizardPages {

    // Header / footer chrome

    @JvmStatic
    fun bindHeader(view: ComposeView) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            WinlatorTheme {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    WizardHeaderContent()
                }
            }
        }
    }

    @JvmStatic
    fun bindFooter(view: ComposeView, onPrevious: Runnable, onSkip: Runnable, onNext: Runnable) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            WinlatorTheme {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    WizardFooterContent(onPrevious, onSkip, onNext)
                }
            }
        }
    }

    @Composable
    private fun WizardHeaderContent() {
        val currentStep by WizardUiState.currentStep.collectAsState()
        val stepCount by WizardUiState.stepCount.collectAsState()
        val titleText by WizardUiState.titleText.collectAsState()
        val colors = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            // Visual step indicator (Bannerlator-style numbered circles with
            // done/current states) replacing the "Step X of Y" words. The
            // connectors stretch to fill the width so all steps fit any screen.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                for (i in 0 until stepCount) {
                    val done = i < currentStep
                    val current = i == currentStep
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(24.dp)
                            .then(
                                if (current) Modifier.background(colors.primary, CircleShape)
                                else Modifier.border(
                                    1.5.dp,
                                    if (done) colors.primary else colors.outline,
                                    CircleShape,
                                ),
                            ),
                    ) {
                        if (done) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(14.dp),
                            )
                        } else {
                            Text(
                                text = "${i + 1}",
                                color = if (current) colors.onPrimary else colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (i < stepCount - 1) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(2.dp)
                                .background(if (done) colors.primary else colors.outlineVariant),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = titleText,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }

    @Composable
    private fun WizardFooterContent(onPrevious: Runnable, onSkip: Runnable, onNext: Runnable) {
        val showPrevious by WizardUiState.showPrevious.collectAsState()
        val showSkip by WizardUiState.showSkip.collectAsState()
        val showNext by WizardUiState.showNext.collectAsState()
        val nextText by WizardUiState.nextText.collectAsState()
        val nextEnabled by WizardUiState.nextEnabled.collectAsState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showPrevious) {
                OutlinedButton(onClick = { onPrevious.run() }) {
                    Text(stringResource(R.string.wizard_previous))
                }
            }
            if (showSkip) {
                if (showPrevious) {
                    Spacer(modifier = Modifier.width(8.dp))
                }
                OutlinedButton(onClick = { onSkip.run() }) {
                    Text(stringResource(R.string.wizard_skip))
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            if (showNext) {
                Button(onClick = { onNext.run() }, enabled = nextEnabled) {
                    Text(nextText)
                }
            }
        }
    }

    // Welcome page

    @JvmStatic
    fun bindWelcome(view: ComposeView) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            WinlatorTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    WelcomeContent()
                }
            }
        }
    }

    @Composable
    private fun WelcomeContent() {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painter = painterResource(R.mipmap.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(96.dp),
                )
                Text(
                    text = stringResource(R.string.wizard_welcome_title),
                    modifier = Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.wizard_welcome_message),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }

    // Permissions page

    @JvmStatic
    fun bindPermissions(
        view: ComposeView,
        grantMain: Runnable,
        grantAllFiles: Runnable,
        grantNotifications: Runnable,
    ) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            WinlatorTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    PermissionsContent(grantMain, grantAllFiles, grantNotifications)
                }
            }
        }
    }

    @Composable
    private fun PermissionsContent(
        grantMain: Runnable,
        grantAllFiles: Runnable,
        grantNotifications: Runnable,
    ) {
        val mainGranted by WizardUiState.permMainGranted.collectAsState()
        val allFilesGranted by WizardUiState.permAllFilesGranted.collectAsState()
        val notificationsGranted by WizardUiState.permNotificationsGranted.collectAsState()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.wizard_permissions_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            PermissionCard(
                title = stringResource(R.string.wizard_files_access),
                description = stringResource(R.string.wizard_files_access_description),
                granted = mainGranted,
                onGrant = grantMain,
            )
            PermissionCard(
                title = stringResource(R.string.wizard_notifications_access),
                description = stringResource(R.string.wizard_notifications_access_description),
                granted = notificationsGranted,
                onGrant = grantNotifications,
            )
            PermissionCard(
                title = stringResource(R.string.wizard_all_files_access),
                description = stringResource(R.string.wizard_all_files_access_description),
                granted = allFilesGranted,
                onGrant = grantAllFiles,
            )
        }
    }

    @Composable
    private fun PermissionCard(title: String, description: String, granted: Boolean, onGrant: Runnable) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = description,
                    modifier = Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            if (granted) R.string.wizard_granted else R.string.wizard_not_granted,
                        ),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (granted) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    Button(onClick = { onGrant.run() }, enabled = !granted) {
                        Text(stringResource(R.string.wizard_grant))
                    }
                }
            }
        }
    }

    // RootFS page

    @JvmStatic
    fun bindRootfs(view: ComposeView, onStatusClick: Runnable) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            WinlatorTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    RootFsContent(onStatusClick)
                }
            }
        }
    }

    @Composable
    private fun RootFsContent(onStatusClick: Runnable) {
        val statusText by WizardUiState.rootfsStatusText.collectAsState()
        val progress by WizardUiState.rootfsProgress.collectAsState()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.wizard_rootfs_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = statusText,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
                    .clickable { onStatusClick.run() },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            LinearProgressIndicator(
                progress = { progress.coerceIn(0, 100) / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
            )
            Text(
                text = "$progress%",
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // Box64 page

    @JvmStatic
    fun bindBox64(
        view: ComposeView,
        onPresetSelected: Consumer<String>,
        onAdd: Runnable,
        onEdit: Runnable,
        onDuplicate: Runnable,
        onRemove: Runnable,
        onManageRc: Runnable,
        onOpenContents: Runnable,
    ) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            WinlatorTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Box64Content(
                        onPresetSelected,
                        onAdd,
                        onEdit,
                        onDuplicate,
                        onRemove,
                        onManageRc,
                        onOpenContents,
                    )
                }
            }
        }
    }

    @Composable
    private fun Box64Content(
        onPresetSelected: Consumer<String>,
        onAdd: Runnable,
        onEdit: Runnable,
        onDuplicate: Runnable,
        onRemove: Runnable,
        onManageRc: Runnable,
        onOpenContents: Runnable,
    ) {
        val presets by WizardUiState.box64Presets.collectAsState()
        val selectedId by WizardUiState.box64SelectedPresetId.collectAsState()
        var expanded by remember { mutableStateOf(false) }
        val selectedPreset = presets.firstOrNull { it.id == selectedId } ?: presets.firstOrNull()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.wizard_box64_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.box64_preset),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { expanded = true },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .height(44.dp)
                                        .padding(start = 12.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = selectedPreset?.name ?: "",
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    )
                                    Icon(
                                        imageVector = Icons.Filled.ArrowDropDown,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            val presetMenuScrollState = rememberScrollState()
                            var presetItemHeightPx by remember { mutableIntStateOf(0) }
                            val selectedPresetIndex = presets.indexOfFirst { it.id == selectedPreset?.id }
                            // Open scrolled to the ticked (selected) preset.
                            LaunchedEffect(expanded, presetItemHeightPx, selectedPresetIndex) {
                                if (expanded && selectedPresetIndex > 0 && presetItemHeightPx > 0) {
                                    presetMenuScrollState.scrollTo(selectedPresetIndex * presetItemHeightPx)
                                }
                            }
                            androidx.compose.material3.DropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                                scrollState = presetMenuScrollState,
                            ) {
                                presets.forEachIndexed { presetIndex, preset ->
                                    DropdownMenuItem(
                                        modifier = Modifier.onGloballyPositioned { coordinates ->
                                            if (presetIndex == 0) presetItemHeightPx = coordinates.size.height
                                        },
                                        text = { Text(preset.name) },
                                        trailingIcon = if (preset.id == selectedPreset?.id) {
                                            {
                                                // Tick on the currently selected preset.
                                                Icon(
                                                    imageVector = Icons.Filled.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            expanded = false
                                            onPresetSelected.accept(preset.id)
                                        },
                                    )
                                }
                            }
                        }
                        WizardCompactButton(R.drawable.icon_add) { onAdd.run() }
                        WizardCompactButton(R.drawable.icon_edit) { onEdit.run() }
                        WizardCompactButton(R.drawable.icon_duplicate) { onDuplicate.run() }
                        WizardCompactButton(R.drawable.icon_remove) { onRemove.run() }
                    }
                    Text(
                        text = stringResource(R.string.box64_rcfile),
                        modifier = Modifier.padding(top = 16.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    OutlinedButton(
                        onClick = { onManageRc.run() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Text(stringResource(R.string.manage_box64_rc))
                    }
                }
            }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    OutlinedButton(
                        onClick = { onOpenContents.run() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.contents_manager))
                    }
                }
            }
        }
    }

    // Finished page

    @JvmStatic
    fun bindFinished(view: ComposeView) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            WinlatorTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    FinishedContent()
                }
            }
        }
    }

    @Composable
    private fun FinishedContent() {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    painter = painterResource(R.drawable.icon_confirm),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(96.dp),
                )
                Text(
                    text = stringResource(R.string.wizard_finished_title),
                    modifier = Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.wizard_finished_message),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Compact 36dp action button (avoids the 48dp IconButton pitch that left large gaps). */
@Composable
private fun WizardCompactButton(iconRes: Int, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.size(22.dp),
        )
    }
}
