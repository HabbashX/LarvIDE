package com.larv.ide.ui.dialog;

import android.app.Activity;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.larv.ide.R;
import com.larv.ide.infrastructure.install.PackageInstallManager;
import com.larv.ide.infrastructure.packages.PackageCatalog;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime;
import com.larv.ide.infrastructure.run.backend.embedded.PrefixInstaller;
import com.larv.ide.infrastructure.run.backend.embedded.TermuxPackageInstaller;
import com.larv.ide.infrastructure.setup.SetupConfig;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The single place to install languages, databases, build tools and utilities.
 * The curated {@link PackageCatalog} is validated against the live Termux index
 * so an entry is never offered when its package no longer exists.
 */
public final class PackageBrowserDialog {

    private static final String PREFS = "larv_ide";

    private static final String[] RECOMMENDED = {
        "git", "curl", "wget", "openssh", "make", "cmake", "nano", "zip", "unzip"
    };

    private PackageBrowserDialog() {}

    public static void show(@NonNull Activity activity,
                            @NonNull EmbeddedLinuxBackend backend) {
        if (!EmbeddedRuntime.isEmbeddedReady(activity)) {
            new androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("Linux runtime required")
                .setMessage("Download the Linux runtime first from Settings → Linux Environment.")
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
        final List<PackageCatalog.Entry> visible = new ArrayList<>();
        final Set<String> available = new HashSet<>();
        final Set<String> installed = new HashSet<>();
        final PackageAdapter adapter = new PackageAdapter();
        TextView status;
        BottomSheetDialog dialog;
        PackageCatalog.Category category = PackageCatalog.Category.LANGUAGES;
        String query = "";
        final PackageInstallManager.Listener downloadsListener;

        Browser(Activity activity, EmbeddedLinuxBackend backend) {
            this.activity = activity;
            this.backend = backend;
            this.installer = new TermuxPackageInstaller(activity, backend);
            this.downloadsListener = () -> {
                PackageInstallManager manager = PackageInstallManager.get(activity);
                boolean changed = false;
                for (PackageInstallManager.Job job : manager.jobs()) {
                    if (job.isRunning()) continue;
                    if (job.getState() == PackageInstallManager.State.SUCCESS) {
                        installed.addAll(job.getPackages());
                        changed = true;
                    }
                    status.setText(job.getDetail());
                }
                if (changed) filter();
            };
        }

        private SharedPreferences prefs() {
            return activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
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

            TextView subtitle = new TextView(activity);
            subtitle.setText("Languages, databases, build tools and utilities. "
                + "Installs continue in the background — see Downloads.");
            subtitle.setTextSize(11);
            subtitle.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
            subtitle.setPadding(0, dp(2), 0, dp(8));
            root.addView(subtitle);

            TextInputLayout searchLayout = new TextInputLayout(activity, null,
                com.google.android.material.R.attr.textInputStyle);
            searchLayout.setHint("Search languages, tools, packages");
            searchLayout.setStartIconDrawable(R.drawable.ic_search);
            TextInputEditText search = new TextInputEditText(searchLayout.getContext());
            search.setSingleLine(true);
            searchLayout.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(searchLayout);

            ChipGroup chips = new ChipGroup(activity);
            chips.setSingleSelection(true);
            chips.setSelectionRequired(true);
            chips.setPadding(0, dp(6), 0, dp(6));
            root.addView(chips);
            addChip(chips, "Languages", PackageCatalog.Category.LANGUAGES, true);
            addChip(chips, "Databases", PackageCatalog.Category.DATABASES, false);
            addChip(chips, "Build tools", PackageCatalog.Category.BUILD_TOOLS, false);
            addChip(chips, "Tools", PackageCatalog.Category.TOOLS, false);
            addChip(chips, "Language servers", PackageCatalog.Category.LSP, false);

            MaterialButton toolkit = new MaterialButton(activity, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
            toolkit.setText("Recommended essentials (git, curl, make, cmake…)");
            toolkit.setTextSize(11);
            toolkit.setAllCaps(false);
            toolkit.setMinHeight(dp(34));
            toolkit.setMinimumHeight(dp(34));
            toolkit.setOnClickListener(v -> installRecommended(toolkit));
            root.addView(toolkit);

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
                @Override public void afterTextChanged(Editable s) {
                    query = s == null ? "" : s.toString();
                    filter();
                }
            });
            executor.execute(this::load);
        }

        private void addChip(ChipGroup group, String label, PackageCatalog.Category value,
                             boolean checked) {
            Chip chip = new Chip(activity);
            chip.setText(label);
            chip.setCheckable(true);
            chip.setChecked(checked);
            chip.setTextSize(12);
            chip.setOnCheckedChangeListener((button, isChecked) -> {
                if (!isChecked) return;
                category = value;
                filter();
            });
            group.addView(chip);
        }

        private void load() {
            try {
                Map<String, TermuxPackageInstaller.Pkg> index = TermuxPackageInstaller.parseIndex(
                    PrefixInstaller.downloadString(PrefixInstaller.packagesIndexUrl()));
                installed.clear();
                installed.addAll(installer.installedPackages());
                available.clear();
                available.addAll(index.keySet());
                activity.runOnUiThread(() -> {
                    filter();
                    status.setText(visible.size() + " entries · "
                        + installed.size() + " packages installed");
                });
            } catch (Exception e) {
                activity.runOnUiThread(() ->
                    status.setText("Could not load package index: " + e.getMessage()));
            }
        }

        private void filter() {
            visible.clear();
            String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
            for (PackageCatalog.Entry entry : PackageCatalog.forCategory(category)) {
                if (q.isEmpty()
                    || entry.title.toLowerCase(Locale.ROOT).contains(q)
                    || entry.description.toLowerCase(Locale.ROOT).contains(q)
                    || entry.packageLabel().toLowerCase(Locale.ROOT).contains(q)) {
                    visible.add(entry);
                    if (visible.size() >= 150) break; // bound rendering work
                }
            }
            adapter.notifyDataSetChanged();
            if (status != null && !available.isEmpty()) {
                status.setText(visible.size() + " " + category.label.toLowerCase(Locale.ROOT)
                    + " · " + installed.size() + " packages installed");
            }
        }

        private boolean isAvailable(PackageCatalog.Entry entry) {
            if (available.isEmpty()) return true; // index still loading
            for (String pkg : entry.packages) {
                if (!available.contains(pkg) && !installed.contains(pkg)) return false;
            }
            return true;
        }

        private boolean isInstalled(PackageCatalog.Entry entry) {
            if (entry.flagKey != null
                    && prefs().getBoolean(SetupConfig.installFlag(entry.flagKey), false)) {
                return true;
            }
            for (String pkg : entry.packages) {
                if (!installed.contains(pkg)) return false;
            }
            return true;
        }

        private boolean isQueued(PackageCatalog.Entry entry) {
            for (PackageInstallManager.Job job : PackageInstallManager.get(activity).jobs()) {
                if (job.isRunning() && job.getTitle().equals(entry.title)) return true;
            }
            return false;
        }

        private void installRecommended(MaterialButton source) {
            source.setEnabled(false);
            PackageInstallManager.get(activity).enqueue(java.util.Arrays.asList(RECOMMENDED));
            status.setText("Recommended essentials added to Downloads");
            Toast.makeText(activity, "Installing in background — see Downloads",
                Toast.LENGTH_SHORT).show();
        }

        private void install(PackageCatalog.Entry entry, MaterialButton button) {
            button.setEnabled(false);
            com.larv.ide.infrastructure.install.DownloadService
                .maybeOfferBackgroundExemption(activity);
            PackageInstallManager.get(activity).enqueue(entry.title, entry.packages,
                entry.command, entry.flagKey, entry.verifyBinary);
            status.setText(entry.title + " added to Downloads");
            Toast.makeText(activity, "Installing " + entry.title + " in the background",
                Toast.LENGTH_SHORT).show();
            adapter.notifyDataSetChanged();
        }

        private final class PackageAdapter extends RecyclerView.Adapter<PackageAdapter.Holder> {

            @NonNull @Override
            public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                LinearLayout row = new LinearLayout(parent.getContext());
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(10), dp(10), dp(10));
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
                install.setAllCaps(false);
                install.setMinimumHeight(dp(32));
                install.setMinHeight(dp(32));
                install.setPadding(dp(8), 0, dp(8), 0);
                row.addView(install);
                return new Holder(row, name, badge, description, meta, install);
            }

