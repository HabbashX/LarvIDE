package com.larv.ide.ui.setup;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.larv.ide.R;
import com.larv.ide.infrastructure.project.ProjectManager;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime;
import com.larv.ide.infrastructure.run.backend.embedded.PrefixInstaller;
import com.larv.ide.infrastructure.setup.SetupConfig;

/**
 * First-launch setup. Languages and toolchains are installed from the Packages
 * sheet, so this screen only installs the mandatory Linux runtime.
 */
public class SetupWizardActivity extends AppCompatActivity {

    private static final String PREFS = "larv_ide";

    private EmbeddedLinuxBackend backend;
    private SharedPreferences prefs;
    private LinearLayout stepHost;
    private TextView stepTitle;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        backend = new EmbeddedLinuxBackend(getApplicationContext());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        float screenDp = getResources().getDisplayMetrics().widthPixels
            / Math.max(1f, getResources().getDisplayMetrics().density);
        int pad = dp(screenDp < 480 ? 12 : 20);
        root.setPadding(pad, dp(12), pad, dp(12));
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.background));

        TextView brand = new TextView(this);
        brand.setText("Larv Code setup");
        brand.setTextSize(22);
        brand.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        brand.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(brand);

        stepTitle = new TextView(this);
        stepTitle.setText("Linux runtime — one-time download");
        stepTitle.setTextSize(13);
        stepTitle.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        stepTitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(stepTitle);

        ScrollView scroller = new ScrollView(this);
        scroller.setFillViewport(true);
        scroller.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        stepHost = new LinearLayout(this);
        stepHost.setOrientation(LinearLayout.VERTICAL);
        stepHost.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroller.addView(stepHost);
        root.addView(scroller);

        setContentView(root);
        buildRuntimeStep();
    }

    private void buildRuntimeStep() {
        TextView info = new TextView(this);
        info.setTextSize(13);
        info.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        stepHost.addView(info);

        ProgressBar progress = new ProgressBar(this, null,
            android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        stepHost.addView(progress);

        Button action = navButton("Download (~100–150 MB, WiFi recommended)", null);
        stepHost.addView(action);
        stepHost.addView(buttonRow(
            navButton("Later", v -> completeSetup()),
            navButton("Skip", v -> completeSetup())));

        final Runnable[] refreshRef = new Runnable[1];
        Runnable refresh = () -> {
            boolean ready = EmbeddedRuntime.isEmbeddedReady(this);
            boolean installing = backend.installer().isInstalling();
            if (ready) {
                info.setText("Linux runtime installed — ready.");
                info.setTextColor(ContextCompat.getColor(this, R.color.success));
                action.setText("Finish");
                action.setEnabled(true);
                action.setOnClickListener(v -> completeSetup());
            } else if (installing) {
                info.setText("Downloading…");
                action.setEnabled(false);
            } else if (!EmbeddedRuntime.isArm64()) {
                info.setText("Embedded Linux needs arm64 — this device is not supported.");
                info.setTextColor(ContextCompat.getColor(this, R.color.error));
                action.setEnabled(false);
            } else {
                info.setText("Larv Code runs real compilers, interpreters and databases "
                    + "inside the Linux environment — no other app needed. Install "
                    + "languages and build tools later from Packages.");
                action.setEnabled(true);
                action.setText("Download (~100–150 MB, WiFi recommended)");
                action.setOnClickListener(v -> download(progress, info, action,
                    () -> refreshRef[0].run()));
            }
        };
        refreshRef[0] = refresh;
        refresh.run();
    }

    private void download(ProgressBar progress, TextView info, Button action, Runnable refresh) {
        action.setEnabled(false);
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(true);
        info.setText("Downloading…");
        info.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        backend.installer().installAsync(null, new PrefixInstaller.Listener() {
            @Override public void onProgress(String stage, int percent) {
                info.setText(stage);
                if (percent > 0) {
                    progress.setIndeterminate(false);
                    progress.setProgress(Math.min(100, percent));
                }
            }
            @Override public void onComplete() {
                ProjectManager.setCppEnabled(true);
                Toast.makeText(SetupWizardActivity.this,
                    "Linux runtime ready", Toast.LENGTH_SHORT).show();
                refresh.run();
                progress.setVisibility(View.GONE);
            }
            @Override public void onError(String message) {
                info.setText("Download failed: " + message);
                info.setTextColor(ContextCompat.getColor(SetupWizardActivity.this,
                    R.color.error));
                action.setEnabled(true);
                progress.setVisibility(View.GONE);
            }
        });
    }

    private void completeSetup() {
        prefs.edit().putBoolean(SetupConfig.PREF_SETUP_COMPLETE, true).apply();
        ProjectManager.setCppEnabled(EmbeddedRuntime.isEmbeddedReady(this));
        Toast.makeText(this, "Setup complete — happy coding!", Toast.LENGTH_SHORT).show();
        finish();
    }

    private Button navButton(String text, View.OnClickListener l) {
        Button b = new Button(this, null, 0);
        b.setText(text);
        b.setTextSize(13);
        if (l != null) b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.gravity = Gravity.CENTER_VERTICAL;
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout buttonRow(View... views) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, 0);
        for (View v : views) row.addView(v);
        return row;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
