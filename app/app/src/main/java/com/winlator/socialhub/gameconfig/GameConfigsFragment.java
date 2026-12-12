package com.winlator.socialhub.gameconfig;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.winlator.R;
import com.winlator.container.Container;
import com.winlator.container.Shortcut;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.core.PreloaderDialog;
import com.winlator.socialhub.NetUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class GameConfigsFragment extends Fragment {
    private Context context;
    private ExecutorService executor;
    private SwipeRefreshLayout swipeRefresh;
    private TextView emptyView;
    private ConfigAdapter adapter;
    private final ArrayList<JSONObject> configs = new ArrayList<>();
    private boolean loading;
    private int viewGeneration;
    private PreloaderDialog importProgress;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        context = requireContext();
        executor = Executors.newSingleThreadExecutor();
        viewGeneration++;
        View view = inflater.inflate(R.layout.community_game_configs_fragment, container, false);
        swipeRefresh = view.findViewById(R.id.CommunityConfigSwipeRefresh);
        emptyView = view.findViewById(R.id.TVCommunityConfigEmpty);
        RecyclerView recyclerView = view.findViewById(R.id.CommunityConfigRecyclerView);
        recyclerView.setLayoutManager(new LinearLayoutManager(context));
        adapter = new ConfigAdapter();
        recyclerView.setAdapter(adapter);
        swipeRefresh.setOnRefreshListener(() -> loadConfigs(true));
        EditText search = view.findViewById(R.id.ETCommunityConfigSearch);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (adapter != null) adapter.filter(s.toString());
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        loadConfigs(false);
        return view;
    }

    @Override
    public void onDestroyView() {
        viewGeneration++;
        loading = false;
        if (executor != null) executor.shutdownNow();
        if (importProgress != null) importProgress.close();
        executor = null;
        adapter = null;
        swipeRefresh = null;
        emptyView = null;
        super.onDestroyView();
    }

    public void refreshOfflineState() {
        if (configs.isEmpty() && !loading && executor != null) loadConfigs(false);
    }

    private void loadConfigs(boolean forceRefresh) {
        if (loading || executor == null) return;
        loading = true;
        int generation = viewGeneration;
        if (swipeRefresh != null) swipeRefresh.setRefreshing(true);
        executor.execute(() -> {
            try {
                JSONObject response = GameConfigApi.list(context, null, forceRefresh);
                JSONArray items = response.getJSONArray("configs");
                ArrayList<JSONObject> loaded = new ArrayList<>();
                for (int i = 0; i < items.length(); i++) loaded.add(items.getJSONObject(i));
                runOnUi(generation, () -> {
                    configs.clear();
                    configs.addAll(loaded);
                    adapter.filter("");
                    EditText search = getView() != null ? getView().findViewById(R.id.ETCommunityConfigSearch) : null;
                    if (search != null) adapter.filter(search.getText().toString());
                    finishLoading();
                });
            }
            catch (Exception e) {
                runOnUi(generation, () -> {
                    finishLoading();
                    if (configs.isEmpty()) {
                        emptyView.setText(errorMessage(e));
                        emptyView.setVisibility(View.VISIBLE);
                    }
                    else AppUtils.showToast(context, errorMessage(e));
                });
            }
        });
    }

    private void finishLoading() {
        loading = false;
        if (swipeRefresh != null) swipeRefresh.setRefreshing(false);
        updateEmptyState();
    }

    private void updateEmptyState() {
        if (emptyView == null || adapter == null) return;
        if (adapter.getItemCount() > 0) emptyView.setVisibility(View.GONE);
        else {
            emptyView.setText(NetUtils.isOnline(context) ? R.string.community_config_no_items : R.string.community_config_offline);
            emptyView.setVisibility(View.VISIBLE);
        }
    }

    private void showDetails(JSONObject config) {
        String author = config.optString("author");
        if (author.isEmpty()) author = getString(R.string.community_config_unknown_author);
        StringBuilder message = new StringBuilder();
        message.append(config.optString("gameName")).append("\n");
        message.append(getString(R.string.community_config_by_author, author)).append(" • ");
        message.append(DateFormat.getMediumDateFormat(context).format(new Date(config.optLong("createdAt")))).append("\n\n");
        message.append(getString(R.string.community_config_exe_label, config.optString("executable"))).append("\n");
        message.append(getString(R.string.community_config_settings_label,
            config.optString("graphicsSummary"), config.optString("dxSummary"))).append("\n");
        message.append(getString(R.string.community_config_components_label, config.optInt("componentCount"))).append("\n");
        message.append(getString(R.string.community_config_package_size,
            Formatter.formatShortFileSize(context, config.optLong("size")))).append(" • ");
        message.append(getString(R.string.community_config_downloads, config.optInt("downloads"))).append("\n");
        if (!config.optString("notes").isEmpty()) message.append("\n").append(config.optString("notes")).append("\n");
        message.append("\n").append(getString(R.string.community_config_import_warning));

        ContentDialog dialog = new ContentDialog(context);
        dialog.setTitle(config.optString("title", getString(R.string.socialhub_tab_game_configs)));
        dialog.setMessage(message.toString());
        dialog.setConfirmText(R.string.community_config_download_apply);
        dialog.setOnConfirmCallback(() -> startImport(config));
        dialog.show();
    }

    private void confirmDelete(JSONObject config) {
        ContentDialog.confirm(context, R.string.community_config_delete_confirm, () -> deleteUpload(config));
    }

    private void deleteUpload(JSONObject config) {
        if (executor == null) return;
        String id = config.optString("id");
        int generation = viewGeneration;
        showProgress(R.string.community_config_deleting);
        executor.execute(() -> {
            try {
                GameConfigApi.deleteOwned(context, id);
                UploadedConfigStore.remove(context, id);
                runOnUi(generation, () -> {
                    closeProgress();
                    configs.removeIf(item -> id.equals(item.optString("id")));
                    EditText search = getView() != null ? getView().findViewById(R.id.ETCommunityConfigSearch) : null;
                    if (adapter != null) adapter.filter(search != null ? search.getText().toString() : "");
                    updateEmptyState();
                    AppUtils.showToast(context, R.string.community_config_deleted);
                });
            }
            catch (Exception e) {
                runOnUi(generation, () -> {
                    closeProgress();
                    AppUtils.showToast(context, getString(R.string.community_config_delete_failed, errorMessage(e)));
                });
            }
        });
    }

    private void startImport(JSONObject metadata) {
        if (!NetUtils.isOnline(context)) {
            AppUtils.showToast(context, R.string.community_config_offline);
            return;
        }
        Activity activity = getActivity();
        if (activity == null || executor == null) return;
        int generation = viewGeneration;
        importProgress = new PreloaderDialog(activity);
        importProgress.show(R.string.community_config_downloading);
        File packageFile = new File(context.getCacheDir(), "community-config-" + metadata.optString("id") + ".wgc");
        executor.execute(() -> {
            try {
                GameConfigApi.download(context, metadata, packageFile);
                updateProgress(generation, R.string.community_config_installing);
                GameConfigPackage.InstalledConfig installed = GameConfigPackage.install(context, packageFile, metadata.getString("sha256"));
                updateProgress(generation, R.string.community_config_finding_game);
                ExecutableLocator.SearchResult result = ExecutableLocator.search(context, installed.executableName());
                runOnUi(generation, () -> {
                    closeProgress();
                    handleSearchResult(installed, result);
                });
            }
            catch (Exception e) {
                runOnUi(generation, () -> {
                    closeProgress();
                    showMessage(getString(R.string.socialhub_tab_game_configs),
                        getString(R.string.community_config_failed, errorMessage(e)));
                });
            }
            finally {
                FileUtils.delete(packageFile);
            }
        });
    }

    private void handleSearchResult(GameConfigPackage.InstalledConfig config, ExecutableLocator.SearchResult result) {
        if (!isAdded()) return;
        if (result.shortcuts.size() == 1) {
            applyToShortcut(config, result.shortcuts.get(0));
            return;
        }
        if (result.shortcuts.size() > 1) {
            String[] items = new String[result.shortcuts.size()];
            for (int i = 0; i < items.length; i++) {
                Shortcut shortcut = result.shortcuts.get(i);
                items[i] = shortcut.name + " — " + shortcut.container.getName() + "\n" + shortcut.path;
            }
            ContentDialog.showSingleChoiceList(context, R.string.community_config_select_shortcut, items,
                index -> applyToShortcut(config, result.shortcuts.get(index)));
            return;
        }
        if (result.executables.isEmpty()) {
            showMessage(getString(R.string.socialhub_tab_game_configs), getString(R.string.community_config_exe_missing,
                config.executableName(), config.installedComponents));
            return;
        }
        if (result.containerManager.getContainers().isEmpty()) {
            showMessage(getString(R.string.socialhub_tab_game_configs), getString(R.string.community_config_no_container));
            return;
        }
        if (result.executables.size() == 1) selectContainer(config, result, result.executables.get(0));
        else {
            String[] items = new String[result.executables.size()];
            for (int i = 0; i < items.length; i++) items[i] = result.executables.get(i).getAbsolutePath();
            ContentDialog.showSingleChoiceList(context, R.string.community_config_select_exe, items,
                index -> selectContainer(config, result, result.executables.get(index)));
        }
    }

    private void selectContainer(GameConfigPackage.InstalledConfig config, ExecutableLocator.SearchResult result, File executable) {
        ArrayList<Container> containers = ExecutableLocator.findContainers(result, executable);
        if (containers.isEmpty()) {
            showMessage(getString(R.string.socialhub_tab_game_configs), getString(R.string.community_config_no_container));
            return;
        }
        if (containers.size() == 1) {
            createShortcutAndApply(config, executable, containers.get(0));
            return;
        }
        String[] items = new String[containers.size()];
        for (int i = 0; i < items.length; i++) items[i] = containers.get(i).getName();
        ContentDialog.showSingleChoiceList(context, R.string.community_config_select_container, items,
            index -> createShortcutAndApply(config, executable, containers.get(index)));
    }

    private void applyToShortcut(GameConfigPackage.InstalledConfig config, Shortcut shortcut) {
        if (executor == null) return;
        int generation = viewGeneration;
        showProgress(R.string.community_config_installing);
        executor.execute(() -> {
            try {
                GameConfigPackage.apply(config, shortcut);
                runOnUi(generation, () -> {
                    closeProgress();
                    showMessage(getString(R.string.socialhub_tab_game_configs),
                        getString(R.string.community_config_applied, shortcut.name, config.installedComponents));
                });
            }
            catch (Exception e) {
                showImportError(generation, e);
            }
        });
    }

    private void createShortcutAndApply(GameConfigPackage.InstalledConfig config, File executable, Container container) {
        if (executor == null) return;
        int generation = viewGeneration;
        showProgress(R.string.community_config_installing);
        executor.execute(() -> {
            Shortcut created = null;
            try {
                created = ExecutableLocator.createShortcut(container, executable, config.gameName());
                GameConfigPackage.apply(config, created);
                Shortcut result = created;
                runOnUi(generation, () -> {
                    closeProgress();
                    showMessage(getString(R.string.socialhub_tab_game_configs),
                        getString(R.string.community_config_applied, result.name, config.installedComponents));
                });
            }
            catch (Exception e) {
                if (created != null) FileUtils.delete(created.file);
                showImportError(generation, e);
            }
        });
    }

    private void showImportError(int generation, Exception error) {
        runOnUi(generation, () -> {
            closeProgress();
            showMessage(getString(R.string.socialhub_tab_game_configs),
                getString(R.string.community_config_failed, errorMessage(error)));
        });
    }

    private void showProgress(int textResId) {
        Activity activity = getActivity();
        if (activity == null) return;
        if (importProgress == null) importProgress = new PreloaderDialog(activity);
        importProgress.show(textResId);
    }

    private void updateProgress(int generation, int textResId) {
        Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> {
            if (generation == viewGeneration && importProgress != null) {
                importProgress.close();
                importProgress.show(textResId);
            }
        });
    }

    private void closeProgress() {
        if (importProgress != null) importProgress.close();
    }

    private void showMessage(String title, String message) {
        if (!isAdded() || getView() == null) return;
        ContentDialog dialog = new ContentDialog(context);
        dialog.setTitle(title);
        dialog.setMessage(message);
        dialog.setCancelVisible(false);
        dialog.show();
    }

    private void runOnUi(int generation, Runnable runnable) {
        Activity activity = getActivity();
        if (activity != null) activity.runOnUiThread(() -> {
            if (generation == viewGeneration && isAdded() && getView() != null) runnable.run();
        });
    }

    private static String errorMessage(Exception error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) message = error.getClass().getSimpleName();
        message = message.replaceAll("\\s+", " ").trim();
        return message.length() > 400 ? message.substring(0, 400) : message;
    }

    private final class ConfigAdapter extends RecyclerView.Adapter<ConfigAdapter.ViewHolder> {
        private final ArrayList<JSONObject> visible = new ArrayList<>();

        final class ViewHolder extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView game;
            final TextView settings;
            final TextView exe;
            final TextView meta;
            final Button delete;

            ViewHolder(View view) {
                super(view);
                title = view.findViewById(R.id.TVCommunityConfigTitle);
                game = view.findViewById(R.id.TVCommunityConfigGame);
                settings = view.findViewById(R.id.TVCommunityConfigSettings);
                exe = view.findViewById(R.id.TVCommunityConfigExe);
                meta = view.findViewById(R.id.TVCommunityConfigMeta);
                delete = view.findViewById(R.id.BTCommunityConfigDelete);
            }
        }

        void filter(String query) {
            visible.clear();
            String needle = query != null ? query.trim().toLowerCase(Locale.ENGLISH) : "";
            for (JSONObject config : configs) {
                String searchable = (config.optString("gameName") + " " + config.optString("title") + " " + config.optString("executable")).toLowerCase(Locale.ENGLISH);
                if (needle.isEmpty() || searchable.contains(needle)) visible.add(config);
            }
            notifyDataSetChanged();
            updateEmptyState();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new ViewHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.community_game_config_item, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            JSONObject config = visible.get(position);
            holder.title.setText(config.optString("title"));
            holder.game.setText(config.optString("gameName"));
            holder.settings.setText(getString(R.string.community_config_settings_label,
                config.optString("graphicsSummary"), config.optString("dxSummary")));
            holder.exe.setText(getString(R.string.community_config_exe_label, config.optString("executable")));
            String author = config.optString("author");
            if (author.isEmpty()) author = getString(R.string.community_config_unknown_author);
            boolean owned = UploadedConfigStore.isOwner(context, config.optString("id"));
            holder.meta.setText(author + " • " + Formatter.formatShortFileSize(context, config.optLong("size"))
                + " • " + getString(R.string.community_config_downloads, config.optInt("downloads"))
                + (owned ? " • " + getString(R.string.community_config_your_upload) : ""));
            holder.delete.setVisibility(owned ? View.VISIBLE : View.GONE);
            holder.delete.setOnClickListener(owned ? v -> confirmDelete(config) : null);
            holder.itemView.setOnClickListener(v -> showDetails(config));
        }

        @Override
        public int getItemCount() {
            return visible.size();
        }
    }
}