            @Override public void onBindViewHolder(@NonNull Holder h, int position) {
                PackageCatalog.Entry entry = visible.get(position);
                boolean installedNow = isInstalled(entry);
                boolean availableNow = isAvailable(entry);
                boolean queued = isQueued(entry);

                h.name.setText(entry.title);
                h.description.setText(entry.description);
                h.meta.setText(entry.category.label + " · " + entry.packageLabel());

                if (!availableNow) {
                    h.badge.setText("unavailable");
                    h.badge.setTextColor(ContextCompat.getColor(h.itemView.getContext(),
                        R.color.text_disabled));
                    h.install.setText("Not in repository");
                    h.install.setEnabled(false);
                } else if (queued) {
                    h.badge.setText("installing");
                    h.badge.setTextColor(ContextCompat.getColor(h.itemView.getContext(),
                        R.color.warning));
                    h.install.setText("Installing…");
                    h.install.setEnabled(false);
                } else if (installedNow) {
                    h.badge.setText("installed");
                    h.badge.setTextColor(ContextCompat.getColor(h.itemView.getContext(),
                        R.color.success));
                    h.install.setText("Reinstall");
                    h.install.setEnabled(true);
                    h.install.setOnClickListener(v -> install(entry, h.install));
                } else {
                    h.badge.setText("");
                    h.install.setText("Install");
                    h.install.setEnabled(true);
                    h.install.setOnClickListener(v -> install(entry, h.install));
                }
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
}
