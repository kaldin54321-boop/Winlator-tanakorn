package com.winlator.ui.wizard

import com.winlator.box64.Box64Preset
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * State bridge between the Java [com.winlator.StartupWizardFragment] and the
 * Compose wizard chrome/pages. Java writes through the @JvmStatic setters,
 * Compose observes the flows directly.
 */
object WizardUiState {
    @JvmStatic
    val stepText = MutableStateFlow("")

    @JvmStatic
    val currentStep = MutableStateFlow(0)

    @JvmStatic
    val stepCount = MutableStateFlow(9)

    @JvmStatic
    val titleText = MutableStateFlow("")

    @JvmStatic
    val showPrevious = MutableStateFlow(false)

    @JvmStatic
    val showSkip = MutableStateFlow(false)

    @JvmStatic
    val showNext = MutableStateFlow(false)

    @JvmStatic
    val nextText = MutableStateFlow("")

    @JvmStatic
    val nextEnabled = MutableStateFlow(true)

    @JvmStatic
    val permMainGranted = MutableStateFlow(false)

    @JvmStatic
    val permAllFilesGranted = MutableStateFlow(false)

    @JvmStatic
    val permNotificationsGranted = MutableStateFlow(false)

    @JvmStatic
    val rootfsStatusText = MutableStateFlow("")

    @JvmStatic
    val rootfsProgress = MutableStateFlow(0)

    @JvmStatic
    val box64Presets = MutableStateFlow<List<Box64Preset>>(emptyList())

    @JvmStatic
    val box64SelectedPresetId = MutableStateFlow("")

    @JvmStatic
    fun setStepText(value: String) {
        stepText.value = value
    }

    @JvmStatic
    fun setCurrentStep(value: Int) {
        currentStep.value = value
    }

    @JvmStatic
    fun setStepCount(value: Int) {
        stepCount.value = value
    }

    @JvmStatic
    fun setTitleText(value: String) {
        titleText.value = value
    }

    @JvmStatic
    fun setShowPrevious(value: Boolean) {
        showPrevious.value = value
    }

    @JvmStatic
    fun setShowSkip(value: Boolean) {
        showSkip.value = value
    }

    @JvmStatic
    fun setShowNext(value: Boolean) {
        showNext.value = value
    }

    @JvmStatic
    fun setNextText(value: String) {
        nextText.value = value
    }

    @JvmStatic
    fun setNextEnabled(value: Boolean) {
        nextEnabled.value = value
    }

    @JvmStatic
    fun setPermMainGranted(value: Boolean) {
        permMainGranted.value = value
    }

    @JvmStatic
    fun setPermAllFilesGranted(value: Boolean) {
        permAllFilesGranted.value = value
    }

    @JvmStatic
    fun setPermNotificationsGranted(value: Boolean) {
        permNotificationsGranted.value = value
    }

    @JvmStatic
    fun setRootfsStatusText(value: String) {
        rootfsStatusText.value = value
    }

    @JvmStatic
    fun setRootfsProgress(value: Int) {
        rootfsProgress.value = value
    }

    @JvmStatic
    fun setBox64Presets(value: List<Box64Preset>) {
        box64Presets.value = value
    }

    @JvmStatic
    fun setBox64SelectedPresetId(value: String) {
        box64SelectedPresetId.value = value
    }
}
