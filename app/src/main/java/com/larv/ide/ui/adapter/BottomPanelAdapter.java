package com.larv.ide.ui.adapter;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;

import com.larv.ide.ui.fragment.BuildFragment;
import com.larv.ide.ui.fragment.ErrorsFragment;
import com.larv.ide.ui.fragment.OutputFragment;
import com.larv.ide.ui.fragment.PreviewFragment;
import com.larv.ide.ui.fragment.DownloadsFragment;
import com.larv.ide.ui.fragment.StructureFragment;
import com.larv.ide.ui.fragment.TerminalFragment;

public class BottomPanelAdapter extends FragmentStateAdapter {

    private final OutputFragment outputFragment = new OutputFragment();
    private final ErrorsFragment errorsFragment = new ErrorsFragment();
    private final PreviewFragment previewFragment = new PreviewFragment();
    private final TerminalFragment terminalFragment = new TerminalFragment();
    private final StructureFragment structureFragment = new StructureFragment();
    private final DownloadsFragment downloadsFragment = new DownloadsFragment();
    private final BuildFragment buildFragment = new BuildFragment();

    public BottomPanelAdapter(@NonNull FragmentActivity fragmentActivity) {
        super(fragmentActivity);
    }

    @NonNull
    @Override
    public Fragment createFragment(int position) {
        switch (position) {
            case 1: return errorsFragment;
            case 2: return previewFragment;
            case 3: return terminalFragment;
            case 4: return structureFragment;
            case 5: return downloadsFragment;
            case 6: return buildFragment;
            default: return outputFragment;
        }
    }

    @Override
    public int getItemCount() {
        return 7;
    }

    public OutputFragment getOutputFragment() {
        return outputFragment;
    }

    public ErrorsFragment getErrorsFragment() {
        return errorsFragment;
    }

    public PreviewFragment getPreviewFragment() {
        return previewFragment;
    }

    public TerminalFragment getTerminalFragment() {
        return terminalFragment;
    }

    public StructureFragment getStructureFragment() {
        return structureFragment;
    }

    public DownloadsFragment getDownloadsFragment() {
        return downloadsFragment;
    }

    public BuildFragment getBuildFragment() {
        return buildFragment;
    }
}
