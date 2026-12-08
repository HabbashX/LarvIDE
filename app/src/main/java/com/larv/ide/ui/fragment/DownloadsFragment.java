package com.larv.ide.ui.fragment;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.larv.ide.R;
import com.larv.ide.infrastructure.install.PackageInstallManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Persistent view of package installs. The work happens in
 * {@link PackageInstallManager}, so dismissing the package browser or leaving
 * this tab does not cancel a download.
 */
public class DownloadsFragment extends Fragment implements PackageInstallManager.Listener {

    private RecyclerView list;
    private TextView empty;
    private TextView summary;
    private final Adapter adapter = new Adapter();

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_downloads, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        list = view.findViewById(R.id.downloadsList);
        empty = view.findViewById(R.id.emptyDownloads);
        summary = view.findViewById(R.id.downloadsSummary);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        list.setAdapter(adapter);
        view.findViewById(R.id.clearFinished).setOnClickListener(v ->
            PackageInstallManager.get(requireContext()).clearFinished());
        refresh();
    }

    @Override
    public void onStart() {
        super.onStart();
        PackageInstallManager.get(requireContext()).addListener(this);
        refresh();
    }

    @Override
    public void onStop() {
        PackageInstallManager.get(requireContext()).removeListener(this);
        super.onStop();
    }

    @Override
    public void onDownloadsChanged() {
        if (isAdded()) refresh();
    }

    private void refresh() {
        if (!isAdded() || list == null) return;
        List<PackageInstallManager.Job> jobs =
            PackageInstallManager.get(requireContext()).jobs();
        adapter.setJobs(jobs);

        int running = 0;
        int finished = 0;
        for (PackageInstallManager.Job job : jobs) {
            if (job.isRunning()) running++;
            else finished++;
        }
        StringBuilder text = new StringBuilder();
        if (running > 0) text.append(running).append(running == 1 ? " install in progress" : " installs in progress");
        if (finished > 0) {
            if (text.length() > 0) text.append(" · ");
            text.append(finished).append(" finished");
        }
        if (text.length() == 0) text.append("Background package installs");
        summary.setText(text);
        // Without the battery exemption MIUI/Android may stop downloads when
        // the app is closed; make the fix one tap away.
        if (!com.larv.ide.infrastructure.install.DownloadService
            .isExemptFromBatteryOptimizations(requireContext())) {
            summary.append(" · tap to allow background downloads");
            summary.setOnClickListener(v ->
                com.larv.ide.infrastructure.install.DownloadService
                    .requestBatteryExemption(requireActivity()));
        } else {
            summary.setOnClickListener(null);
        }
        empty.setVisibility(jobs.isEmpty() ? View.VISIBLE : View.GONE);
        list.setVisibility(jobs.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {
        private final List<PackageInstallManager.Job> jobs = new ArrayList<>();

        void setJobs(List<PackageInstallManager.Job> next) {
            jobs.clear();
            jobs.addAll(next);
            notifyDataSetChanged();
        }

        @NonNull @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_download, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            PackageInstallManager.Job job = jobs.get(position);
            holder.title.setText(job.getTitle());
            holder.progress.setProgress(job.getPercent());
            holder.detail.setText(job.getDetail());
            switch (job.getState()) {
                case SUCCESS:
                    holder.percent.setText("Done");
                    holder.percent.setTextColor(tint(R.color.success));
                    barColor(holder, R.color.success);
                    break;
                case FAILED:
                    holder.percent.setText("Failed");
                    holder.percent.setTextColor(tint(R.color.error));
                    barColor(holder, R.color.error);
                    break;
                case RUNNING:
                    holder.percent.setText(job.getPercent() + "%");
                    holder.percent.setTextColor(tint(R.color.text_secondary));
                    barColor(holder, R.color.primary);
                    break;
                default:
                    holder.percent.setText("Queued");
                    holder.percent.setTextColor(tint(R.color.text_secondary));
                    barColor(holder, R.color.text_disabled);
                    break;
            }
            holder.itemView.setOnClickListener(v -> showLog(job));
        }

        private void barColor(Holder holder, int colorRes) {
            holder.progress.setProgressTintList(ColorStateList.valueOf(tint(colorRes)));
        }

        private int tint(int colorRes) {
            return ContextCompat.getColor(requireContext(), colorRes);
        }

        @Override public int getItemCount() { return jobs.size(); }

        final class Holder extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView percent;
            final ProgressBar progress;
            final TextView detail;

            Holder(View view) {
                super(view);
                title = view.findViewById(R.id.downloadTitle);
                percent = view.findViewById(R.id.downloadPercent);
                progress = view.findViewById(R.id.downloadProgress);
                detail = view.findViewById(R.id.downloadDetail);
            }
        }
    }

    private void showLog(PackageInstallManager.Job job) {
        List<String> lines = job.getLog();
        String text = lines.isEmpty() ? job.getDetail() : String.join("\n", lines);
        new AlertDialog.Builder(requireContext())
            .setTitle(job.getTitle())
            .setMessage(text)
            .setPositiveButton("Close", null)
            .show();
    }
}
