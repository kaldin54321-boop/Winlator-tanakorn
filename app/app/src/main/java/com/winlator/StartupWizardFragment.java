package com.winlator;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.compose.ui.platform.ComposeView;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;

import com.winlator.box64.Box64EditPresetDialog;
import com.winlator.box64.Box64Preset;
import com.winlator.box64.Box64PresetManager;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.StringUtils;
import com.winlator.ui.wizard.WizardPages;
import com.winlator.ui.wizard.WizardUiState;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.RootFSInstaller;

import java.util.HashMap;
import java.util.List;

public class StartupWizardFragment extends Fragment {
    public static final String PREF_WIZARD_COMPLETED = "startup_wizard_completed";
    public static final String PREF_NOTIFICATION_PERMISSION_REQUESTED = "notification_permission_requested";
    private static final String PREF_WIZARD_STEP = "startup_wizard_step";
    private static final int STEP_WELCOME = 0;
    private static final int STEP_PERMISSIONS = 1;
    private static final int STEP_THEME = 2;
    private static final int STEP_ROOTFS = 3;
    private static final int STEP_BOX64 = 4;
    private static final int STEP_CONTAINER = 5;
    private static final int STEP_INPUT_CONTROLS = 6;
    private static final int STEP_STORES = 7;
    private static final int STEP_FINISHED = 8;
    private static final int STEP_COUNT = 9;
    private static final String PREF_WIZARD_STEP_MIGRATED_V9 = "startup_wizard_step_migrated_v9";

    private static final int MAIN_STORAGE_PERMISSION_REQUEST_CODE = 101;
    private static final int ALL_FILES_ACCESS_REQUEST_CODE = 102;
    private static final int NOTIFICATION_PERMISSION_REQUEST_CODE = 103;
    private static final int NOTIFICATION_SETTINGS_REQUEST_CODE = 104;
    private static final String PREF_NOTIFICATION_PERMISSION_ASKED = "notification_permission_asked";

    private int currentStep = STEP_WELCOME;
    private final HashMap<Integer, View> pageViews = new HashMap<>();
    private SharedPreferences preferences;
    private boolean rootFSInstalling = false;
    private boolean rootFSInstalled = false;
    private boolean rootFSFailed = false;
    // Once the container has been created, its page is sealed: Back from the
    // input-controls page returns to Box64 instead of re-entering creation.
    private boolean containerCreated = false;

    private ContainerDetailFragment containerDetailFragment;
    private InputControlsFragment inputControlsFragment;
    private StoresFragment storesFragment;
    private ViewGroup flWizardContent;

