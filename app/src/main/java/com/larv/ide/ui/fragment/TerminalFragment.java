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
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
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
import java.util.ArrayList;
import java.util.List;

/**
 * Real PTY terminal: Termux's terminal-emulator creates a pseudo-terminal and
 * runs the embedded bash through proot inside it. Because the shell owns a tty,
 * prompt rendering, echo, line editing, Ctrl-C and job control all behave like a
 * desktop terminal instead of a pair of anonymous pipes.
 *
 * <p>Supports multiple shells at once: each tab is an independent PTY session,
 * and a single {@link TerminalView} re-attaches to the selected one (the screen
 * state belongs to the session, so switching is lossless).</p>
 */
public class TerminalFragment extends Fragment {

    private static final String TAG = "TerminalFragment";
    private static final int TRANSCRIPT_ROWS = 5000;
    /** Hard cap so a low-end device cannot run out of memory from shells. */
    private static final int MAX_TABS = 8;

    private static final String PREFS = "terminal_prefs";
    private static final String KEY_FONT_SIZE = "font_size_dp";
    private static final int DEFAULT_FONT_SIZE_DP = 15;
    private static final int MIN_FONT_SIZE_DP = 8;
    private static final int MAX_FONT_SIZE_DP = 32;

    private static final String[] EXTRA_KEYS = {
        "A\u2212", "A+", "Ctrl", "Esc", "Tab", "Paste",
        "\u2191", "\u2193", "\u2190", "\u2192", "-", "/", "|", "~"
    };

    /** One running shell: its PTY session and display title. */
    private static final class ShellTab {
        final TerminalSession session;
        String title;

        ShellTab(TerminalSession session, String title) {
            this.session = session;
            this.title = title;
        }
    }

    private FrameLayout terminalContainer;
    private TextView emptyView;
    private android.widget.HorizontalScrollView extraKeysBar;
    private android.widget.HorizontalScrollView tabScroll;
    private LinearLayout tabStrip;
    private TerminalView terminalView;

