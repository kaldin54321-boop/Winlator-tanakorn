package com.winlator.socialhub.gameconfig;

import android.app.Activity;
import android.widget.EditText;

import androidx.fragment.app.Fragment;

import com.winlator.R;
import com.winlator.container.Shortcut;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.core.PreloaderDialog;
import com.winlator.socialhub.NetUtils;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class GameConfigShareDialog {
    private GameConfigShareDialog() {}

    public static void show(Fragment fragment, Shortcut shortcut) {
        if (fragment.getContext() == null || fragment.getActivity() == null) return;
        if (!NetUtils.isOnline(fragment.getContext())) {
            AppUtils.showToast(fragment.getContext(), NetUtils.OFFLINE_TEXT);
            return;
        }
        if (ExecutableLocator.getExecutableFile(shortcut) == null) {
            AppUtils.showToast(fragment.getContext(), "The shortcut's game EXE could not be found");
            return;
        }

        ContentDialog dialog = new ContentDialog(fragment.getContext(), R.layout.community_game_config_upload_dialog);
        dialog.setTitle(R.string.community_config_share);
        dialog.setIcon(R.drawable.icon_popup_menu_duplicate);
        EditText gameName = dialog.findViewById(R.id.ETCommunityGameName);
        EditText title = dialog.findViewById(R.id.ETCommunityConfigTitle);
        EditText author = dialog.findViewById(R.id.ETCommunityAuthor);
        EditText notes = dialog.findViewById(R.id.ETCommunityNotes);
        gameName.setText(shortcut.name);
        title.setText(shortcut.name + " configuration");
        dialog.setConfirmText(R.string.community_config_upload);

        dialog.setOnConfirmCallback(() -> {
            String game = gameName.getText().toString().trim();
            String configTitle = title.getText().toString().trim();
            if (game.isEmpty() || configTitle.isEmpty()) {
                AppUtils.showToast(fragment.getContext(), R.string.community_config_required_fields);
                return;
            }
            upload(fragment, shortcut, game, configTitle,
                author.getText().toString().trim(), notes.getText().toString().trim());
        });
        dialog.show();
    }

    private static void upload(Fragment fragment, Shortcut shortcut, String gameName, String title,
                               String author, String notes) {
        Activity activity = fragment.getActivity();
        if (activity == null) return;
        PreloaderDialog preloader = new PreloaderDialog(activity);
        preloader.show(R.string.community_config_uploading);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> {
            GameConfigPackage.ExportResult result = null;
            try {
                result = GameConfigPackage.export(fragment.requireContext(), shortcut, gameName, title, author, notes);
                GameConfigApi.upload(fragment.requireContext(), result);
                activity.runOnUiThread(() -> {
                    preloader.close();
                    if (!fragment.isAdded()) return;
                    ContentDialog success = new ContentDialog(fragment.requireContext());
                    success.setTitle(R.string.community_config_share);
                    success.setMessage(R.string.community_config_upload_success);
                    success.setCancelVisible(false);
                    success.show();
                });
            }
            catch (Exception e) {
                String message = errorMessage(e);
                activity.runOnUiThread(() -> {
                    preloader.close();
                    if (fragment.isAdded()) AppUtils.showToast(fragment.requireContext(),
                        fragment.getString(R.string.community_config_upload_failed, message));
                });
            }
            finally {
                if (result != null) FileUtils.delete(result.file.getParentFile());
                executor.shutdown();
            }
        });
    }

    private static String errorMessage(Exception error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) message = error.getClass().getSimpleName();
        message = message.replaceAll("\\s+", " ").trim();
        return message.length() > 400 ? message.substring(0, 400) : message;
    }
}
