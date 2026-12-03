package com.larv.ide.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.larv.ide.R;
import com.larv.ide.infrastructure.install.PackageInstallManager;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime;
import com.larv.ide.infrastructure.run.backend.embedded.PrefixInstaller;
import com.larv.ide.infrastructure.run.backend.embedded.TermuxPackageInstaller;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Termux package browser: search the cached repository index, see installed
 * state and package size, install single packages or a recommended toolkit.
 * Network and dpkg work always happen on one small background executor.
 */
public final class PackageBrowserDialog {

    private static final String[] RECOMMENDED = {
        "git", "curl", "wget", "openssh", "make", "cmake", "nano", "zip", "unzip"
    };

    private PackageBrowserDialog() {}

    public static void show(@NonNull Activity activity,
                            @NonNull EmbeddedLinuxBackend backend) {
        if (!EmbeddedRuntime.isEmbeddedReady(activity)) {
            new androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("Linux runtime required")
                .setMessage("Download the Linux runtime first from Settings → Build, Execution, Deployment.")
                .setPositiveButton("OK", null)
                .show();
            return;
        }
        new Browser(activity, backend).show();
    }

    private static final class Browser {
        final Activity activity;
        final EmbeddedLinuxBackend backend;
        final TermuxPackageInstaller installer;
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        final List<TermuxPackageInstaller.Pkg> all = new ArrayList<>();
        final List<TermuxPackageInstaller.Pkg> visible = new ArrayList<>();
        final Set<String> installed = new HashSet<>();
        final PackageAdapter adapter = new PackageAdapter();
        TextView status;
        BottomSheetDialog dialog;
        final PackageInstallManager.Listener downloadsListener;

        Browser(Activity activity, EmbeddedLinuxBackend backend) {
            this.activity = activity;
            this.backend = backend;
            this.installer = new TermuxPackageInstaller(activity, backend);
            this.downloadsListener = () -> {
                PackageInstallManager manager = PackageInstallManager.get(activity);
                for (PackageInstallManager.Job job : manager.jobs()) {
                    if (job.isRunning()) continue;
                    if (job.getState() == PackageInstallManager.State.SUCCESS) {
                        installed.addAll(job.getPackages());
                        status.setText(job.getDetail());
                        filter("");
                    } else {
                        status.setText(job.getDetail());
                    }
                    break;
                }
            };
        }

        void show() {
            LinearLayout root = new LinearLayout(activity);
            root.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(16);
            root.setPadding(pad, dp(10), pad, dp(12));

            TextView title = new TextView(activity);
            title.setText("Packages");
            title.setTextSize(20);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
            root.addView(title);

            TextInputLayout searchLayout = new TextInputLayout(activity, null,
                com.google.android.material.R.attr.textInputStyle);
            searchLayout.setHint("Search packages");
            searchLayout.setStartIconDrawable(R.drawable.ic_search);
            TextInputEditText search = new TextInputEditText(searchLayout.getContext());
            search.setSingleLine(true);
            searchLayout.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(searchLayout);

            LinearLayout toolbar = new LinearLayout(activity);
            toolbar.setOrientation(LinearLayout.HORIZONTAL);
            toolbar.setGravity(Gravity.CENTER_VERTICAL);
            toolbar.setPadding(0, dp(6), 0, dp(6));
            root.addView(toolbar);

            MaterialButton toolkit = new MaterialButton(activity, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
            toolkit.setText("Recommended toolkit");
            toolkit.setTextSize(11);
            toolkit.setAllCaps(false);
            toolkit.setMinHeight(dp(36));
            toolkit.setMinimumHeight(dp(36));
            toolkit.setOnClickListener(v -> installNames(Arrays.asList(RECOMMENDED), toolkit));
            LinearLayout.LayoutParams toolkitLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            toolkitLp.rightMargin = dp(8);
            toolkit.setLayoutParams(toolkitLp);
            toolbar.addView(toolkit);

            MaterialButton languages = new MaterialButton(activity, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
            languages.setText("Language toolchains");
            languages.setTextSize(11);
            languages.setAllCaps(false);
            languages.setMinHeight(dp(36));
            languages.setMinimumHeight(dp(36));
            languages.setOnClickListener(v -> LanguagePackagesDialog.show(activity, backend));
            languages.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            toolbar.addView(languages);

            RecyclerView list = new RecyclerView(activity);
            list.setLayoutManager(new LinearLayoutManager(activity));
            list.setAdapter(adapter);
            list.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            root.addView(list);

            status = new TextView(activity);
            status.setText("Loading package index…");
            status.setTextSize(12);
            status.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
            status.setPadding(0, dp(8), 0, 0);
            root.addView(status);

            dialog = new BottomSheetDialog(activity);
            dialog.setContentView(root);
            dialog.setOnDismissListener(d -> {
                PackageInstallManager.get(activity).removeListener(downloadsListener);
                executor.shutdownNow();
            });
            dialog.show();
            PackageInstallManager.get(activity).addListener(downloadsListener);

            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable s) { filter(s.toString()); }
            });
            executor.execute(this::load);
        }