    private final List<ShellTab> tabs = new ArrayList<>();
    private int activeTab = -1;
    private int tabCounter = 0;
    private File lastWorkdir;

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
            if (view != null && isActive(changedSession)) {
                view.post(view::onScreenUpdated);
            }
        }

        @Override public void onTitleChanged(TerminalSession changedSession) {
            for (int i = 0; i < tabs.size(); i++) {
                if (tabs.get(i).session == changedSession) {
                    String title = changedSession.getTitle();
                    if (title != null && !title.trim().isEmpty()) {
                        final int index = i;
                        final String text = title.trim();
                        if (tabStrip != null) {
                            tabStrip.post(() -> {
                                tabs.get(index).title = text;
                                renderTabs();
                            });
                        } else {
                            tabs.get(index).title = text;
                        }
                    }
                    break;
                }
            }
        }

        @Override public void onSessionFinished(TerminalSession finishedSession) {
            Log.d(TAG, "Shell exited with status " + finishedSession.getExitStatus());
            final TerminalView view = terminalView;
            if (view != null) {
                view.post(() -> {
                    if (isActive(finishedSession)) view.onScreenUpdated();
                    renderTabs();
                });
            }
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
            // A physical keyboard works natively here; nothing to remap.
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
        tabScroll = view.findViewById(R.id.terminalTabScroll);
        tabStrip = view.findViewById(R.id.terminalTabs);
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
        for (ShellTab tab : tabs) {
            if (tab.session.isRunning()) return true;
        }
        return false;
    }

    public void openSession(@Nullable File workingDirectory) {
        requestedWorkdir = workingDirectory;
        if (workingDirectory != null) lastWorkdir = workingDirectory;
        if (terminalContainer == null) {
            pendingWorkdir = workingDirectory;
            startPending = true;
            return;
        }
        if (!EmbeddedRuntime.isEmbeddedReady(requireContext())) {
            closeAllSessions();
            terminalContainer.setVisibility(View.GONE);
            emptyView.setVisibility(View.VISIBLE);
            emptyView.setText("Linux runtime not installed.\n\n"
                + "Download it from Settings \u2192 Linux Environment "
                + "to open a real Linux terminal.");
            return;
        }

        // Reuse the running shell instead of killing it on every tab switch.
        if (!tabs.isEmpty()) {
            emptyView.setVisibility(View.GONE);
            terminalContainer.setVisibility(View.VISIBLE);
            selectTab(activeTab < 0 ? 0 : activeTab, false);
            showExtraKeysBar();
            focusTerminal();
            return;
        }

        createTab(workingDirectory != null && workingDirectory.isDirectory()
            ? workingDirectory : requireContext().getFilesDir());
        showExtraKeysBar();
        focusTerminal();
    }

    /**
     * Types a command into the active shell (opening one if needed), so build
     * output streams live and Ctrl+C still stops it.
     */
    public void runInTerminal(String command) {
        if (command == null || command.trim().isEmpty()) return;
        if (terminalContainer == null) return;
        if (tabs.isEmpty()) openSession(requestedWorkdir);
        if (tabs.isEmpty()) return;
        write(command + "\n");
        // WebView-like embedders can coalesce output; explicitly repaint after
        // injecting a command so output appears immediately.
        if (terminalView != null) terminalView.post(terminalView::onScreenUpdated);
        focusTerminal();
    }

    /** Open one more shell next to the existing tabs. */
    public void newTab(@Nullable File workingDirectory) {
        if (terminalContainer == null) {
            pendingWorkdir = workingDirectory;
            startPending = true;
            return;
        }
        if (!EmbeddedRuntime.isEmbeddedReady(requireContext())) {
            openSession(workingDirectory);
            return;
        }
        if (tabs.size() >= MAX_TABS) {
            android.widget.Toast.makeText(requireContext(),
                "At most " + MAX_TABS + " terminals at once", android.widget.Toast.LENGTH_SHORT)
                .show();
            return;
        }
        File workdir = workingDirectory != null && workingDirectory.isDirectory()
            ? workingDirectory
            : (lastWorkdir != null && lastWorkdir.isDirectory()
                ? lastWorkdir : requireContext().getFilesDir());
        createTab(workdir);
        focusTerminal();
    }

    private void createTab(File workdir) {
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
            emptyView.setText("Could not start the Linux shell.\n\n" + e.getMessage());
            return;
        }
        lastWorkdir = workdir;
        tabCounter++;
        String name = workdir.getName();
        String title = tabCounter == 1 ? "bash"
            : "bash " + tabCounter;
        if (name != null && !name.isEmpty() && !name.equals("files")) {
            title = name + " \u00b7 " + tabCounter;
        }
        tabs.add(new ShellTab(created, title));

        if (terminalView == null) {
            TerminalView view = new TerminalView(requireContext(), null);
            // TerminalView is a plain View and is not focusable by default, so
            // the IME would never attach to it. Make it behave like a field.
            view.setFocusable(true);
            view.setFocusableInTouchMode(true);
            view.setClickable(true);
            view.setTerminalViewClient(viewClient);
            view.setTextSize(fontSizeDp);
            terminalContainer.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            terminalView = view;
        }
        emptyView.setVisibility(View.GONE);
        terminalContainer.setVisibility(View.VISIBLE);
        selectTab(tabs.size() - 1, false);
    }

    private void selectTab(int index, boolean focus) {
        if (index < 0 || index >= tabs.size() || terminalView == null) return;
        activeTab = index;
        terminalView.attachSession(tabs.get(index).session);
        terminalView.post(terminalView::onScreenUpdated);
        renderTabs();
        if (focus) focusTerminal();
    }

    private void closeTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        ShellTab tab = tabs.remove(index);
        try {
            if (tab.session.isRunning()) tab.session.finishIfRunning();
        } catch (Exception ignored) {
        }
        if (tabs.isEmpty()) {
            activeTab = -1;
            closeTerminalView();
            emptyView.setVisibility(View.VISIBLE);
            emptyView.setText("Tap here to start a shell");
            tabScroll.setVisibility(View.GONE);
        } else {
            activeTab = Math.min(index, tabs.size() - 1);
            selectTab(activeTab, false);
        }
        renderTabs();
    }

    private boolean isActive(TerminalSession session) {
        return activeTab >= 0 && activeTab < tabs.size()
            && tabs.get(activeTab).session == session;
    }

    /** Draw one chip per shell: tap selects, long-press closes, + opens another. */
    private void renderTabs() {
        if (tabStrip == null || getContext() == null) return;
        tabStrip.removeAllViews();
        if (tabs.isEmpty()) {
            tabScroll.setVisibility(View.GONE);
            return;
        }
        tabScroll.setVisibility(View.VISIBLE);
        int accent = ContextCompat.getColor(requireContext(), R.color.agent_accent);
        int textPrimary = ContextCompat.getColor(requireContext(), R.color.text_primary);
        int textSecondary = ContextCompat.getColor(requireContext(), R.color.text_secondary);
        int surface = ContextCompat.getColor(requireContext(), R.color.surface_variant);
        int pad = Math.round(8 * getResources().getDisplayMetrics().density);
        for (int i = 0; i < tabs.size(); i++) {
            ShellTab tab = tabs.get(i);
            final int index = i;
            TextView chip = new TextView(requireContext());
            boolean active = i == activeTab;
            boolean running = tab.session.isRunning();
            chip.setText(running ? tab.title : tab.title + " (exited)");
            chip.setTextSize(11);
            chip.setSingleLine(true);
            chip.setPadding(pad, pad / 2, pad, pad / 2);
            chip.setTextColor(active ? accent : (running ? textPrimary : textSecondary));
            chip.setBackgroundColor(active ? surface : 0);
            chip.setOnClickListener(v -> {
                selectTab(index, true);
                focusTerminal();
            });
            chip.setOnLongClickListener(v -> {
                closeTab(index);
                return true;
            });
            tabStrip.addView(chip);
        }
        TextView plus = new TextView(requireContext());
        plus.setText("+");
        plus.setTextSize(14);
        plus.setTextColor(accent);
        plus.setPadding(pad, pad / 2, pad, pad / 2);
        plus.setOnClickListener(v -> newTab(null));
        tabStrip.addView(plus);

        TextView fullscreen = new TextView(requireContext());
        fullscreen.setText("Full screen");
        fullscreen.setTextSize(11);
        fullscreen.setTextColor(accent);
        fullscreen.setPadding(pad, pad / 2, pad, pad / 2);
        fullscreen.setOnClickListener(v -> {
            android.content.Intent intent = new android.content.Intent(
                requireContext(), com.larv.ide.ui.TerminalActivity.class);
            File workdir = lastWorkdir != null && lastWorkdir.isDirectory()
                ? lastWorkdir : requestedWorkdir;
            if (workdir != null) {
                intent.putExtra(com.larv.ide.ui.TerminalActivity.EXTRA_WORKDIR,
                    workdir.getAbsolutePath());
            }
            startActivity(intent);
        });
        tabStrip.addView(fullscreen);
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
        LinearLayout row = (LinearLayout) extraKeysBar.getChildAt(0);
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
        TerminalSession s = activeTab >= 0 && activeTab < tabs.size()
            ? tabs.get(activeTab).session : null;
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

    private void closeTerminalView() {
        if (terminalView != null && terminalView.getParent() != null) {
            ((ViewGroup) terminalView.getParent()).removeView(terminalView);
        }
        terminalView = null;
        terminalContainer.setVisibility(View.GONE);
        if (extraKeysBar != null) extraKeysBar.setVisibility(View.GONE);
    }

    private void closeAllSessions() {
        for (ShellTab tab : tabs) {
            try {
                if (tab.session.isRunning()) tab.session.finishIfRunning();
            } catch (Exception ignored) {
            }
        }
        tabs.clear();
        activeTab = -1;
        closeTerminalView();
        if (tabScroll != null) tabScroll.setVisibility(View.GONE);
    }

    @Override
    public void onDestroyView() {
        closeAllSessions();
        tabStrip = null;
        tabScroll = null;
        super.onDestroyView();
    }
}
