package com.larv.ide.ui.dialog;

import android.app.Activity;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.larv.ide.R;
import com.larv.ide.infrastructure.completion.CompletionItem;
import com.larv.ide.infrastructure.completion.ProjectIndexer;
import com.larv.ide.infrastructure.completion.SourceStructure;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * IntelliJ-style "Search Everywhere": one field that matches project files,
 * indexed symbols and common IDE actions. Everything reads in-memory indexes
 * and is capped, so typing stays cheap on low-memory devices.
 */
public final class SearchEverywhereDialog {

    public interface Listener {
        void onFileSelected(String path);
        void onSymbolSelected(String file, int line);
    }

    /** One runnable command exposed from the Search Everywhere field. */
    public static final class Action {
        final String title;
        final Runnable run;

        public Action(String title, Runnable run) {
            this.title = title;
            this.run = run;
        }
    }

    private static final int MAX_FILES = 25;
    private static final int MAX_SYMBOLS = 30;

    private SearchEverywhereDialog() {}

    public static void show(@NonNull Activity activity,
                            @NonNull ProjectIndexer indexer,
                            @NonNull List<String> filePaths,
                            @NonNull List<Action> actions,
                            @NonNull Listener listener) {
        BottomSheetDialog dialog = new BottomSheetDialog(activity);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 16);
        root.setPadding(pad, dp(activity, 10), pad, dp(activity, 12));

        TextView title = new TextView(activity);
        title.setText("Search Everywhere");
        title.setTextSize(20);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        root.addView(title);

