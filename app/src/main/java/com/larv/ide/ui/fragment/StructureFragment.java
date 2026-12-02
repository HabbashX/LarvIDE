package com.larv.ide.ui.fragment;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.larv.ide.R;
import com.larv.ide.infrastructure.completion.CompletionItem;
import com.larv.ide.infrastructure.completion.SourceStructure;
import com.larv.ide.infrastructure.completion.StructureItem;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** IntelliJ-like outline of the current file: classes, methods and fields. */
public final class StructureFragment extends Fragment {

    public interface Listener {
        void onSymbolSelected(String file, int line);
    }

    private ExecutorService executor;
    private final StructureAdapter adapter = new StructureAdapter();
    private final android.os.Handler handler =
        new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable parseRunnable = this::parseNow;
    private TextView emptyView;
    private RecyclerView list;
    private Listener listener;
    private String file;
    private String content;

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_structure, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        emptyView = view.findViewById(R.id.structureEmpty);
        list = view.findViewById(R.id.structureList);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        list.setAdapter(adapter);
        if (file != null) setSource(file, content);
    }

    public void setSource(String file, String content) {
        this.file = file;
        this.content = content;
        if (list == null) return;
        if (file == null || content == null) {
            emptyView.setVisibility(View.VISIBLE);
            list.setVisibility(View.GONE);
            return;
        }
        // Coalesce rapid edits: one outline pass every 450 ms at most.
        handler.removeCallbacks(parseRunnable);
        handler.postDelayed(parseRunnable, 450);
    }

    private void parseNow() {
        if (list == null || file == null || content == null) return;
        final String parseFile = file;
        final String parseContent = content;
        if (executor == null || executor.isShutdown()) {
            executor = Executors.newSingleThreadExecutor();
        }
        executor.execute(() -> {
            List<StructureItem> items = SourceStructure.parse(parseContent);
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (list == null || !parseFile.equals(file)) return;
                emptyView.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                list.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
                adapter.setItems(items);
            });
        });
    }

    @Override
    public void onDestroyView() {
        handler.removeCallbacks(parseRunnable);
        if (executor != null) executor.shutdownNow();
        super.onDestroyView();
    }

    private final class StructureAdapter extends RecyclerView.Adapter<StructureAdapter.Holder> {
        private final List<StructureItem> items = new ArrayList<>();

        void setItems(List<StructureItem> newItems) {
            items.clear();
            items.addAll(newItems);
            notifyDataSetChanged();
        }

        @NonNull @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            android.widget.LinearLayout row = new android.widget.LinearLayout(parent.getContext());
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(7), dp(10), dp(7));
            row.setBackgroundResource(R.drawable.bg_file_tree_item);

            TextView kind = new TextView(parent.getContext());
            kind.setTextSize(11);
            kind.setTypeface(null, android.graphics.Typeface.BOLD);
            kind.setWidth(dp(22));
            row.addView(kind);

            TextView name = new TextView(parent.getContext());
            name.setTextSize(13);
            name.setTextColor(androidx.core.content.ContextCompat.getColor(
                parent.getContext(), R.color.text_primary));
            name.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(name);

            TextView detail = new TextView(parent.getContext());
            detail.setTextSize(11);
            detail.setTextColor(androidx.core.content.ContextCompat.getColor(
                parent.getContext(), R.color.text_secondary));
            detail.setMaxLines(1);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
            detail.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
            row.addView(detail);
            return new Holder(row, kind, name, detail);
        }

        @Override public void onBindViewHolder(@NonNull Holder h, int position) {
            StructureItem item = items.get(position);
            h.name.setText(item.name);
            h.name.setPadding(item.depth * dp(18), 0, 0, 0);
            h.detail.setText(item.detail + "  ·  " + item.line);
            h.kind.setText(letterFor(item.kind));
            h.kind.setTextColor(colorFor(item.kind, h.itemView));
            h.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onSymbolSelected(file, item.line);
            });
        }

        @Override public int getItemCount() {
            return items.size();
        }

        private String letterFor(CompletionItem.Kind kind) {
            switch (kind) {
                case CLASS: return "C";
                case METHOD: return "m";
                case FIELD: return "f";
                default: return "•";
            }
        }

        private int colorFor(CompletionItem.Kind kind, View view) {
            int res = kind == CompletionItem.Kind.CLASS ? R.color.ide_accent
                : kind == CompletionItem.Kind.METHOD ? R.color.success : R.color.warning;
            return androidx.core.content.ContextCompat.getColor(view.getContext(), res);
        }

        final class Holder extends RecyclerView.ViewHolder {
            final TextView kind;
            final TextView name;
            final TextView detail;

            Holder(View itemView, TextView kind, TextView name, TextView detail) {
                super(itemView);
                this.kind = kind;
                this.name = name;
                this.detail = detail;
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
