package com.larv.ide.ui.fragment;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.larv.ide.R;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * Real PTY terminal: Termux's terminal-emulator creates a pseudo-terminal and
 * runs the embedded bash through proot inside it. Because the shell owns a tty,
 * prompt rendering, echo, line editing, Ctrl-C and job control all behave like a
 * desktop terminal instead of a pair of anonymous pipes.
 */
public class TerminalFragment extends Fragment {

    private static final String TAG = "TerminalFragment";
    private static final int TRANSCRIPT_ROWS = 5000;

    private static final String PREFS = "terminal_prefs";
    private static final String KEY_FONT_SIZE = "font_size_dp";
    private static final int DEFAULT_FONT_SIZE_DP = 15;
    private static final int MIN_FONT_SIZE_DP = 8;
    private static final int MAX_FONT_SIZE_DP = 32;

    private static final String[] EXTRA_KEYS = {
        "A\u2212", "A+", "Ctrl", "Esc", "Tab", "Paste",
        "\u2191", "\u2193", "\u2190", "\u2192", "-", "/", "|", "~"
    };

    private FrameLayout terminalContainer;
    private TextView emptyView;
    private android.widget.HorizontalScrollView extraKeysBar;
    private TerminalView terminalView;
    private TerminalSession session;

    private File pendingWorkdir;
    private File requestedWorkdir;
    private boolean startPending = false;

    private boolean ctrlPressed;
    private boolean altPressed;
    private boolean shiftPressed;

    private int fontSizeDp = DEFAULT_FONT_SIZE_DP;

    private final TerminalSessionClient sessionClient = new TerminalSessionClient() {
        // Called from the PTY reader thread whenever new output arrives. Without
        // repainting here the terminal only refreshes when the view is re-laid
        // out (e.g. after switching tabs), which looks like "input is delayed".
        @Override public void onTextChanged(TerminalSession changedSession) {
            final TerminalView view = terminalView;
            if (view != null) view.post(view::onScreenUpdated);
        }

        @Override public void onTitleChanged(TerminalSession changedSession) { }

        @Override public void onSessionFinished(TerminalSession finishedSession) {
            Log.d(TAG, "Shell exited with status " + finishedSession.getExitStatus());
            final TerminalView view = terminalView;
            if (view != null) view.post(view::onScreenUpdated);
        }

        @Override public void onCopyTextToClipboard(TerminalSession changedSession, String text) {
            ClipboardManager cm = (ClipboardManager) requireContext()
                .getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("terminal", text));
        }

        @Override public void onPasteTextFromClipboard(TerminalSession changedSession) {
            pasteFromClipboard();
        }

        @Override public void onBell(TerminalSession changedSession) { }

        @Override public void onColorsChanged(TerminalSession changedSession) { }

        @Override public void onTerminalCursorStateChange(boolean state) { }

        @Override public Integer getTerminalCursorStyle() { return null; }

        @Override public void logError(String tag, String message) { Log.e(tag, message); }
        @Override public void logWarn(String tag, String message) { Log.w(tag, message); }
        @Override public void logInfo(String tag, String message) { Log.i(tag, message); }
        @Override public void logDebug(String tag, String message) { Log.d(tag, message); }
        @Override public void logVerbose(String tag, String message) { Log.v(tag, message); }

        @Override public void logStackTraceWithMessage(String tag, String message, Exception e) {
            Log.e(tag, message, e);
        }

