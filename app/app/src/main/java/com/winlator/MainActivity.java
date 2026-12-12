package com.winlator;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.view.MenuItem;

import androidx.annotation.IntRange;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.compose.ui.platform.ComposeView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.PreferenceManager;

import com.winlator.container.ContainerManager;
import com.winlator.contentdialog.AboutDialog;
import com.winlator.contentdialog.SaveEditDialog;
import com.winlator.contentdialog.SaveSettingsDialog;
import com.winlator.saves.Save;
import com.winlator.saves.SaveManager;
import com.winlator.socialhub.SocialHubFragment;
import com.winlator.socialhub.SocialHubNotificationScheduler;
import com.winlator.core.AppUtils;
import com.winlator.core.Callback;
import com.winlator.core.LocaleHelper;
import com.winlator.core.PreloaderDialog;
import com.winlator.ui.AppDrawerHost;
import com.winlator.ui.MainUiState;
import com.winlator.ui.theme.AppThemeState;
import com.winlator.xenvironment.RootFSInstaller;

public class MainActivity extends AppCompatActivity {
    public static final boolean DEBUG_MODE = false; // FIXME change to false
    public static final @IntRange(from = 1, to = 19) byte CONTAINER_PATTERN_COMPRESSION_LEVEL = 9;
    public static final byte PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE = 1;
    public static final byte OPEN_FILE_REQUEST_CODE = 2;
    public static final byte EDIT_INPUT_CONTROLS_REQUEST_CODE = 3;
    public static final byte OPEN_DIRECTORY_REQUEST_CODE = 4;
    public static final byte PERMISSION_POST_NOTIFICATIONS_REQUEST_CODE = 5;
    private DrawerLayout drawerLayout;
    public final PreloaderDialog preloaderDialog = new PreloaderDialog(this);
    private boolean editInputControls = false;
    private int selectedProfileId;
    private Callback<Uri> openFileCallback;
    private Callback<Intent> openIntentCallback;
    private SharedPreferences preferences;
    private Fragment currentFragment;
    private SaveSettingsDialog saveSettingsDialog;
    private SaveEditDialog saveEditDialog;
    private SaveManager saveManager;
    private ContainerManager containerManager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppThemeState.init(this);
        AppUtils.setActivityTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.main_activity);

        drawerLayout = findViewById(R.id.DrawerLayout);
        AppDrawerHost.setup((ComposeView)findViewById(R.id.ComposeDrawer), this);
        updateStorageFooter();

        setSupportActionBar(findViewById(R.id.Toolbar));
        ActionBar actionBar = getSupportActionBar();
        actionBar.setDisplayHomeAsUpEnabled(true);

        preferences = PreferenceManager.getDefaultSharedPreferences(this);
        SocialHubNotificationScheduler.schedule(this);

        saveManager = new SaveManager(this);
        containerManager = new ContainerManager(this);

        Intent intent = getIntent();
        editInputControls = intent.getBooleanExtra("edit_input_controls", false);
        if (editInputControls) {
            selectedProfileId = intent.getIntExtra("selected_profile_id", 0);
            actionBar.setHomeAsUpIndicator(R.drawable.icon_action_bar_back);
            selectDrawerMenuItem(R.id.menu_item_input_controls);
        }
        else {
            boolean showShortcutsFirst = preferences.getBoolean("show_shortcuts_first", false);
            int selectedMenuItemId = intent.getIntExtra("selected_menu_item_id", 0);
            int menuItemId = selectedMenuItemId > 0 ? selectedMenuItemId : (showShortcutsFirst ? R.id.menu_item_shortcuts : R.id.menu_item_containers);

            actionBar.setHomeAsUpIndicator(R.drawable.icon_action_bar_menu);
            int containerId = intent.getIntExtra("container_id", 0);
            String startPath = intent.getStringExtra("start_path");
            boolean hasFileManagerDeepLink = containerId > 0 && startPath != null;
            if (StartupWizardFragment.shouldShowWizard(this) && !hasFileManagerDeepLink) {
                showStartupWizard();
                return;
            }
            selectDrawerMenuItem(menuItemId);
            if (!requestAppPermissions()) RootFSInstaller.installIfNeeded(this);

            if (hasFileManagerDeepLink) {
                showFragment(new ContainerFileManagerFragment(containerId, startPath));
            }
        }
        requestNotificationPermissionIfNeeded();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
            && !preferences.getBoolean(StartupWizardFragment.PREF_NOTIFICATION_PERMISSION_REQUESTED, false)
            && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            preferences.edit().putBoolean(StartupWizardFragment.PREF_NOTIFICATION_PERMISSION_REQUESTED, true).apply();
            com.winlator.socialhub.SocialHubNotificationChecker.ensureChannels(this);
            ActivityCompat.requestPermissions(this,
                new String[]{Manifest.permission.POST_NOTIFICATIONS},
                PERMISSION_POST_NOTIFICATIONS_REQUEST_CODE);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.hasExtra("socialhub_tab")) {
            showFragment(SocialHubFragment.forTab(intent.getIntExtra("socialhub_tab", SocialHubFragment.TAB_NEWS)));
            MainUiState.setSelectedMenu(R.id.menu_item_social_hub);
        }
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.setSystemLocale(newBase));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (isWizardActive()) return;
        if (requestCode == PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                RootFSInstaller.installIfNeeded(this);
            }
            else finish();
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (saveSettingsDialog != null && saveSettingsDialog.isShowing()) {
            saveSettingsDialog.onActivityResult(requestCode, resultCode, data);
            return;
        }
        else if (saveEditDialog != null && saveEditDialog.isShowing()) {
            saveEditDialog.onActivityResult(requestCode, resultCode, data);
            return;
        }
        if (requestCode == MainActivity.OPEN_FILE_REQUEST_CODE && resultCode == Activity.RESULT_OK && data != null) {
            if (openIntentCallback != null) {
                openIntentCallback.call(data);
                openIntentCallback = null;
            }
            else if (openFileCallback != null) {
                openFileCallback.call(data.getData());
                openFileCallback = null;
            }
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            newConfig.orientation == Configuration.ORIENTATION_PORTRAIT) {
            if (currentFragment instanceof ContainerFileManagerFragment) {
                ((ContainerFileManagerFragment)currentFragment).onOrientationChanged();
            }
            else if (currentFragment instanceof ShortcutsFragment) {
                ((ShortcutsFragment)currentFragment).onOrientationChanged();
            }
        }
    }

    @Override
    public void onBackPressed() {
        FragmentManager fragmentManager = getSupportFragmentManager();
        if (currentFragment instanceof StartupWizardFragment) {
            if (fragmentManager.getBackStackEntryCount() > 0) {
                fragmentManager.popBackStack();
                return;
            }
            ((StartupWizardFragment)currentFragment).onBackPressed();
            return;
        }
        if (fragmentManager.getBackStackEntryCount() > 0) {
            fragmentManager.popBackStack();
            return;
        }
        if (currentFragment != null && currentFragment.isVisible()) {
            if (currentFragment instanceof SocialHubFragment) {
                if (((SocialHubFragment)currentFragment).onBackPressed()) return;
            }
            if (currentFragment instanceof ContainerFileManagerFragment) {
                ContainerFileManagerFragment fileManagerFragment = (ContainerFileManagerFragment)currentFragment;
                if (fileManagerFragment.onBackPressed()) return;
            }
            else if (currentFragment instanceof ShortcutsFragment) {
                if (((ShortcutsFragment)currentFragment).onBackPressed()) return;
            }
            else if (currentFragment instanceof ContainersFragment) {
                finish();
            }
        }

        selectDrawerMenuItem(R.id.menu_item_containers);
    }

    public void setOpenFileCallback(Callback<Uri> openFileCallback) {
        this.openFileCallback = openFileCallback;
    }

    public void setOpenIntentCallback(Callback<Intent> openIntentCallback) {
        this.openIntentCallback = openIntentCallback;
    }

    private boolean requestAppPermissions() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return false;

        String[] permissions = new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE};
        ActivityCompat.requestPermissions(this, permissions, PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem menuItem) {
        int itemId = menuItem.getItemId();
        if (itemId == R.id.menu_item_home ||
            itemId == R.id.menu_item_view_style ||
            itemId == R.id.menu_item_new_folder) {
            return super.onOptionsItemSelected(menuItem);
        }
        else if (itemId == R.id.saves_menu_add) {
            showSaveSettingsDialog(null);
            return true;
        }
        else if (itemId == R.id.saves_menu_import) {
            // Let SavesFragment handle the import intent
            return false;
        }
        else if (itemId == android.R.id.home && currentFragment instanceof StartupWizardFragment
                 && getSupportFragmentManager().getBackStackEntryCount() > 0) {
            getSupportFragmentManager().popBackStack();
            return true;
        }
        else {
            if (editInputControls) {
                setResult(RESULT_OK);
                finish();
            }
            else {
                if (currentFragment instanceof ContainerFileManagerFragment) {
                    ContainerFileManagerFragment fileManagerFragment = (ContainerFileManagerFragment)currentFragment;
                    if (fileManagerFragment.onOptionsMenuClicked()) return true;
                }
                else if (currentFragment instanceof ShortcutsFragment) {
                    if (((ShortcutsFragment)currentFragment).onOptionsMenuClicked()) return true;
                }
                drawerLayout.openDrawer(GravityCompat.START);
            }
            return true;
        }
    }

    /** Called by the Compose drawer and by Java callers that need to switch screens. */
    public void selectDrawerMenuItem(int itemId) {
        FragmentManager fragmentManager = getSupportFragmentManager();
        if (fragmentManager.getBackStackEntryCount() > 0) {
            fragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        }

        switch (itemId) {
            case R.id.menu_item_shortcuts:
                preferences.edit().putBoolean("show_shortcuts_first", true).apply();
                showFragment(new ShortcutsFragment());
                break;
            case R.id.menu_item_stores:
                showFragment(new StoresFragment());
                break;
            case R.id.menu_item_containers:
                preferences.edit().putBoolean("show_shortcuts_first", false).apply();
                showFragment(new ContainersFragment());
                break;
            case R.id.menu_item_contents:
                showFragment(new ContentsManagerFragment());
                break;
            case R.id.menu_item_input_controls:
                showFragment(new InputControlsFragment(selectedProfileId));
                break;
            case R.id.menu_item_saves:
                showFragment(new SavesFragment());
                break;
            case R.id.menu_item_box64_rc:
                showFragment(new Box64RCFragment());
                break;
            case R.id.menu_item_appearance:
                showFragment(new AppearanceFragment());
                break;
            case R.id.menu_item_settings:
                showFragment(new SettingsFragment());
                break;
            case R.id.menu_item_device:
                showFragment(new DeviceFragment());
                break;
            case R.id.menu_item_social_hub:
                int socialHubTab = getIntent().getIntExtra("socialhub_tab", -1);
                getIntent().removeExtra("socialhub_tab");
                showFragment(socialHubTab >= 0 ? SocialHubFragment.forTab(socialHubTab) : new SocialHubFragment());
                break;
            case R.id.menu_item_about:
                showAboutDialog();
                return;
        }
        MainUiState.setSelectedMenu(itemId);
    }

    /** Backwards-compatible bridge used by legacy fragments. */
    public void navigateToMenuItem(int itemId) {
        selectDrawerMenuItem(itemId);
    }

    public void showAboutDialog() {
        if (drawerLayout != null) drawerLayout.closeDrawer(GravityCompat.START);
        (new AboutDialog(this)).show();
    }

    public void showFragment(Fragment fragment) {
        FragmentManager fragmentManager = getSupportFragmentManager();
        fragmentManager.beginTransaction()
            .replace(R.id.FLFragmentContainer, fragment)
            .commit();

        drawerLayout.closeDrawer(GravityCompat.START);
        currentFragment = fragment;
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStorageFooter();
    }

    private void updateStorageFooter() {
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            long blockSize = stat.getBlockSizeLong();
            long totalBlocks = stat.getBlockCountLong();
            long availableBlocks = stat.getAvailableBlocksLong();
            long totalBytes = totalBlocks * blockSize;
            long availableBytes = availableBlocks * blockSize;
            long usedBytes = totalBytes - availableBytes;
            MainUiState.setStorage(usedBytes, totalBytes);
        }
        catch (Exception e) {}
    }

    public void showSaveEditDialog(Save saveToEdit) {
        saveEditDialog = new SaveEditDialog(this, saveManager, containerManager, saveToEdit);
        saveEditDialog.show();
    }

    public void showSaveSettingsDialog(Save saveToEdit) {
        if (saveToEdit != null) {
            showSaveEditDialog(saveToEdit);
            return;
        }
        saveSettingsDialog = new SaveSettingsDialog(this, saveManager, containerManager);
        saveSettingsDialog.show();
    }

    public void onSaveAdded() {
        Fragment current = getSupportFragmentManager().findFragmentById(R.id.FLFragmentContainer);
        if (current instanceof SavesFragment) {
            ((SavesFragment) current).refreshSavesList();
        }
        else if (currentFragment instanceof SavesFragment) {
            ((SavesFragment) currentFragment).refreshSavesList();
        }
    }

    public boolean isWizardActive() {
        return currentFragment instanceof StartupWizardFragment;
    }

    private void showStartupWizard() {
        MainUiState.setWizardActive(true);
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        applyWizardChrome();
        Fragment restored = getSupportFragmentManager().findFragmentById(R.id.FLFragmentContainer);
        showFragment(restored instanceof StartupWizardFragment ? restored : new StartupWizardFragment());
    }

    public void applyWizardChrome() {
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(false);
            actionBar.hide();
        }
    }

    /** Opens the contents hub from inside the wizard without finishing it. */
    public void openContentsManagerFromWizard() {
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.show();
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setHomeAsUpIndicator(R.drawable.icon_action_bar_back);
        }
        refreshToolbarTheme();
        getSupportFragmentManager().beginTransaction()
            .replace(R.id.FLFragmentContainer, new ContentsManagerFragment())
            .addToBackStack(null)
            .commit();
    }

    public void finishWizard() {
        StartupWizardFragment.markWizardCompleted(this);
        MainUiState.setWizardActive(false);
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.show();
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setHomeAsUpIndicator(R.drawable.icon_action_bar_menu);
        }
        refreshToolbarTheme();
        selectDrawerMenuItem(R.id.menu_item_containers);
    }

    private int shellBackgroundColor = 0;
    private int shellForegroundColor = 0;
    private int shellWindowColor = 0;

    /** Applies the Compose colour scheme to the legacy AppCompat toolbar and window chrome. */
    public void applyShellTheme(int backgroundColor, int foregroundColor, int windowBackgroundColor) {
        shellBackgroundColor = backgroundColor;
        shellForegroundColor = foregroundColor;
        shellWindowColor = windowBackgroundColor;
        Toolbar toolbar = findViewById(R.id.Toolbar);
        if (toolbar == null) return;

        toolbar.setBackgroundColor(backgroundColor);
        toolbar.setTitleTextColor(foregroundColor);
        toolbar.setSubtitleTextColor(foregroundColor);
        tintToolbarDrawable(toolbar.getNavigationIcon(), foregroundColor, toolbar::setNavigationIcon);
        tintToolbarDrawable(toolbar.getOverflowIcon(), foregroundColor, toolbar::setOverflowIcon);

        if (drawerLayout != null) drawerLayout.setBackgroundColor(windowBackgroundColor);

        getWindow().setStatusBarColor(backgroundColor);
        getWindow().setNavigationBarColor(backgroundColor);
        boolean lightBackground = Color.luminance(backgroundColor) > 0.5f;
        WindowInsetsControllerCompat controller =
            new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(lightBackground);
        controller.setAppearanceLightNavigationBars(lightBackground);
    }

    private void refreshToolbarTheme() {
        if (shellBackgroundColor != 0) {
            applyShellTheme(shellBackgroundColor, shellForegroundColor, shellWindowColor);
        }
    }

    private static void tintToolbarDrawable(Drawable drawable, int color, java.util.function.Consumer<Drawable> setter) {
        if (drawable == null) return;
        Drawable tinted = drawable.mutate();
        tinted.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        setter.accept(tinted);
    }
}
