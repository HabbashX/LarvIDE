package com.larv.ide.ui.activity;

import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.larv.ide.R;
import com.larv.ide.infrastructure.database.DatabaseConnection;
import com.larv.ide.infrastructure.database.DatabaseSchema;
import com.larv.ide.infrastructure.database.DatabaseStore;
import com.larv.ide.infrastructure.database.SqlCommands;
import com.larv.ide.infrastructure.run.backend.ExecRequest;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.ui.view.ErDiagramView;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Database explorer: table list, row preview, ad-hoc SQL and an ER diagram,
 * all running through the real sqlite3/psql binaries in the Linux environment.
 */
public final class DatabaseExplorerDialog {

    private final MainActivity activity;
    private final DatabaseConnection connection;
    private final File projectRoot;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private TextView results;
    private TextView status;
    private EditText query;
    private LinearLayout tableChips;

    private DatabaseExplorerDialog(MainActivity activity, DatabaseConnection connection,
                                   File projectRoot) {
        this.activity = activity;
        this.connection = connection;
        this.projectRoot = projectRoot;
    }

    public static void show(MainActivity activity, DatabaseConnection connection,
                            File projectRoot) {
        if (activity == null || connection == null || projectRoot == null) return;
        new DatabaseExplorerDialog(activity, connection, projectRoot).open();
    }

    private void open() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(18);
        root.setPadding(p, dp(6), p, dp(4));

        TextView summary = new TextView(activity);
        summary.setText(connection.describe() + "\nClients come from Packages → Databases.");
        summary.setTextSize(11);
        summary.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        root.addView(summary);

        tableChips = new LinearLayout(activity);
        tableChips.setOrientation(LinearLayout.HORIZONTAL);
        tableChips.setPadding(0, dp(6), 0, dp(6));
        HorizontalScrollView chipScroll = new HorizontalScrollView(activity);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(tableChips);
        root.addView(chipScroll);