        private void load() {
            try {
                Map<String, TermuxPackageInstaller.Pkg> index = TermuxPackageInstaller.parseIndex(
                    PrefixInstaller.downloadString(PrefixInstaller.packagesIndexUrl()));
                all.clear();
                all.addAll(index.values());
                Collections.sort(all, Comparator.comparing(TermuxPackageInstaller.Pkg::getName));
                installed.clear();
                installed.addAll(installer.installedPackages());
                activity.runOnUiThread(() -> {
                    status.setText(all.size() + " packages · " + installed.size() + " installed");
                    filter("");
                });
            } catch (Exception e) {
                activity.runOnUiThread(() ->
                    status.setText("Could not load package index: " + e.getMessage()));
            }
        }

        private void filter(String query) {
            visible.clear();
            String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
            for (TermuxPackageInstaller.Pkg pkg : all) {
                if (q.isEmpty()
                    || pkg.getName().toLowerCase(Locale.ROOT).contains(q)
                    || pkg.getDescription().toLowerCase(Locale.ROOT).contains(q)) {
                    visible.add(pkg);
                    if (visible.size() >= 120) break; // bound rendering work
                }
            }
            adapter.notifyDataSetChanged();
        }

        private void installNames(List<String> names, MaterialButton source) {
            PackageInstallManager.get(activity).enqueue(names);
            status.setText("Added to Downloads · install continues in the background");
            Toast.makeText(activity, "Installing in background — see Downloads",
                Toast.LENGTH_SHORT).show();
        }

        private final class PackageAdapter extends RecyclerView.Adapter<PackageAdapter.Holder> {

            @NonNull @Override
            public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                LinearLayout row = new LinearLayout(parent.getContext());
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                row.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                LinearLayout top = new LinearLayout(parent.getContext());
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                TextView name = new TextView(parent.getContext());
                name.setTextSize(14);
                name.setTypeface(null, android.graphics.Typeface.BOLD);
                name.setTextColor(ContextCompat.getColor(parent.getContext(), R.color.text_primary));
                top.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView badge = new TextView(parent.getContext());
                badge.setTextSize(11);
                top.addView(badge);
                row.addView(top);

                TextView description = new TextView(parent.getContext());
                description.setTextSize(12);
                description.setTextColor(ContextCompat.getColor(parent.getContext(), R.color.text_secondary));
                row.addView(description);

                TextView meta = new TextView(parent.getContext());
                meta.setTextSize(11);
                meta.setTextColor(ContextCompat.getColor(parent.getContext(), R.color.text_disabled));
                row.addView(meta);

                MaterialButton install = new MaterialButton(parent.getContext(), null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
                install.setTextSize(11);
                install.setMinimumHeight(dp(34));
                install.setMinHeight(dp(34));
                install.setPadding(dp(8), 0, dp(8), 0);
                row.addView(install);
                return new Holder(row, name, badge, description, meta, install);
            }

            @Override public void onBindViewHolder(@NonNull Holder h, int position) {
                TermuxPackageInstaller.Pkg pkg = visible.get(position);
                h.name.setText(pkg.getName());
                boolean isInstalled = installed.contains(pkg.getName());
                h.badge.setText(isInstalled ? "installed" : "");
                h.badge.setTextColor(ContextCompat.getColor(h.itemView.getContext(),
                    isInstalled ? R.color.success : R.color.text_disabled));
                h.description.setText(pkg.getDescription());
                h.meta.setText(pkg.getVersion() + " · " + formatSize(pkg.getSize()));
                h.install.setText(isInstalled ? "Reinstall" : "Install");
                h.install.setOnClickListener(v -> installNames(
                    Collections.singletonList(pkg.getName()), h.install));
            }

            @Override public int getItemCount() {
                return visible.size();
            }

            final class Holder extends RecyclerView.ViewHolder {
                final TextView name;
                final TextView badge;
                final TextView description;
                final TextView meta;
                final MaterialButton install;

                Holder(View itemView, TextView name, TextView badge, TextView description,
                       TextView meta, MaterialButton install) {
                    super(itemView);
                    this.name = name;
                    this.badge = badge;
                    this.description = description;
                    this.meta = meta;
                    this.install = install;
                }
            }
        }

        private int dp(int value) {
            return Math.round(value * activity.getResources().getDisplayMetrics().density);
        }
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) return "size varies";
        if (bytes < 1024 * 1024) return Math.round(bytes / 1024.0) + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