        TextInputLayout searchLayout = new TextInputLayout(activity, null,
            com.google.android.material.R.attr.textInputStyle);
        searchLayout.setHint("Files, symbols and actions");
        searchLayout.setStartIconDrawable(R.drawable.ic_search);
        TextInputEditText input = new TextInputEditText(searchLayout.getContext());
        input.setSingleLine(true);
        searchLayout.addView(input, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(searchLayout);

        TextView status = new TextView(activity);
        status.setTextSize(11);
        status.setTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        status.setPadding(0, dp(activity, 4), 0, dp(activity, 4));
        root.addView(status);

        RecyclerView list = new RecyclerView(activity);
        list.setLayoutManager(new LinearLayoutManager(activity));
        list.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(list);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        RowAdapter adapter = new RowAdapter(activity);
        list.setAdapter(adapter);

        RowBuilder builder = new RowBuilder(activity, indexer, filePaths, actions,
            listener, dialog, executor);
        adapter.setRows(builder.build(""));
        status.setText(builder.lastStatus);

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                adapter.setRows(builder.build(s.toString()));
                status.setText(builder.lastStatus);
            }
        });

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> executor.shutdownNow());
        dialog.setOnShowListener(d -> {
            View sheet = dialog.findViewById(
                com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
                sheet.getLayoutParams().height = (int)
                    (activity.getResources().getDisplayMetrics().heightPixels * 0.82f);
            }
        });
        dialog.show();
        input.requestFocus();
    }

    private static final class RowBuilder {
        final Activity activity;
        final ProjectIndexer indexer;
        final List<String> files;
        final List<Action> actions;
        final Listener listener;
        final BottomSheetDialog dialog;
        final ExecutorService executor;
        String lastStatus = "";

        RowBuilder(Activity activity, ProjectIndexer indexer, List<String> files,
                   List<Action> actions, Listener listener, BottomSheetDialog dialog,
                   ExecutorService executor) {
            this.activity = activity;
            this.indexer = indexer;
            this.files = files;
            this.actions = actions;
            this.listener = listener;
            this.dialog = dialog;
            this.executor = executor;
        }

        List<Row> build(String rawQuery) {
            String q = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
            List<Row> rows = new ArrayList<>();

            List<String> matchedFiles = new ArrayList<>();
            for (String path : files) {
                if (q.isEmpty() || path.toLowerCase(Locale.ROOT).contains(q)) {
                    matchedFiles.add(path);
                    if (matchedFiles.size() >= MAX_FILES) break;
                }
            }
            if (!matchedFiles.isEmpty()) {
                rows.add(Row.header("FILES"));
                for (String path : matchedFiles) {
                    rows.add(Row.item(baseName(path), shorten(path), "F", R.color.ide_accent,
                        () -> {
                            dialog.dismiss();
                            listener.onFileSelected(path);
                        }));
                }
            }

            if (!q.isEmpty()) {
                rows.add(Row.header("SYMBOLS"));
                int before = rows.size();
                for (ProjectIndexer.SymbolResult symbol : indexer.searchSymbols(q, MAX_SYMBOLS)) {
                    rows.add(Row.item(symbol.name, symbol.fileName,
                        letterFor(symbol.kind), colorFor(symbol.kind),
                        () -> openSymbol(symbol)));
                }
                if (rows.size() == before) {
                    rows.add(Row.empty("No symbols matching \"" + rawQuery.trim() + "\""));
                }
            }

            List<Action> matchedActions = new ArrayList<>();
            for (Action action : actions) {
                if (q.isEmpty() || action.title.toLowerCase(Locale.ROOT).contains(q)) {
                    matchedActions.add(action);
                }
            }
            if (!matchedActions.isEmpty()) {
                rows.add(Row.header("ACTIONS"));
                for (Action action : matchedActions) {
                    rows.add(Row.item(action.title, "Action", "\u25B6", R.color.success,
                        () -> {
                            dialog.dismiss();
                            action.run.run();
                        }));
                }
            }

            lastStatus = q.isEmpty()
                ? files.size() + " files · " + actions.size() + " actions"
                : matchedFiles.size() + " files · " + matchedActions.size() + " actions";
            return rows;
        }

        private void openSymbol(ProjectIndexer.SymbolResult symbol) {
            String filePath = null;
            for (String path : files) {
                if (path.equals(symbol.fileName)
                        || path.endsWith("/" + symbol.fileName)
                        || path.endsWith("\\" + symbol.fileName)) {
                    filePath = path;
                    break;
                }
            }
            final String target = filePath;
            if (target == null) {
                dialog.dismiss();
                return;
            }
            executor.execute(() -> {
                int line = SourceStructure.findLine(readFile(target), symbol.name);
                activity.runOnUiThread(() -> {
                    dialog.dismiss();
                    listener.onSymbolSelected(target, Math.max(1, line));
                });
            });
        }

        static String readFile(String path) {
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new FileReader(new File(path)))) {
                String line;
                int lines = 0;
                while ((line = reader.readLine()) != null && lines++ < 4000) {
                    out.append(line).append('\n');
                }
            } catch (Exception ignored) { }
            return out.toString();
        }
    }

    private static final class Row {
        final boolean header;
        final boolean empty;
        final String title;
        final String subtitle;
        final String badge;
        final int badgeColor;
        final Runnable action;

        private Row(boolean header, boolean empty, String title, String subtitle,
                    String badge, int badgeColor, Runnable action) {
            this.header = header;
            this.empty = empty;
            this.title = title;
            this.subtitle = subtitle;
            this.badge = badge;
            this.badgeColor = badgeColor;
            this.action = action;
        }

        static Row header(String text) {
            return new Row(true, false, text, null, null, 0, null);
        }

        static Row empty(String text) {
            return new Row(false, true, text, null, null, 0, null);
        }

        static Row item(String title, String subtitle, String badge,
                        int badgeColor, Runnable action) {
            return new Row(false, false, title, subtitle, badge, badgeColor, action);
        }
    }

    private static final class RowAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        final Activity activity;
        final List<Row> rows = new ArrayList<>();

        RowAdapter(Activity activity) {
            this.activity = activity;
        }

        void setRows(List<Row> newRows) {
            rows.clear();
            rows.addAll(newRows);
            notifyDataSetChanged();
        }

        @NonNull @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == 0) {
                TextView header = new TextView(parent.getContext());
                header.setTextSize(10);
                header.setTypeface(null, android.graphics.Typeface.BOLD);
                header.setTextColor(ContextCompat.getColor(parent.getContext(),
                    R.color.text_disabled));
                header.setPadding(dp(activity, 4), dp(activity, 10),
                    dp(activity, 4), dp(activity, 2));
                return new HeaderHolder(header);
            }
            LinearLayout row = new LinearLayout(parent.getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(activity, 4), dp(activity, 7), dp(activity, 4), dp(activity, 7));
            row.setBackgroundResource(R.drawable.bg_file_tree_item);

            TextView badge = new TextView(parent.getContext());
            badge.setTextSize(11);
            badge.setTypeface(null, android.graphics.Typeface.BOLD);
            badge.setWidth(dp(activity, 22));
            row.addView(badge);

            LinearLayout texts = new LinearLayout(parent.getContext());
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView title = new TextView(parent.getContext());
            title.setTextSize(13);
            title.setTextColor(ContextCompat.getColor(parent.getContext(), R.color.text_primary));
            title.setMaxLines(1);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(title);
            TextView subtitle = new TextView(parent.getContext());
            subtitle.setTextSize(10);
            subtitle.setTextColor(ContextCompat.getColor(parent.getContext(),
                R.color.text_secondary));
            subtitle.setMaxLines(1);
            subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(subtitle);
            row.addView(texts);
            return new ItemHolder(row, badge, title, subtitle);
        }

        @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Row row = rows.get(position);
            if (holder instanceof HeaderHolder) {
                ((HeaderHolder) holder).header.setText(row.title);
                return;
            }
            ItemHolder item = (ItemHolder) holder;
            if (row.empty) {
                item.badge.setText("");
                item.title.setText(row.title);
                item.subtitle.setVisibility(View.GONE);
                item.itemView.setOnClickListener(null);
                return;
            }
            item.badge.setText(row.badge);
            item.badge.setTextColor(ContextCompat.getColor(activity, row.badgeColor));
            item.title.setText(row.title);
            item.subtitle.setVisibility(View.VISIBLE);
            item.subtitle.setText(row.subtitle);
            item.itemView.setOnClickListener(v -> row.action.run());
        }

        @Override public int getItemViewType(int position) {
            return rows.get(position).header ? 0 : 1;
        }

        @Override public int getItemCount() {
            return rows.size();
        }

        final class HeaderHolder extends RecyclerView.ViewHolder {
            final TextView header;
            HeaderHolder(TextView view) {
                super(view);
                this.header = view;
            }
        }

        final class ItemHolder extends RecyclerView.ViewHolder {
            final TextView badge;
            final TextView title;
            final TextView subtitle;
            ItemHolder(View itemView, TextView badge, TextView title, TextView subtitle) {
                super(itemView);
                this.badge = badge;
                this.title = title;
                this.subtitle = subtitle;
            }
        }
    }

    private static String letterFor(CompletionItem.Kind kind) {
        switch (kind) {
            case CLASS: return "C";
            case METHOD: return "m";
            case FIELD: return "f";
            default: return "\u2022";
        }
    }

    private static int colorFor(CompletionItem.Kind kind) {
        switch (kind) {
            case CLASS: return R.color.ide_accent;
            case METHOD: return R.color.success;
            default: return R.color.warning;
        }
    }

    private static String baseName(String path) {
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private static String shorten(String path) {
        return path.length() > 64 ? "…" + path.substring(path.length() - 63) : path;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