        query = new EditText(activity);
        query.setHint("SELECT * FROM table_name LIMIT 50;");
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        query.setTextSize(12);
        query.setTypeface(android.graphics.Typeface.MONOSPACE);
        query.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        query.setHintTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        query.setBackground(ContextCompat.getDrawable(activity, R.drawable.edittext_ide));
        query.setPadding(dp(8), dp(6), dp(8), dp(6));
        root.addView(query);

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(6), 0, dp(6));
        actions.addView(actionButton("Run query", v -> runQuery()));
        actions.addView(actionButton("Diagram", v -> loadDiagram()));
        actions.addView(actionButton("Refresh", v -> loadTables()));
        root.addView(actions);

        status = new TextView(activity);
        status.setTextSize(10);
        status.setTextColor(ContextCompat.getColor(activity, R.color.agent_accent));
        root.addView(status);

        results = new TextView(activity);
        results.setTextSize(9);
        results.setTypeface(android.graphics.Typeface.MONOSPACE);
        results.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        results.setTextIsSelectable(true);
        results.setPadding(dp(6), dp(6), dp(6), dp(6));
        ScrollView resultScroll = new ScrollView(activity);
        resultScroll.addView(results);
        root.addView(resultScroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle("Database explorer")
            .setView(root)
            .setNegativeButton("Close", null)
            .create();
        dialog.setOnDismissListener(d -> executor.shutdownNow());
        dialog.show();
        loadTables();
    }

    private TextView actionButton(String text, View.OnClickListener click) {
        TextView button = new TextView(activity);
        button.setText(text);
        button.setTextSize(11);
        button.setPadding(dp(10), dp(7), dp(10), dp(7));
        button.setTextColor(ContextCompat.getColor(activity, R.color.agent_accent));
        button.setBackground(ContextCompat.getDrawable(activity, R.drawable.bg_welcome_chip));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginEnd(dp(6));
        button.setLayoutParams(params);
        button.setOnClickListener(click);
        return button;
    }

    // ------------------------------------------------------------- data loading

    private void loadTables() {
        setStatus("Reading tables…");
        String sql = connection.engine == DatabaseConnection.Engine.POSTGRESQL
            ? "SELECT tablename FROM pg_tables WHERE schemaname='public' ORDER BY 1;"
            : "SELECT name FROM sqlite_master WHERE type='table' "
                + "AND name NOT LIKE 'sqlite_%' ORDER BY name;";
        runSql(sql, false, output -> {
            tableChips.removeAllViews();
            List<String> names = DatabaseSchema.parseTableNames(output);
            if (names.isEmpty()) {
                setStatus(output.trim().isEmpty() ? "No tables in this database"
                    : output.trim());
                return;
            }
            setStatus(names.size() + " table(s) · tap one to preview");
            for (String name : names) {
                TextView chip = actionButton(name, v -> {
                    query.setText("SELECT * FROM \"" + name.replace("\"", "\"\"")
                        + "\" LIMIT 50;");
                    runQuery();
                });
                tableChips.addView(chip);
            }
        });
    }

    private void runQuery() {
        String sql = query.getText().toString().trim();
        if (sql.isEmpty()) {
            Toast.makeText(activity, "Write a SQL query first", Toast.LENGTH_SHORT).show();
            return;
        }
        setStatus("Running…");
        runSql(sql, true, output -> {
            results.setText(output.trim().isEmpty() ? "(no rows)" : output);
            setStatus("Done");
            // CREATE/INSERT/UPDATE/DROP queries must refresh tables + results;
            // SELECT just reloads the list harmlessly on the same worker.
            loadTables();
        });
    }

    private void loadDiagram() {
        setStatus("Reading schema…");
        final String sql;
        if (connection.engine == DatabaseConnection.Engine.POSTGRESQL) {
            sql = "PG";
        } else {
            sql = "SELECT 'C', m.name, p.name, ifnull(p.type,''), p.pk "
                + "FROM sqlite_master m JOIN pragma_table_info(m.name) p "
                + "WHERE m.type='table' AND m.name NOT LIKE 'sqlite_%' "
                + "ORDER BY m.name, p.cid; "
                + "SELECT 'F', m.name, f.\"from\", f.\"table\", ifnull(f.\"to\",'') "
                + "FROM sqlite_master m JOIN pragma_foreign_key_list(m.name) f "
                + "WHERE m.type='table' AND m.name NOT LIKE 'sqlite_%';";
        }
        if ("PG".equals(sql)) {
            loadPostgresSchema();
            return;
        }
        runSql(sql, false, output -> {
            DatabaseSchema schema = DatabaseSchema.parseSqliteSchema(output);
            showDiagram(schema);
        });
    }

    private void loadPostgresSchema() {
        String columns = "SELECT c.table_name, c.column_name, c.data_type, "
            + "CASE WHEN pk.column_name IS NOT NULL THEN 'PK' ELSE '' END "
            + "FROM information_schema.columns c LEFT JOIN ("
            + "SELECT kcu.table_name, kcu.column_name FROM information_schema.table_constraints tc "
            + "JOIN information_schema.key_column_usage kcu ON tc.constraint_name = kcu.constraint_name "
            + "AND tc.table_schema = kcu.table_schema WHERE tc.constraint_type = 'PRIMARY KEY' "
            + ") pk ON pk.table_name = c.table_name AND pk.column_name = c.column_name "
            + "WHERE c.table_schema = 'public' ORDER BY c.table_name, c.ordinal_position;";
        String fks = "SELECT tc.table_name, kcu.column_name, ccu.table_name, ccu.column_name "
            + "FROM information_schema.table_constraints tc "
            + "JOIN information_schema.key_column_usage kcu ON tc.constraint_name = kcu.constraint_name "
            + "AND tc.table_schema = kcu.table_schema "
            + "JOIN information_schema.constraint_column_usage ccu ON ccu.constraint_name = tc.constraint_name "
            + "AND ccu.table_schema = tc.table_schema WHERE tc.constraint_type = 'FOREIGN KEY';";
        runSql(columns, false, columnOutput ->
            runSql(fks, false, fkOutput -> {
                DatabaseSchema schema = DatabaseSchema.parsePostgresColumns(
                    new DatabaseSchema(), columnOutput);
                DatabaseSchema.parsePostgresForeignKeys(schema, fkOutput);
                showDiagram(schema);
            }));
    }

    private void showDiagram(DatabaseSchema schema) {
        if (schema == null || schema.isEmpty()) {
            setStatus("No schema to draw");
            return;
        }
        setStatus(schema.tables.size() + " table(s) in the diagram");
        ErDiagramView diagram = new ErDiagramView(activity);
        diagram.setSchema(schema);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(diagram);
        new AlertDialog.Builder(activity)
            .setTitle("ER diagram · " + connection.engine.label)
            .setView(scroll)
            .setNegativeButton("Close", null)
            .show();
    }

    // ----------------------------------------------------------- command plumbing

    private interface OutputCallback {
        void onOutput(String text);
    }

    /** Runs SQL in the background and delivers the raw output on the UI thread. */
    private void runSql(String sql, boolean pretty, OutputCallback callback) {
        executor.execute(() -> {
            String output = execute(sql, pretty);
            activity.runOnUiThread(() -> callback.onOutput(output));
        });
    }

    private String execute(String sql, boolean pretty) {
        StringBuilder out = new StringBuilder();
        try {
            EmbeddedLinuxBackend backend = activity.embeddedBackend;
            if (backend == null) return "Linux environment is not ready";
            String script = script(sql, pretty);
            backend.executeCapture(
                new ExecRequest(Arrays.asList("bash", "-c", script),
                    projectRoot.getAbsolutePath(), false),
                new EmbeddedLinuxBackend.OutputSink() {
                    @Override public void onStdout(byte[] data, int len) {
                        out.append(new String(data, 0, len, StandardCharsets.UTF_8));
                    }
                    @Override public void onStderr(byte[] data, int len) {
                        out.append(new String(data, 0, len, StandardCharsets.UTF_8));
                    }
                    @Override public void onExit(int exitCode) { }
                });
        } catch (Exception e) {
            out.append("Error: ").append(e.getMessage());
        }
        return out.toString();
    }

    private String script(String sql, boolean pretty) {
        String binary = connection.clientBinary();
        StringBuilder script = new StringBuilder();
        script.append("command -v ").append(binary)
            .append(" >/dev/null 2>&1 || { echo '").append(binary)
            .append(" is not installed. Open Packages → Databases.'; exit 127; }; ");
        if (connection.engine == DatabaseConnection.Engine.POSTGRESQL) {
            File pgpass = SqlCommands.writePgpass(connection, projectRoot);
            if (pgpass != null) {
                script.append("PGPASSFILE=").append(q(pgpass.getAbsolutePath())).append(' ');
            }
            script.append("psql -h ").append(q(connection.hostOrDefault()))
                .append(" -p ").append(q(connection.portOrDefault()))
                .append(" -U ").append(q(connection.user))
                .append(" -d ").append(q(connection.database))
                .append(pretty ? " -c " : " -A -F '|' -c ")
                .append(q(sql));
        } else {
            String db = SqlCommands.sqliteDbPath(connection, projectRoot);
            script.append("sqlite3 ");
            if (pretty) script.append("-header -column ");
            else script.append("-separator '|' ");
            script.append(q(db)).append(' ').append(q(sql));
        }
        return script.toString();
    }

    private static String q(String value) {
        return "'" + (value == null ? "" : value.replace("'", "'\\''")) + "'";
    }

    private void setStatus(String text) {
        if (status != null) status.setText(text);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    /** Explorer for the saved connection of the current project. */
    public static void showForProject(MainActivity activity) {
        if (activity.currentProject == null) {
            Toast.makeText(activity, "Open a project first", Toast.LENGTH_SHORT).show();
            return;
        }
        File root = activity.currentProject.getRootDir();
        DatabaseConnection connection = DatabaseStore.load(activity.prefs, root);
        show(activity, connection, root);
    }
}
