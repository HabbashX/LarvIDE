package com.larv.ide.ui.activity;

import android.content.SharedPreferences;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;

import com.larv.ide.R;

/**
 * Hardware-keyboard shortcuts, for phones and tablets with a keyboard attached.
 *
 * <p>Only combinations that make no sense to the focused terminal are
 * intercepted: when a shell has focus, Ctrl+B, Ctrl+C, Ctrl+S and friends must
 * reach the PTY unchanged (readline bindings, flow control, SIGINT).</p>
 */
public final class KeyboardShortcuts {

    public static final String PREF_ENABLED = "keyboardShortcuts";

    private KeyboardShortcuts() {
    }

    public static boolean enabled(SharedPreferences prefs) {
        return prefs == null || prefs.getBoolean(PREF_ENABLED, true);
    }

    /** @return true when the event was consumed by an IDE shortcut */
    static boolean handle(MainActivity activity, KeyEvent event) {
        if (activity == null || event == null) return false;
        if (event.getRepeatCount() > 0) return false;
        if (!enabled(activity.prefs)) return false;
        if (isTerminalFocused(activity)) return false;

        int key = event.getKeyCode();
        boolean ctrl = event.isCtrlPressed();
        boolean shift = event.isShiftPressed();

        if (key == KeyEvent.KEYCODE_F5) {
            run(activity, shift ? R.id.menu_stop : R.id.menu_run);
            return true;
        }
        if (!ctrl) return false;

        switch (key) {
            case KeyEvent.KEYCODE_S:
                if (shift) activity.editorTabs.saveAllFiles();
                else activity.editorTabs.saveCurrentFile();
                return true;
            case KeyEvent.KEYCODE_O:
                if (shift) run(activity, R.id.menu_goto_symbol);
                else activity.projectActions.showOpenProjectDialog();
                return true;
            case KeyEvent.KEYCODE_N:
                activity.projectActions.startProjectCreator();
                return true;
            case KeyEvent.KEYCODE_P:
                run(activity, R.id.menu_search_everywhere);
                return true;
            case KeyEvent.KEYCODE_B:
                run(activity, R.id.menu_toggle_project);
                return true;
            case KeyEvent.KEYCODE_J:
            case KeyEvent.KEYCODE_GRAVE:
                run(activity, R.id.menu_toggle_terminal);
                return true;
            case KeyEvent.KEYCODE_W: {
                int index = activity.tabLayout == null
                    ? -1 : activity.tabLayout.getSelectedTabPosition();
                if (index >= 0) activity.editorTabs.closeTab(index);
                return true;
            }
            case KeyEvent.KEYCODE_F:
                if (shift) {
                    run(activity, R.id.menu_search_project);
                    return true;
                }
                return false;
            case KeyEvent.KEYCODE_PERIOD:
                run(activity, R.id.menu_quick_fix);
                return true;
            case KeyEvent.KEYCODE_R:
                if (shift) {
                    run(activity, R.id.menu_rename_symbol);
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    /** Reuse the menu controller so the shortcut and the menu item agree. */
    private static void run(MainActivity activity, int menuItemId) {
        if (activity.menuController != null) {
            activity.menuController.onMenuBarItemSelected(menuItemId, 0);
        }
    }

    /** True when focus is (or is inside) the terminal: leave its keys alone. */
    private static boolean isTerminalFocused(MainActivity activity) {
        View focus = activity.getCurrentFocus();
        while (focus != null) {
            if ("com.termux.view.TerminalView".equals(focus.getClass().getName())) {
                return true;
            }
            if (!(focus.getParent() instanceof ViewGroup)) break;
            focus = (View) focus.getParent();
        }
        return false;
    }
}
