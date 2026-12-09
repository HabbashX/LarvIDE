package com.larv.ide.ui.activity;

import com.larv.ide.R;

import android.view.Menu;
import android.view.View;
import android.widget.Toast;

import com.larv.ide.infrastructure.run.RunDispatcher;
import com.larv.ide.ui.fragment.EditorFragment;

import java.io.File;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

/**
 * Owns the top menu bar: popup construction, menu-item dispatch, View-menu
 * check state, language/toolchain installation and build-output cleaning.
 * Extracted from MainActivity.
 */
final class MainMenuController {

    private final MainActivity activity;

    MainMenuController(MainActivity activity) {
        this.activity = activity;
    }

    void showMenuBarPopup(View anchor, int menuRes,
                          BiPredicate<Integer, Integer> itemHandler,
                          Consumer<Menu> preparer) {
        android.widget.PopupMenu popup = new android.widget.PopupMenu(activity, anchor);
        popup.getMenuInflater().inflate(menuRes, popup.getMenu());
        if (preparer != null) {
            preparer.accept(popup.getMenu());
        }
        popup.setOnMenuItemClickListener(item -> {
            if (itemHandler != null && itemHandler.test(item.getItemId(), item.getGroupId())) {
                return true;
            }
            return false;
        });
        popup.show();
    }

    boolean onMenuBarItemSelected(int itemId, int groupId) {
        if (itemId == R.id.menu_new_project) {
            activity.projectActions.startProjectCreator();
            return true;
        } else if (itemId == R.id.menu_open_project) {
            activity.projectActions.showOpenProjectDialog();
            return true;
        } else if (itemId == R.id.menu_new_file) {
            if (activity.currentProject == null) {
                Toast.makeText(activity, "Open a project first", Toast.LENGTH_SHORT).show();
            } else {
                activity.projectActions.showNewFileDialog();
            }
            return true;
        } else if (itemId == R.id.menu_new_folder) {
            if (activity.currentProject == null) {
                Toast.makeText(activity, "Open a project first", Toast.LENGTH_SHORT).show();
            } else {
                activity.projectActions.showNewFolderDialog();
            }
            return true;
        } else if (itemId == R.id.menu_save) {
            activity.editorTabs.saveCurrentFile();
            return true;
        } else if (itemId == R.id.menu_save_all) {
            activity.editorTabs.saveAllFiles();
            return true;
        } else if (itemId == R.id.menu_close_project) {
            activity.projectManager.closeProject();
            return true;
        } else if (itemId == R.id.menu_local_history) {
            activity.showLocalHistory();
            return true;
        } else if (itemId == R.id.menu_import_zip) {
            activity.importProjectZip();
            return true;
        } else if (itemId == R.id.menu_export_zip) {
            activity.exportProjectZip();
            return true;
        } else if (itemId == R.id.menu_undo) {
            runOnCurrentEditor(f -> f.execAction("undo"));
            return true;
        } else if (itemId == R.id.menu_redo) {
            runOnCurrentEditor(f -> f.execAction("redo"));
            return true;
        } else if (itemId == R.id.menu_search_everywhere) {
            activity.showSearchEverywhere();
            return true;
        } else if (itemId == R.id.menu_find) {
            runOnCurrentEditor(f -> f.execAction("find"));
            return true;
        } else if (itemId == R.id.menu_search_project) {
            activity.projectActions.showProjectSearchDialog();
            return true;
        } else if (itemId == R.id.menu_goto_definition) {
            activity.lspGoToDefinition();
            return true;
        } else if (itemId == R.id.menu_find_references) {
            activity.lspFindReferences();
            return true;
        } else if (itemId == R.id.menu_hover_info) {
            activity.lspQuickInfo();
            return true;
        } else if (itemId == R.id.menu_goto_symbol) {
            activity.lspDocumentSymbols();
            return true;
        } else if (itemId == R.id.menu_rename_symbol) {
            activity.lspRenameSymbol();
            return true;
        } else if (itemId == R.id.menu_quick_fix) {
            activity.lspQuickFix();
            return true;
        } else if (itemId == R.id.menu_toggle_project) {
            activity.toggleLeftWindow();
            return true;
        } else if (itemId == R.id.menu_toggle_terminal) {
            activity.toggleBottomWindow();
            return true;
        } else if (itemId == R.id.menu_fullscreen_terminal) {
            activity.openFullscreenTerminal();
            return true;
        } else if (itemId == R.id.menu_expand_editor) {
            activity.toggleMaximizeEditor();
            return true;
        } else if (itemId == R.id.menu_fullscreen) {
            activity.toggleFullScreen();
            return true;
        } else if (itemId == R.id.menu_run) {
            activity.runController.compileAndRun();
            return true;
        } else if (itemId == R.id.menu_compile) {
            activity.runController.compileAndRun();
            return true;
        } else if (itemId == R.id.menu_stop) {
            activity.runController.stopRunningProcess();
            return true;
        } else if (itemId == R.id.menu_open_terminal) {
            activity.runController.openEmbeddedTerminal();
            return true;
        } else if (itemId == R.id.menu_build_tasks) {
            activity.showBuildTasks();
            return true;
        } else if (itemId == R.id.menu_settings) {
            activity.showSettingsDialog();
            return true;
        } else if (itemId == R.id.menu_logs) {
            com.larv.ide.ui.dialog.LogsDialog.show(activity);
            return true;
        } else if (itemId == R.id.menu_language_servers) {
            activity.showLanguageServersDialog();
            return true;
        } else if (itemId == R.id.menu_packages) {
            activity.showPackageBrowser();
            return true;
        } else if (itemId == R.id.menu_database) {
            activity.showDatabaseDialog();
            return true;
        } else if (itemId == R.id.menu_about) {
            activity.showAboutDialog();
            return true;
        } else if (itemId == R.id.menu_help) {
            activity.showHelpDialog();
            return true;
        }
        return false;
    }

    private void runOnCurrentEditor(Consumer<EditorFragment> action) {
        if (!activity.currentEditorFile.isEmpty() && activity.editorFragment != null) {
            action.accept(activity.editorFragment);
        }
    }

    void syncViewMenuState(Menu menu) {
        android.view.MenuItem projectItem = menu.findItem(R.id.menu_toggle_project);
        if (projectItem != null) {
            projectItem.setChecked(activity.leftWindowVisible);
        }
        android.view.MenuItem terminalItem = menu.findItem(R.id.menu_toggle_terminal);
        if (terminalItem != null) {
            terminalItem.setChecked(activity.bottomWindowVisible);
        }
        android.view.MenuItem expandItem = menu.findItem(R.id.menu_expand_editor);
        if (expandItem != null) {
            expandItem.setChecked(activity.editorMaximized);
        }
        android.view.MenuItem fullScreenItem = menu.findItem(R.id.menu_fullscreen);
        if (fullScreenItem != null) {
            fullScreenItem.setChecked(activity.fullScreen);
        }
    }

    private void clearBuildOutput() {
        // Prefix .class output lives next to sources; dex scratch is per-run.
        // Full clean = drop dex scratch dirs.
        activity.compilerExecutor.execute(() -> {
            File dexScratch = new File(activity.getCacheDir(), "dexoutput");
            MainDialogs.deleteRecursive(dexScratch);
            dexScratch.mkdirs();
            activity.runOnUiThread(() -> activity.statusText.setText("Build output cleared"));
        });
    }
}