    public static boolean shouldShowWizard(Context context) {
        // Show the wizard on every launch until it has been fully completed
        // (finished or skipped). Exiting the app mid-wizard brings it back,
        // resuming at the last visited step.
        return !PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_WIZARD_COMPLETED, false);
    }

    public static void markWizardCompleted(Context context) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(PREF_WIZARD_COMPLETED, true)
            .remove(PREF_WIZARD_STEP)
            .apply();
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(false);
        preferences = PreferenceManager.getDefaultSharedPreferences(requireContext());
        rootFSInstalled = RootFS.find(requireContext()).isValid();
        if (savedInstanceState != null) {
            currentStep = savedInstanceState.getInt("wizard_step", STEP_WELCOME);
        }
        else {
            currentStep = preferences.getInt(PREF_WIZARD_STEP, STEP_WELCOME);
            if (!preferences.getBoolean(PREF_WIZARD_STEP_MIGRATED_V9, false)) {
                // Users who exited on the old finish page (step 7 of 8) resume
                // on the new finish page (8 of 9), not on the inserted stores page.
                preferences.edit().putBoolean(PREF_WIZARD_STEP_MIGRATED_V9, true).apply();
                if (currentStep == STEP_STORES) currentStep = STEP_FINISHED;
            }
            if (currentStep < STEP_WELCOME || currentStep >= STEP_COUNT) currentStep = STEP_WELCOME;
        }
        // Resuming past the container page means it was completed earlier.
        if (currentStep > STEP_CONTAINER) containerCreated = true;
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("wizard_step", currentStep);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.startup_wizard_fragment, container, false);
        flWizardContent = view.findViewById(R.id.FLWizardContent);

        ComposeView composeHeader = view.findViewById(R.id.ComposeWizardHeader);
        if (composeHeader != null) WizardPages.bindHeader(composeHeader);
        ComposeView composeFooter = view.findViewById(R.id.ComposeWizardFooter);
        if (composeFooter != null) {
            WizardPages.bindFooter(composeFooter, this::goToPrevious, this::goToSkip, this::goToNext);
        }
        recoverChildFragments();
        showStep(currentStep);
        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        updateTitles();
    }

    @Override
    public void onResume() {
        super.onResume();
        MainActivity activity = (MainActivity)getActivity();
        if (activity != null) activity.applyWizardChrome();
        refreshCurrentPage();
    }

    public boolean onBackPressed() {
        switch (currentStep) {
            case STEP_PERMISSIONS:
                showStep(STEP_WELCOME);
                return true;
            case STEP_THEME:
                // Theme is the furthest back once the rootfs is installed.
                if (!rootFSInstalled) showStep(STEP_PERMISSIONS);
                return true;
            case STEP_ROOTFS:
                if (!rootFSInstalling) showStep(STEP_THEME);
                return true;
            case STEP_BOX64:
                // Skip the (already completed) rootfs installation page.
                showStep(rootFSInstalled ? STEP_THEME : STEP_ROOTFS);
                return true;
            case STEP_CONTAINER:
                showStep(STEP_BOX64);
                return true;
            case STEP_INPUT_CONTROLS:
                // Skip the (already completed) container creation page.
                showStep(containerCreated ? STEP_BOX64 : STEP_CONTAINER);
                return true;
            case STEP_STORES:
                showStep(STEP_INPUT_CONTROLS);
                return true;
            case STEP_FINISHED:
                showStep(STEP_STORES);
                return true;
            default:
                return true;
        }
    }

    public void onMainPermissionResult(boolean granted) {
        refreshCurrentPage();
        if (!granted && currentStep == STEP_PERMISSIONS) {
            AppUtils.showToast(getContext(), R.string.wizard_rootfs_need_permission);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == MAIN_STORAGE_PERMISSION_REQUEST_CODE) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            onMainPermissionResult(granted);
        }
        else if (requestCode == NOTIFICATION_PERMISSION_REQUEST_CODE) {
            refreshCurrentPage();
            if (!hasNotificationPermission()) {
                AppUtils.showToast(getContext(), R.string.wizard_need_notifications_permission, Toast.LENGTH_LONG);
            }
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == ALL_FILES_ACCESS_REQUEST_CODE
            || requestCode == NOTIFICATION_SETTINGS_REQUEST_CODE) refreshCurrentPage();
    }

    private void goToNext() {
        switch (currentStep) {
            case STEP_WELCOME:
                showStep(STEP_PERMISSIONS);
                break;
            case STEP_PERMISSIONS:
                if (!hasMainStoragePermission()) {
                    AppUtils.showToast(getContext(), R.string.wizard_need_files_permission, Toast.LENGTH_LONG);
                    break;
                }
                if (!hasNotificationPermission()) {
                    AppUtils.showToast(getContext(), R.string.wizard_need_notifications_permission, Toast.LENGTH_LONG);
                    break;
                }
                showStep(STEP_THEME);
                break;
            case STEP_THEME:
                // Skip the (already completed) rootfs installation page.
                showStep(rootFSInstalled ? STEP_BOX64 : STEP_ROOTFS);
                break;
            case STEP_BOX64:
                saveBox64Settings();
                // Skip the (already completed) container creation page.
                showStep(containerCreated ? STEP_INPUT_CONTROLS : STEP_CONTAINER);
                break;
            case STEP_CONTAINER:
                submitContainerPage();
                break;
            case STEP_INPUT_CONTROLS:
                showStep(STEP_STORES);
                break;
            case STEP_STORES:
                showStep(STEP_FINISHED);
                break;
            case STEP_FINISHED:
                finishWizard();
                break;
            default:
                break;
        }
    }

    private void goToPrevious() {
        switch (currentStep) {
            case STEP_PERMISSIONS:
                showStep(STEP_WELCOME);
                break;
            case STEP_THEME:
                // Theme is the furthest back once the rootfs is installed.
                if (!rootFSInstalled) showStep(STEP_PERMISSIONS);
                break;
            case STEP_ROOTFS:
                if (!rootFSInstalling) showStep(STEP_THEME);
                break;
            case STEP_BOX64:
                // Skip the (already completed) rootfs installation page.
                showStep(rootFSInstalled ? STEP_THEME : STEP_ROOTFS);
                break;
            case STEP_CONTAINER:
                showStep(STEP_BOX64);
                break;
            case STEP_INPUT_CONTROLS:
                // Skip the (already completed) container creation page.
                showStep(containerCreated ? STEP_BOX64 : STEP_CONTAINER);
                break;
            case STEP_STORES:
                showStep(STEP_INPUT_CONTROLS);
                break;
            case STEP_FINISHED:
                showStep(STEP_STORES);
                break;
            default:
                break;
        }
    }

    /**
     * Footer Skip action. On the stores page the copy explicitly offers to
     * skip that step, so it advances to the finish page instead of ending the
     * whole setup; the earlier configurable pages keep the original behaviour
     * of skipping the remainder of the wizard.
     */
    private void goToSkip() {
        if (currentStep == STEP_STORES) {
            showStep(STEP_FINISHED);
            return;
        }
        finishWizard();
    }

    private void finishWizard() {
        saveBox64Settings();
        markWizardCompleted(requireContext());
        MainActivity activity = (MainActivity)getActivity();
        if (activity != null) activity.finishWizard();
    }

    private void showStep(int step) {
        currentStep = step;
        preferences.edit().putInt(PREF_WIZARD_STEP, currentStep).apply();
        flWizardContent.removeAllViews();
        View page = getPageView(step);
        // The cached page may still be attached to the previous (destroyed)
        // content container when returning via the fragment back stack
        // (e.g. from the Box64 RC Manager) — detach it first, otherwise
        // addView() throws and the app appears to exit on back press.
        if (page.getParent() instanceof ViewGroup && page.getParent() != flWizardContent) {
            ((ViewGroup) page.getParent()).removeView(page);
        }
        flWizardContent.addView(page);
        updateTitles();
        updateFooter();
        WizardUiState.setNextEnabled(true);
        refreshCurrentPage();
        flWizardContent.post(this::updateTitles);
    }

    private View getPageView(int step) {
        View page = pageViews.get(step);
        if (page != null) return page;

        LayoutInflater inflater = LayoutInflater.from(getContext());
        switch (step) {
            case STEP_WELCOME:
                page = inflater.inflate(R.layout.startup_wizard_page_welcome, flWizardContent, false);
                initWelcomePage(page);
                break;
            case STEP_PERMISSIONS:
                page = inflater.inflate(R.layout.startup_wizard_page_permissions, flWizardContent, false);
                initPermissionsPage(page);
                break;
            case STEP_THEME:
                page = inflater.inflate(R.layout.startup_wizard_page_theme, flWizardContent, false);
                initThemePage(page);
                break;
            case STEP_ROOTFS:
                page = inflater.inflate(R.layout.startup_wizard_page_rootfs, flWizardContent, false);
                initRootFSPage(page);
                break;
            case STEP_BOX64:
                page = inflater.inflate(R.layout.startup_wizard_page_box64, flWizardContent, false);
                initBox64Page(page);
                break;
            case STEP_CONTAINER:
                page = inflater.inflate(R.layout.startup_wizard_page_container, flWizardContent, false);
                initContainerPage(page);
                break;
            case STEP_INPUT_CONTROLS:
                page = inflater.inflate(R.layout.startup_wizard_page_input_controls, flWizardContent, false);
                initInputControlsPage(page);
                break;
            case STEP_STORES:
                page = inflater.inflate(R.layout.startup_wizard_page_stores, flWizardContent, false);
                initStoresPage(page);
                break;
            case STEP_FINISHED:
            default:
                page = inflater.inflate(R.layout.startup_wizard_page_finished, flWizardContent, false);
                initFinishedPage(page);
                break;
        }
        pageViews.put(step, page);
        return page;
    }

    private void updateTitles() {
        if (getContext() == null) return;
        WizardUiState.setStepText(getString(R.string.wizard_step, currentStep + 1, STEP_COUNT));
        WizardUiState.setCurrentStep(currentStep);
        WizardUiState.setStepCount(STEP_COUNT);
        int titleResId;
        switch (currentStep) {
            case STEP_WELCOME: titleResId = R.string.wizard_welcome_title; break;
            case STEP_PERMISSIONS: titleResId = R.string.wizard_permissions_title; break;
            case STEP_THEME: titleResId = R.string.wizard_theme_title; break;
            case STEP_ROOTFS: titleResId = R.string.wizard_rootfs_title; break;
            case STEP_BOX64: titleResId = R.string.wizard_box64_title; break;
            case STEP_CONTAINER: titleResId = R.string.wizard_container_title; break;
            case STEP_INPUT_CONTROLS: titleResId = R.string.wizard_input_controls_title; break;
            case STEP_STORES: titleResId = R.string.wizard_stores_title; break;
            case STEP_FINISHED:
            default: titleResId = R.string.wizard_finished_title; break;
        }
        WizardUiState.setTitleText(getString(titleResId));
    }

    private void updateFooter() {
        if (getContext() == null) return;
        switch (currentStep) {
            case STEP_WELCOME:
                WizardUiState.setShowPrevious(false);
                WizardUiState.setShowSkip(false);
                WizardUiState.setShowNext(true);
                WizardUiState.setNextText(getString(R.string.wizard_next));
                break;
            case STEP_PERMISSIONS:
                WizardUiState.setShowPrevious(true);
                WizardUiState.setShowSkip(false);
                WizardUiState.setShowNext(true);
                WizardUiState.setNextText(getString(R.string.wizard_next));
                break;
            case STEP_THEME:
                // Furthest back once the rootfs is installed: no Previous
                // button (and system Back does nothing) on this page then.
                WizardUiState.setShowPrevious(!rootFSInstalled);
                WizardUiState.setShowSkip(false);
                WizardUiState.setShowNext(true);
                WizardUiState.setNextText(getString(R.string.wizard_next));
                break;
            case STEP_ROOTFS:
                WizardUiState.setShowPrevious(false);
                WizardUiState.setShowSkip(false);
                WizardUiState.setShowNext(false);
                break;
            case STEP_BOX64:
                // Previous returns to Theme, skipping the completed rootfs page.
                WizardUiState.setShowPrevious(true);
                WizardUiState.setShowSkip(true);
                WizardUiState.setShowNext(true);
                WizardUiState.setNextText(getString(R.string.wizard_next));
                break;
            case STEP_CONTAINER:
            case STEP_INPUT_CONTROLS:
            case STEP_STORES:
                WizardUiState.setShowPrevious(true);
                WizardUiState.setShowSkip(true);
                WizardUiState.setShowNext(true);
                WizardUiState.setNextText(getString(R.string.wizard_next));
                break;
            case STEP_FINISHED:
            default:
                WizardUiState.setShowPrevious(true);
                WizardUiState.setShowSkip(false);
                WizardUiState.setShowNext(true);
                WizardUiState.setNextText(getString(R.string.ok));
                break;
        }
    }

    private void refreshCurrentPage() {
        View page = pageViews.get(currentStep);
        if (page == null) return;
        if (currentStep == STEP_PERMISSIONS) refreshPermissionStatus();
        else if (currentStep == STEP_ROOTFS) refreshRootFSPage();
    }

    // Welcome / finished pages (static Compose content)

    private void initWelcomePage(View page) {
        ComposeView composeWelcome = page.findViewById(R.id.ComposeWizardWelcome);
        if (composeWelcome != null) WizardPages.bindWelcome(composeWelcome);
    }

    private void initFinishedPage(View page) {
        ComposeView composeFinished = page.findViewById(R.id.ComposeWizardFinished);
        if (composeFinished != null) WizardPages.bindFinished(composeFinished);
    }

    // Theme page (Compose customiser, shared with the main-menu Theme screen)

    private void initThemePage(View page) {
        WizardThemePage.bind(page.findViewById(R.id.ComposeWizardTheme));
    }

    // Permissions page (main Files access required, All Files access optional)

    private boolean hasMainStoragePermission() {
        Context context = getContext();
        return context != null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return hasMainStoragePermission();
        try {
            return Environment.isExternalStorageManager();
        }
        catch (Exception e) {
            return false;
        }
    }

    private boolean hasNotificationPermission() {
        Context context = getContext();
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= 33
            && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager manager = (NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
        return manager != null && manager.areNotificationsEnabled();
    }

    /**
     * Requests the notifications permission, falling back to the system
     * notification settings whenever no permission popup can be shown —
     * permanently denied ("don't ask again"), or already granted at runtime
     * level but switched off at app level. The latter is the common case on
     * Android 13+ for this app (targetSdk below 33 auto-grants the runtime
     * permission, so {@code requestPermissions} returns instantly without a
     * popup and some devices appeared to do nothing when tapping Grant).
     */
    private void requestNotificationPermission() {
        Context context = getContext();
        if (context == null) return;
        com.winlator.socialhub.SocialHubNotificationChecker.ensureChannels(context);

        if (Build.VERSION.SDK_INT >= 33
            && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            boolean askedBefore = preferences.getBoolean(PREF_NOTIFICATION_PERMISSION_ASKED, false);
            if (!askedBefore || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                preferences.edit().putBoolean(PREF_NOTIFICATION_PERMISSION_ASKED, true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION_REQUEST_CODE);
                return;
            }
            // Permanently denied: the system will not show the popup again.
        }
        openNotificationSettings();
    }

    private void openNotificationSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().getPackageName());
            startActivityForResult(intent, NOTIFICATION_SETTINGS_REQUEST_CODE);
        }
        catch (Exception e) {
            try {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.parse("package:" + requireContext().getPackageName()));
                startActivityForResult(intent, NOTIFICATION_SETTINGS_REQUEST_CODE);
            }
            catch (Exception ignored) {}
        }
    }

    private void initPermissionsPage(View page) {
        preferences.edit().putBoolean(PREF_NOTIFICATION_PERMISSION_REQUESTED, true).apply();
        ComposeView composePermissions = page.findViewById(R.id.ComposeWizardPermissions);
        if (composePermissions != null) {
            WizardPages.bindPermissions(composePermissions,
                this::requestMainStoragePermission,
                this::requestAllFilesAccess,
                this::requestNotificationPermission);
        }
    }

    private void refreshPermissionStatus() {
        boolean mainGranted = hasMainStoragePermission();
        boolean notificationsGranted = hasNotificationPermission();
        WizardUiState.setPermMainGranted(mainGranted);
        WizardUiState.setPermAllFilesGranted(hasAllFilesAccess());
        WizardUiState.setPermNotificationsGranted(notificationsGranted);
        // Files access and Notifications are both required to continue from
        // this page (All Files access stays optional).
        WizardUiState.setNextEnabled(mainGranted && notificationsGranted);
    }

    private void requestMainStoragePermission() {
        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE},
            MAIN_STORAGE_PERMISSION_REQUEST_CODE);
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            requestMainStoragePermission();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + requireContext().getPackageName()));
            startActivityForResult(intent, ALL_FILES_ACCESS_REQUEST_CODE);
        }
        catch (Exception e) {
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), ALL_FILES_ACCESS_REQUEST_CODE);
            }
            catch (Exception ignored) {}
        }
    }

    // RootFS page (install starts automatically, blocked without the main Files access permission)

    private void initRootFSPage(View page) {
        if (getContext() != null) {
            WizardUiState.setRootfsStatusText(getString(R.string.wizard_rootfs_need_permission));
            WizardUiState.setRootfsProgress(0);
        }
        ComposeView composeRootFS = page.findViewById(R.id.ComposeWizardRootfs);
        if (composeRootFS != null) {
            WizardPages.bindRootfs(composeRootFS, () -> {
                if (rootFSFailed) {
                    rootFSFailed = false;
                    refreshRootFSPage();
                }
                else if (!rootFSInstalling && !RootFS.find(requireContext()).isValid() && !hasMainStoragePermission()) {
                    showStep(STEP_PERMISSIONS);
                }
            });
        }
    }

    private void refreshRootFSPage() {
        if (rootFSInstalling) return;

        rootFSInstalled = RootFS.find(requireContext()).isValid();
        if (rootFSInstalled) {
            rootFSFailed = false;
            WizardUiState.setRootfsStatusText(getString(R.string.wizard_rootfs_installed));
            if (currentStep == STEP_ROOTFS) {
                View postTarget = pageViews.get(STEP_ROOTFS);
                if (postTarget == null) postTarget = flWizardContent;
                if (postTarget != null) {
                    postTarget.postDelayed(() -> {
                        if (isAdded() && currentStep == STEP_ROOTFS && RootFS.find(requireContext()).isValid()) showStep(STEP_BOX64);
                    }, 800);
                }
            }
        }
        else if (!hasMainStoragePermission()) {
            rootFSFailed = false;
            WizardUiState.setRootfsStatusText(getString(R.string.wizard_rootfs_need_permission));
        }
        else {
            startRootFSInstall();
        }
    }

    private void startRootFSInstall() {
        View page = pageViews.get(STEP_ROOTFS);
        MainActivity activity = (MainActivity)getActivity();
        if (page == null || activity == null || rootFSInstalling) return;

        if (!hasMainStoragePermission()) {
            refreshRootFSPage();
            AppUtils.showToast(getContext(), R.string.wizard_rootfs_need_permission);
            return;
        }

        rootFSInstalling = true;
        rootFSFailed = false;
        WizardUiState.setRootfsStatusText(getString(R.string.installing_system_files));
        WizardUiState.setRootfsProgress(0);

        RootFSInstaller.install(activity, (progress) -> {
            if (!isAdded()) return;
            WizardUiState.setRootfsProgress(progress);
        }, (success) -> {
            rootFSInstalling = false;
            if (!isAdded()) return;
            if (success) {
                rootFSInstalled = true;
                WizardUiState.setRootfsProgress(100);
                WizardUiState.setRootfsStatusText(getString(R.string.wizard_rootfs_installed));
                View postTarget = pageViews.get(STEP_ROOTFS);
                if (postTarget == null) postTarget = flWizardContent;
                if (postTarget != null) {
                    postTarget.postDelayed(() -> {
                        if (isAdded() && currentStep == STEP_ROOTFS) showStep(STEP_BOX64);
                    }, 800);
                }
            }
            else {
                rootFSFailed = true;
                WizardUiState.setRootfsStatusText(getString(R.string.unable_to_install_system_files) + "\n" + getString(R.string.wizard_tap_to_retry));
            }
        });
    }

    // Box64 & Wine page (same Box64 Preset options as Settings, plus Wine install manager like Settings)

    private void initBox64Page(View page) {
        refreshBox64Presets();
        ComposeView composeBox64 = page.findViewById(R.id.ComposeWizardBox64);
        if (composeBox64 != null) {
            WizardPages.bindBox64(composeBox64,
                (selectedId) -> WizardUiState.setBox64SelectedPresetId(
                    selectedId == null || selectedId.isEmpty() ? Box64Preset.DEFAULT : selectedId),
                this::onAddBox64Preset,
                this::onEditBox64Preset,
                this::onDuplicateBox64Preset,
                this::onRemoveBox64Preset,
                this::onManageBox64RC,
                this::onOpenContentsManager);
        }
    }

    private String getSelectedBox64PresetId() {
        String selectedId = WizardUiState.getBox64SelectedPresetId().getValue();
        return selectedId == null || selectedId.isEmpty() ? Box64Preset.DEFAULT : selectedId;
    }

    private void refreshBox64Presets() {
        Context context = getContext();
        if (context == null) return;
        List<Box64Preset> presets = Box64PresetManager.getPresets(context);
        WizardUiState.setBox64Presets(presets);

        String selectedId = preferences.getString("box64_preset", Box64Preset.DEFAULT);
        String resolvedId = presets.isEmpty() ? Box64Preset.DEFAULT : presets.get(0).id;
        for (Box64Preset preset : presets) {
            if (preset.id.equals(selectedId)) {
                resolvedId = preset.id;
                break;
            }
        }
        WizardUiState.setBox64SelectedPresetId(resolvedId);
    }

    private void onAddBox64Preset() {
        Context context = getContext();
        if (context == null) return;
        Box64EditPresetDialog dialog = new Box64EditPresetDialog(context, null);
        dialog.setOnConfirmCallback(this::refreshBox64Presets);
        dialog.show();
    }

    private void onEditBox64Preset() {
        Context context = getContext();
        if (context == null) return;
        Box64EditPresetDialog dialog = new Box64EditPresetDialog(context, getSelectedBox64PresetId());
        dialog.setOnConfirmCallback(this::refreshBox64Presets);
        dialog.show();
    }

    private void onDuplicateBox64Preset() {
        Context context = getContext();
        if (context == null) return;
        Box64PresetManager.duplicatePreset(context, getSelectedBox64PresetId());
        refreshBox64Presets();
        List<Box64Preset> presets = WizardUiState.getBox64Presets().getValue();
        if (presets != null && !presets.isEmpty()) {
            WizardUiState.setBox64SelectedPresetId(presets.get(presets.size() - 1).id);
        }
    }

    private void onRemoveBox64Preset() {
        Context context = getContext();
        if (context == null) return;
        final String presetId = getSelectedBox64PresetId();
        if (!presetId.startsWith(Box64Preset.CUSTOM)) {
            AppUtils.showToast(context, R.string.you_cannot_remove_this_preset);
            return;
        }
        ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_preset, () -> {
            Box64PresetManager.removePreset(context, presetId);
            refreshBox64Presets();
        });
    }

    private void onManageBox64RC() {
        saveBox64Settings();
        MainActivity activity = (MainActivity) getActivity();
        if (activity == null) return;
        activity.getSupportFragmentManager().beginTransaction()
            .replace(R.id.FLFragmentContainer, new Box64RCFragment())
            .addToBackStack(null)
            .commit();
    }

    private void onOpenContentsManager() {
        saveBox64Settings();
        MainActivity activity = (MainActivity) getActivity();
        if (activity != null) activity.openContentsManagerFromWizard();
    }

    private void saveBox64Settings() {
        View page = pageViews.get(STEP_BOX64);
        if (page == null) return;
        String selectedId = WizardUiState.getBox64SelectedPresetId().getValue();
        List<Box64Preset> presets = WizardUiState.getBox64Presets().getValue();
        if (selectedId == null || selectedId.isEmpty() || presets == null || presets.isEmpty()) {
            selectedId = Box64Preset.DEFAULT;
        }
        preferences.edit()
            .putString("box64_preset", selectedId)
            .apply();
    }

    // Container page (same UI as New Container, embedded as a child fragment)

    private ContainerDetailFragment.OnContainerCreatedListener containerCreatedListener = (container) -> {
        if (!isAdded()) return;
        WizardUiState.setNextEnabled(true);
        if (container != null) containerCreated = true;
        if (container != null && currentStep == STEP_CONTAINER) showStep(STEP_INPUT_CONTROLS);
    };

    private void recoverChildFragments() {
        Fragment existingContainer = getChildFragmentManager().findFragmentById(R.id.FLContainerHost);
        if (existingContainer instanceof ContainerDetailFragment) {
            containerDetailFragment = (ContainerDetailFragment)existingContainer;
            containerDetailFragment.setOnContainerCreatedListener(containerCreatedListener);
            containerDetailFragment.setConfirmButtonVisible(false);
        }
        Fragment existingInputControls = getChildFragmentManager().findFragmentById(R.id.FLInputControlsHost);
        if (existingInputControls instanceof InputControlsFragment) inputControlsFragment = (InputControlsFragment)existingInputControls;
        Fragment existingStores = getChildFragmentManager().findFragmentById(R.id.FLStoresHost);
        if (existingStores instanceof StoresFragment) storesFragment = (StoresFragment)existingStores;
    }

    private void initContainerPage(View page) {
        if (containerDetailFragment == null) {
            containerDetailFragment = new ContainerDetailFragment();
            containerDetailFragment.setOnContainerCreatedListener(containerCreatedListener);
            containerDetailFragment.setConfirmButtonVisible(false);
            getChildFragmentManager().beginTransaction()
                .replace(R.id.FLContainerHost, containerDetailFragment)
                .commit();
        }
    }

    private void submitContainerPage() {
        if (containerDetailFragment != null && containerDetailFragment.isAdded() && containerDetailFragment.submitContainer()) {
            WizardUiState.setNextEnabled(false);
        }
    }

    // Input controls page (same options as the Input Controls menu, embedded as a child fragment)

    private void initInputControlsPage(View page) {
        if (inputControlsFragment == null) {
            inputControlsFragment = new InputControlsFragment(0);
            getChildFragmentManager().beginTransaction()
                .replace(R.id.FLInputControlsHost, inputControlsFragment)
                .commit();
        }
    }

    // Game stores page (same store hub as the Game Stores menu, embedded as a
    // child fragment; each card opens that store's own activity, which handles
    // sign-in when logged out and the downloadable library once signed in, so
    // accounts set up here are ready to use without visiting the main menu)

    private void initStoresPage(View page) {
        if (storesFragment == null) {
            storesFragment = new StoresFragment();
            getChildFragmentManager().beginTransaction()
                .replace(R.id.FLStoresHost, storesFragment)
                .commit();
        }
    }
}
