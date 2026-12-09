package com.larv.ide.ui.activity;

import android.app.AlertDialog;
import android.content.Intent;
import android.view.View;
import android.widget.EditText;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.larv.ide.infrastructure.model.FileNode;
import com.larv.ide.infrastructure.model.Project;
import com.larv.ide.infrastructure.project.ProjectManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * File- and project-level actions: create/rename/delete, the file context
 * menu, project switching and project-wide search. Extracted from
 * MainActivity; the activity remains the state owner.
 */
final class ProjectActions {

    private final MainActivity activity;
    private ActivityResultLauncher<Intent> projectCreatorLauncher;

    /** Entry file to auto-open once the created project finishes opening. */
    String pendingEntryName = null;

    ProjectActions(MainActivity activity) {
        this.activity = activity;
    }

    void registerProjectCreator() {
        projectCreatorLauncher = activity.registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK
                    && result.getData() != null) {
                    String path = result.getData().getStringExtra(
                        com.larv.ide.ui.setup.ProjectCreatorActivity.EXTRA_PROJECT_PATH);
                    String entry = result.getData().getStringExtra(
                        com.larv.ide.ui.setup.ProjectCreatorActivity.EXTRA_ENTRY_NAME);
                    if (path != null && !path.isEmpty()) {
                        File dir = new File(path);
                        pendingEntryName = (entry != null && !entry.isEmpty()) ? entry : null;
                        activity.switchToProject(new Project(dir.getName(), dir.getAbsolutePath()));
                    }
                }
            });
    }

    void startProjectCreator() {
        projectCreatorLauncher.launch(new Intent(activity,
            com.larv.ide.ui.setup.ProjectCreatorActivity.class));
    }

    private String resolveTargetDirectory() {
        String selected = activity.selectedDirectory;
        if (selected != null && !selected.isEmpty()) {
            File dir = new File(selected);
            if (dir.exists() && dir.isDirectory()) {
                return dir.getAbsolutePath();
            }
        }
        return activity.currentProject != null ? activity.currentProject.getPath() : "";
    }

    void showNewFileDialog() {
        String target = resolveTargetDirectory();
        if (target.isEmpty()) return;

        final String parentPath = target;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("New File");
        builder.setMessage("In: " + new File(parentPath).getName());

        EditText input = MainDialogs.createIdeInput(activity,
            "File name with extension (e.g., Main.java)");
        builder.setView(MainDialogs.wrapDialogView(activity, input));

        builder.setPositiveButton("Create", (dialog, which) -> {
            String fileName = input.getText().toString().trim();
            if (fileName.isEmpty()) {
                Toast.makeText(activity, "File name cannot be empty", Toast.LENGTH_SHORT).show();
                return;
            }
            if (ProjectManager.isCppFileName(fileName) && !ProjectManager.isCppEnabled()) {
                dialog.dismiss();
                activity.showEmbeddedSetupDialog();
                return;
            }
            dialog.dismiss();
            activity.projectManager.createFile(parentPath, fileName,
                new ProjectManager.OnFileOperationCallback() {
                    @Override
                    public void onSuccess(File file) {
                        activity.openFileInEditor(file);
                        activity.projectManager.refreshFileTree();
                    }
                    @Override
                    public void onError(String error) {
                        activity.runOnUiThread(() -> Toast.makeText(activity, error,
                            Toast.LENGTH_SHORT).show());
                    }
                });
        });
        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    void showNewFolderDialog() {
        String target = resolveTargetDirectory();
        if (target.isEmpty()) return;

        final String parentPath = target;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("New Folder");
        builder.setMessage("In: " + new File(parentPath).getName());

        EditText input = MainDialogs.createIdeInput(activity, "Folder name");
        builder.setView(MainDialogs.wrapDialogView(activity, input));

        builder.setPositiveButton("Create", (dialog, which) -> {
            String folderName = input.getText().toString().trim();
            if (folderName.isEmpty()) {
                Toast.makeText(activity, "Folder name cannot be empty", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            activity.projectManager.createFolder(parentPath, folderName,
                new ProjectManager.OnFileOperationCallback() {
                    @Override
                    public void onSuccess(File file) {
                        activity.selectedDirectory = file.getAbsolutePath();
                        activity.runOnUiThread(() -> {
                            Toast.makeText(activity, "Folder created", Toast.LENGTH_SHORT).show();
                            activity.statusText.setText("Folder created: " + file.getName());
                            activity.projectManager.refreshFileTree();
                        });
                    }
                    @Override
                    public void onError(String error) {
                        activity.runOnUiThread(() -> Toast.makeText(activity, error,
                            Toast.LENGTH_SHORT).show());
                    }
                });
        });
        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    void showFileContextMenu(FileNode node, View anchor) {
        PopupMenu popup = new PopupMenu(activity, anchor);
        popup.getMenu().add(node.getName()).setEnabled(false);

        if (node.getType() == FileNode.Type.DIRECTORY) {
            popup.getMenu().add("New File").setOnMenuItemClickListener(item -> {
                activity.selectedDirectory = node.getPath();
                showNewFileDialog();
                return true;
            });
            popup.getMenu().add("New Folder").setOnMenuItemClickListener(item -> {
                activity.selectedDirectory = node.getPath();
                showNewFolderDialog();
                return true;
            });
            popup.getMenu().add("Open").setOnMenuItemClickListener(item -> {
                activity.selectedDirectory = node.getPath();
                activity.fileTreeAdapter.toggleExpansion(node);
                return true;
            });
        } else {
            popup.getMenu().add("Open").setOnMenuItemClickListener(item -> {
                activity.openFileInEditor(new File(node.getPath()));
                return true;
            });
        }

        popup.getMenu().add("Rename").setOnMenuItemClickListener(item -> {
            showRenameDialog(node);
            return true;
        });
        popup.getMenu().add("Move to folder…").setOnMenuItemClickListener(item -> {
            showMoveDialog(node);
            return true;
        });
        popup.getMenu().add("Delete").setOnMenuItemClickListener(item -> {
            confirmDelete(node);
            return true;
        });

        popup.show();
    }

    /** Folder picker fallback for phones where dragging files is awkward. */
    private void showMoveDialog(FileNode node) {
        if (activity.currentProject == null) return;
        File root = activity.currentProject.getRootDir();
        List<File> folders = new ArrayList<>();
        folders.add(root);
        collectFolders(root, folders, 200);
        // Don't offer the project's managed config folder as a drop target.
        List<String> labels = new ArrayList<>();
        List<File> choices = new ArrayList<>();
        for (File folder : folders) {
            if (folder.getName().equals("larv_config")) continue;
            String relative;
            try {
                relative = root.toPath().relativize(folder.toPath()).toString();
            } catch (Exception e) {
                relative = folder.getName();
            }
            choices.add(folder);
            labels.add(relative.isEmpty() ? ". (project root)" : relative);
        }
        new AlertDialog.Builder(activity)
            .setTitle("Move " + node.getName())
            .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                if (which < 0 || which >= choices.size()) return;
                activity.fileTreeDrag.moveFileNode(node, choices.get(which));
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private static void collectFolders(File dir, List<File> out, int limit) {
        if (dir == null || out.size() >= limit || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (out.size() >= limit) return;
            if (!child.isDirectory()) continue;
            String name = child.getName();
            if (name.startsWith(".") || name.equals("build") || name.equals("larv_config")) {
                continue;
            }
            out.add(child);
            collectFolders(child, out, limit);
        }
    }

    private void showRenameDialog(FileNode node) {
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("Rename");

        EditText input = MainDialogs.createIdeInput(activity, null);
        input.setText(node.getName());
        input.setSelection(input.getText().length());
        builder.setView(MainDialogs.wrapDialogView(activity, input));

        builder.setPositiveButton("Rename", (dialog, which) -> {
            String newName = input.getText().toString().trim();
            if (!newName.isEmpty() && !newName.equals(node.getName())) {
                String oldPath = new File(node.getPath()).getAbsolutePath();
                activity.projectManager.renameFile(new File(node.getPath()), newName,
                    new ProjectManager.OnFileOperationCallback() {
                        @Override
                        public void onSuccess(File file) {
                            activity.fileTreeDrag.updateOpenFilesAfterMove(
                                oldPath, file.getAbsolutePath());
                            activity.projectManager.invalidateFileCache(oldPath);
                            activity.projectManager.invalidateFileCache(file.getAbsolutePath());
                            activity.runOnUiThread(() -> activity.projectManager.refreshFileTree());
                        }
                        @Override
                        public void onError(String error) {
                            activity.runOnUiThread(() -> Toast.makeText(activity, error,
                                Toast.LENGTH_SHORT).show());
                        }
                    });
            }
        });
        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    private void confirmDelete(FileNode node) {
        new AlertDialog.Builder(activity)
            .setTitle("Delete " + node.getName() + "?")
            .setMessage("This action cannot be undone.")
            .setPositiveButton("Delete", (dialog, which) -> {
                activity.projectManager.deleteFile(new File(node.getPath()),
                    new ProjectManager.OnFileOperationCallback() {
                        @Override
                        public void onSuccess(File file) {
                            activity.projectManager.refreshFileTree();
                            if (file.isDirectory()
                                && activity.selectedDirectory.startsWith(file.getAbsolutePath())) {
                                activity.selectedDirectory = activity.currentProject != null
                                    ? activity.currentProject.getPath() : "";
                            }
                        }
                        @Override
                        public void onError(String error) {
                            activity.runOnUiThread(() -> Toast.makeText(activity, error,
                                Toast.LENGTH_SHORT).show());
                        }
                    });
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    void showOpenProjectDialog() {
        List<Project> projects = activity.projectManager.getProjects();
        if (projects.isEmpty()) {
            Toast.makeText(activity, "No projects found. Create one first.",
                Toast.LENGTH_SHORT).show();
            return;
        }

        String[] names = new String[projects.size()];
        for (int i = 0; i < projects.size(); i++) {
            names[i] = projects.get(i).getName();
        }

        new AlertDialog.Builder(activity)
            .setTitle("Open Project")
            .setItems(names, (dialog, which) -> activity.switchToProject(projects.get(which)))
            .show();
    }

    void showProjectSearchDialog() {
        if (activity.currentProject == null) {
            Toast.makeText(activity, "Open a project first", Toast.LENGTH_SHORT).show();
            return;
        }
        final EditText input = MainDialogs.createIdeInput(activity, "Search text");
        new AlertDialog.Builder(activity)
            .setTitle("Search in Project")
            .setView(MainDialogs.wrapDialogView(activity, input))
            .setPositiveButton("Search", (dialog, which) -> {
                String query = input.getText().toString();
                if (query.trim().isEmpty()) return;
                activity.compilerExecutor.execute(() -> {
                    List<String[]> found = searchProjectFiles(query);
                    activity.runOnUiThread(() -> showSearchResults(query, found));
                });
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private List<String[]> searchProjectFiles(String query) {
        List<String[]> out = new ArrayList<>();
        File root = activity.currentProject.getRootDir();
        List<File> files = new ArrayList<>();
        collectProjectFiles(root, files, 0);
        String q = query.toLowerCase(java.util.Locale.ROOT);
        for (File f : files) {
            if (out.size() >= 300) break;
            if (f.length() > 2 * 1024 * 1024) continue;
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f),
                        java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                int no = 0;
                while ((line = br.readLine()) != null) {
                    no++;
                    if (line.toLowerCase(java.util.Locale.ROOT).contains(q)) {
                        out.add(new String[]{f.getAbsolutePath(),
                            String.valueOf(no), line.trim()});
                        if (out.size() >= 300) break;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private void collectProjectFiles(File dir, List<File> out, int depth) {
        if (depth > 8 || dir == null) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (c.getName().startsWith(".")) continue;
            if (c.isDirectory()) collectProjectFiles(c, out, depth + 1);
            else out.add(c);
        }
    }

    private void showSearchResults(String query, List<String[]> results) {
        if (results.isEmpty()) {
            Toast.makeText(activity, "No matches for \"" + query + "\"",
                Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[results.size()];
        for (int i = 0; i < results.size(); i++) {
            String[] r = results.get(i);
            labels[i] = new File(r[0]).getName() + ":" + r[1] + "  " + r[2];
        }
        new AlertDialog.Builder(activity)
            .setTitle("Search results (" + results.size() + ")")
            .setItems(labels, (dialog, which) -> {
                String[] r = results.get(which);
                activity.openFileInEditor(new File(r[0]));
            })
            .show();
    }
}
