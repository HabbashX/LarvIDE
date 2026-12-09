package com.larv.ide.ui;

import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;

import com.larv.ide.ui.fragment.TerminalFragment;

import java.io.File;

/**
 * Full-screen, real Linux terminal: tabs, extra-key bar, pinch zoom and the
 * same PTY-backed shell as the bottom panel, with the whole screen to work in.
 */
public class TerminalActivity extends AppCompatActivity {

    public static final String EXTRA_WORKDIR = "workdir";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout container = new FrameLayout(this);
        container.setId(View.generateViewId());
        setContentView(container);
        ImmersiveMode.apply(this);

        TerminalFragment fragment = new TerminalFragment();
        getSupportFragmentManager().beginTransaction()
            .replace(container.getId(), fragment).commitNow();

        String workdir = getIntent().getStringExtra(EXTRA_WORKDIR);
        fragment.openSession(workdir == null ? null : new File(workdir));
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) ImmersiveMode.apply(this);
    }
}
