package com.larv.ide.ui.fragment;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.larv.ide.R;
import com.larv.ide.infrastructure.buildtools.BuildTaskProvider;
import com.larv.ide.infrastructure.projectconfig.ProjectConfig;
import com.larv.ide.infrastructure.projectconfig.ProjectConfigStore;
import com.larv.ide.ui.activity.MainActivity;

import java.io.File;
import java.util.List;

/**
 * The project's build tasks: detected tool plus one-tap commands that run in a
 * real terminal tab (live output, Ctrl+C to stop).
 */
public class BuildFragment extends Fragment {

    private TextView toolTitle;
    private LinearLayout taskList;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_build, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        toolTitle = view.findViewById(R.id.buildToolTitle);
        taskList = view.findViewById(R.id.buildTaskList);
        view.findViewById(R.id.buildRefresh).setOnClickListener(v -> refresh());
        refresh();
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        if (taskList == null || !isAdded()) return;
        taskList.removeAllViews();
        MainActivity activity = (MainActivity) requireActivity();
        File root = activity.getCurrentProjectRoot();
        if (root == null) {
            toolTitle.setText("No project open");
            return;
        }
        ProjectConfig config = ProjectConfigStore.load(root);
        String tool = BuildTaskProvider.detectTool(root, config);
        toolTitle.setText("none".equals(tool)
            ? "No build tool detected" : "Build tool: " + tool);
        List<BuildTaskProvider.Task> tasks = BuildTaskProvider.tasks(root, config);
        if (tasks.isEmpty()) {
            addHint("Add build files to the project, or install a build tool from Packages.");
            return;
        }
        for (BuildTaskProvider.Task task : tasks) addTask(task);
    }

    private void addTask(BuildTaskProvider.Task task) {
        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundResource(R.drawable.bg_agent_card);
        int pad = dp(10);
        row.setPadding(pad, dp(6), pad, dp(6));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(4);
        row.setLayoutParams(params);

        TextView title = new TextView(requireContext());
        title.setText(task.title);
        title.setTextSize(12);
        title.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary));
        row.addView(title);

        TextView command = new TextView(requireContext());
        command.setText("$ " + task.command);
        command.setTextSize(9);
        command.setTypeface(android.graphics.Typeface.MONOSPACE);
        command.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_disabled));
        row.addView(command);

        row.setOnClickListener(v -> {
            MainActivity activity = (MainActivity) requireActivity();
            activity.runBuildCommand(task.command);
        });
        taskList.addView(row);
    }

    private void addHint(String text) {
        TextView hint = new TextView(requireContext());
        hint.setText(text);
        hint.setTextSize(11);
        hint.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_disabled));
        hint.setPadding(0, dp(8), 0, dp(8));
        taskList.addView(hint);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