        @Override public void logStackTrace(String tag, Exception e) {
            Log.e(tag, "terminal error", e);
        }
    };

    private final TerminalViewClient viewClient = new TerminalViewClient() {
        // Pinch-to-zoom: the emulator reports a cumulative scale factor. When
        // the pinch passes a threshold, step the font one point and reset the
        // factor so one gesture does not jump through the whole range.
        @Override public float onScale(float scale) {
            if (scale < 0.9f || scale > 1.1f) {
                changeFontSize(scale > 1f ? 1 : -1);
                return 1f;
            }
            return scale;
        }

        @Override public void onSingleTapUp(MotionEvent event) {
            showSoftKeyboard();
        }

        @Override public boolean shouldBackButtonBeMappedToEscape() { return false; }

        @Override public boolean shouldEnforceCharBasedInput() { return true; }

        @Override public boolean shouldUseCtrlSpaceWorkaround() { return false; }

        @Override public boolean isTerminalViewSelected() { return true; }

        @Override public void copyModeChanged(boolean copyMode) { }

        @Override public boolean onKeyDown(int keyCode, KeyEvent event, TerminalSession s) {
            return false;
        }

        @Override public boolean onKeyUp(int keyCode, KeyEvent event) { return false; }

        @Override public boolean onLongPress(MotionEvent event) { return false; }

        @Override public boolean readControlKey() { return ctrlPressed; }

        @Override public boolean readAltKey() { return altPressed; }

        @Override public boolean readShiftKey() { return shiftPressed; }

        @Override public boolean readFnKey() { return false; }

        @Override public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession s) {
            return false;
        }

        @Override public void onEmulatorSet() { }

        @Override public void logError(String tag, String message) { Log.e(tag, message); }
        @Override public void logWarn(String tag, String message) { Log.w(tag, message); }
        @Override public void logInfo(String tag, String message) { Log.i(tag, message); }
        @Override public void logDebug(String tag, String message) { Log.d(tag, message); }
        @Override public void logVerbose(String tag, String message) { Log.v(tag, message); }

        @Override public void logStackTraceWithMessage(String tag, String message, Exception e) {
            Log.e(tag, message, e);
        }

        @Override public void logStackTrace(String tag, Exception e) {
            Log.e(tag, "terminal error", e);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_terminal, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        emptyView = view.findViewById(R.id.terminalEmpty);
        terminalContainer = view.findViewById(R.id.terminalContainer);
        extraKeysBar = view.findViewById(R.id.terminalExtraKeys);
        emptyView.setOnClickListener(v -> openSession(requestedWorkdir));
        fontSizeDp = requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_FONT_SIZE, DEFAULT_FONT_SIZE_DP);
        if (fontSizeDp < MIN_FONT_SIZE_DP || fontSizeDp > MAX_FONT_SIZE_DP) {
            fontSizeDp = DEFAULT_FONT_SIZE_DP;
        }
        if (startPending) {
            startPending = false;
            openSession(pendingWorkdir);
        }
    }

    /** True when a shell is already running, so callers can avoid restarting it. */
    public boolean hasSession() {
        return session != null && session.isRunning();
    }

    public void openSession(@Nullable File workingDirectory) {
        requestedWorkdir = workingDirectory;
        if (terminalContainer == null) {
            pendingWorkdir = workingDirectory;
            startPending = true;
            return;
        }
        if (!EmbeddedRuntime.isEmbeddedReady(requireContext())) {
            closeSession();
            terminalContainer.setVisibility(View.GONE);
            emptyView.setVisibility(View.VISIBLE);
            emptyView.setText("Linux runtime not installed.\n\n"
                + "Download it from Settings \u2192 Linux Environment "
                + "to open a real Linux terminal.");
            return;
        }

        // Reuse the running shell instead of killing it on every tab switch.
        if (session != null && session.isRunning()) {
            emptyView.setVisibility(View.GONE);
            terminalContainer.setVisibility(View.VISIBLE);
            showExtraKeysBar();
            focusTerminal();
            return;
        }

        closeSession();
        File workdir = workingDirectory != null && workingDirectory.isDirectory()
            ? workingDirectory : requireContext().getFilesDir();

        TerminalSession created;
        try {
            EmbeddedLinuxBackend backend = new EmbeddedLinuxBackend(requireContext());
            EmbeddedLinuxBackend.ShellSpec spec = backend.buildInteractiveShell(
                workdir.getAbsolutePath());
            created = new TerminalSession(spec.executable, spec.workingDirectory,
                spec.argv, spec.environment, TRANSCRIPT_ROWS, sessionClient);
        } catch (Exception e) {
            Log.e(TAG, "Could not start terminal", e);
            terminalContainer.setVisibility(View.GONE);
            emptyView.setVisibility(View.VISIBLE);
            emptyView.setText("Could not start the Linux shell.\n\n"
                + e.getMessage());
            return;
        }

        TerminalView view = new TerminalView(requireContext(), null);
        // TerminalView is a plain View and is not focusable by default, so the
        // IME would never attach to it. Make it behave like an editable field.
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setClickable(true);
        view.setTerminalViewClient(viewClient);
        view.setTextSize(fontSizeDp);
        terminalContainer.addView(view, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        terminalView = view;

        session = created;
        view.attachSession(created);

        emptyView.setVisibility(View.GONE);
        terminalContainer.setVisibility(View.VISIBLE);
        showExtraKeysBar();
        focusTerminal();
    }

    private void focusTerminal() {
        TerminalView view = terminalView;
        if (view == null) return;
        view.post(() -> {
            if (terminalView != view || view.getParent() == null) return;
            view.requestFocus();
            showSoftKeyboard();
        });
    }

    private void showSoftKeyboard() {
        TerminalView view = terminalView;
        if (view == null || getContext() == null) return;
        view.requestFocus();
        InputMethodManager imm = (InputMethodManager) requireContext()
            .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return;
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
        view.postDelayed(() -> {
            if (terminalView == view && view.hasWindowFocus()) {
                imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 120);
    }

    private void showExtraKeysBar() {
        if (extraKeysBar == null || getContext() == null) return;
        android.widget.LinearLayout row =
            (android.widget.LinearLayout) extraKeysBar.getChildAt(0);
        if (row == null) return;
        if (row.getChildCount() > 0) {
            extraKeysBar.setVisibility(View.VISIBLE);
            return;
        }
        for (String key : EXTRA_KEYS) {
            android.widget.Button b = new android.widget.Button(getContext(), null, 0);
            b.setText(key);
            b.setTextSize(12);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            int p = Math.round(8 * getResources().getDisplayMetrics().density);
            b.setPadding(p, p / 2, p, p / 2);
            b.setOnClickListener(v -> sendExtraKey(key));
            row.addView(b);
        }
        extraKeysBar.setVisibility(View.VISIBLE);
    }

    private void sendExtraKey(String key) {
        switch (key) {
            case "A\u2212":
                changeFontSize(-1);
                break;
            case "A+":
                changeFontSize(1);
                break;
            case "Ctrl":
                ctrlPressed = !ctrlPressed;
                break;
            case "Esc":
                write("\u001b");
                break;
            case "Tab":
                write("\t");
                break;
            case "Paste":
                pasteFromClipboard();
                break;
            case "\u2191": write("\u001b[A"); break;
            case "\u2193": write("\u001b[B"); break;
            case "\u2192": write("\u001b[C"); break;
            case "\u2190": write("\u001b[D"); break;
            default: write(key); break;
        }
        if (terminalView != null) terminalView.requestFocus();
    }

    /**
     * Step the terminal font size (pinch or A−/A+) and persist the choice so it
     * survives tab switches and app restarts. Clamped to a readable range.
     */
    private void changeFontSize(int delta) {
        int next = Math.max(MIN_FONT_SIZE_DP,
            Math.min(MAX_FONT_SIZE_DP, fontSizeDp + delta));
        if (next == fontSizeDp) return;
        fontSizeDp = next;
        if (getContext() != null) {
            requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_FONT_SIZE, fontSizeDp).apply();
        }
        TerminalView view = terminalView;
        if (view != null) view.setTextSize(fontSizeDp);
    }

    private void write(String text) {
        TerminalSession s = session;
        if (s == null) return;
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        s.write(data, 0, data.length);
    }

    private void pasteFromClipboard() {
        if (getContext() == null) return;
        ClipboardManager cm = (ClipboardManager) requireContext()
            .getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = cm == null ? null : cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < clip.getItemCount(); i++) {
            ClipData.Item item = clip.getItemAt(i);
            if (item.getText() != null) sb.append(item.getText());
            else if (item.getUri() != null) sb.append(item.getUri().toString());
        }
        if (sb.length() > 0) write(sb.toString());
    }

    private void closeSession() {
        if (terminalView != null && terminalView.getParent() != null) {
            ((ViewGroup) terminalView.getParent()).removeView(terminalView);
        }
        terminalView = null;
        if (session != null) {
            try {
                if (session.isRunning()) session.finishIfRunning();
            } catch (Exception ignored) {
            }
            session = null;
        }
        if (extraKeysBar != null) extraKeysBar.setVisibility(View.GONE);
    }

    @Override
    public void onDestroyView() {
        closeSession();
        super.onDestroyView();
    }
}
