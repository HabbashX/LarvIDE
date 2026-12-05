package com.larv.ide.ui.adapter;

import android.content.Context;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.larv.ide.R;
import com.larv.ide.infrastructure.agent.AgentMessage;
import com.larv.ide.infrastructure.agent.AgentTools;
import com.larv.ide.ui.view.CodeHighlighter;
import com.larv.ide.ui.view.Motion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Renders the agent conversation: user bubbles, streamed assistant text with
 * highlighted code blocks, tool cards (with undo for file writes and live
 * output for commands), the thinking indicator and errors.
 */
public final class AgentChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface Listener {
        void onUndoRequested(AgentMessage.ToolCall call, String resultJson);

        void onCopyRequested(CharSequence text);
    }

    private static final int TYPE_USER = 0;
    private static final int TYPE_ASSISTANT = 1;
    private static final int TYPE_TOOL = 2;
    private static final int TYPE_THINKING = 3;
    private static final int TYPE_ERROR = 4;
    private static final int TYPE_LIVE = 5;

    private static final int MAX_CODE_LINES = 22;
    private static final int MAX_TOOL_LINES = 10;

    private static final class Row {
        int type;
        AgentMessage message;
        AgentMessage.ToolCall call;
        String toolResult;
        boolean toolError;
        String liveText;
        List<AgentMessage.ToolCall> liveCalls;
        String status;
        String error;
    }

    private final Context context;
    private final Listener listener;
    private final LayoutInflater inflater;

    private final List<Row> rows = new ArrayList<>();
    private final Set<String> expanded = new HashSet<>();
    private final Set<String> undone = new HashSet<>();
    private final Set<String> animatedEntrance = new HashSet<>();
    private final Set<String> animatedResult = new HashSet<>();
    private final Map<String, StringBuilder> liveOutput = new HashMap<>();
    private final Map<String, Long> lastLiveNotify = new HashMap<>();

    private List<AgentMessage> messages = new ArrayList<>();
    private boolean running;
    private String status = "Thinking";
    private String error;
    private String liveText = "";
    private final List<AgentMessage.ToolCall> liveCalls = new ArrayList<>();

    public AgentChatAdapter(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
        this.inflater = LayoutInflater.from(context);
        setHasStableIds(false);
    }

    /* --------------------------------------------------------------------- */
    /* Data                                                                  */
    /* --------------------------------------------------------------------- */

    public void submit(List<AgentMessage> messages, boolean running, String status,
                       String error) {
        this.messages = messages != null ? messages : new ArrayList<>();
        this.running = running;
        this.status = status;
        this.error = error;
        rebuild();
    }

    public void setStatus(String status) {
        this.status = status;
        int index = indexOfType(TYPE_THINKING);
        if (index >= 0) notifyItemChanged(index);
    }

    public void setLiveText(String text) {
        this.liveText = text == null ? "" : text;
        updateLiveRow();
    }

    public void setLiveCalls(List<AgentMessage.ToolCall> calls) {
        liveCalls.clear();
        if (calls != null) liveCalls.addAll(calls);
        updateLiveRow();
    }

    public void clearLive() {
        liveText = "";
        liveCalls.clear();
        rebuild();
    }

    /** Live command output for a tool card that is still running. */
    public void onLiveOutput(String callId, String chunk) {
        if (callId == null || chunk == null) return;
        StringBuilder sb = liveOutput.get(callId);
        if (sb == null) {
            sb = new StringBuilder();
            liveOutput.put(callId, sb);
        }
        if (sb.length() > 20_000) return;
        sb.append(chunk);
        long now = SystemClock.uptimeMillis();
        Long last = lastLiveNotify.get(callId);
        if (last != null && now - last < 120) return;
        lastLiveNotify.put(callId, now);
        int index = indexOfTool(callId);
        if (index >= 0) notifyItemChanged(index);
    }

    public void markUndone(String callId) {
        undone.add(callId);
        int index = indexOfTool(callId);
        if (index >= 0) notifyItemChanged(index);
    }

    private void updateLiveRow() {
        int index = indexOfType(TYPE_LIVE);
        if (index >= 0) {
            notifyItemChanged(index);
        } else if (!liveText.isEmpty() || !liveCalls.isEmpty()) {
            rebuild();
        }
    }

    private int indexOfType(int type) {
        for (int i = rows.size() - 1; i >= 0; i--) {
            if (rows.get(i).type == type) return i;
        }
        return -1;
    }

    private int indexOfTool(String callId) {
        for (int i = rows.size() - 1; i >= 0; i--) {
            Row r = rows.get(i);
            if (r.type == TYPE_TOOL && r.call != null && callId.equals(r.call.id)) return i;
        }
        return -1;
    }

    private void rebuild() {
        rows.clear();
        Map<String, AgentMessage> results = new HashMap<>();
        for (AgentMessage m : messages) {
            if (m.isTool() && m.toolCallId != null) results.put(m.toolCallId, m);
        }
        for (AgentMessage m : messages) {
            if (m.isUser()) {
                Row r = new Row();
                r.type = TYPE_USER;
                r.message = m;
                rows.add(r);
            } else if (m.isAssistant()) {
                if (m.content != null && !m.content.isEmpty()) {
                    Row r = new Row();
                    r.type = TYPE_ASSISTANT;
                    r.message = m;
                    rows.add(r);
                }
                if (m.hasToolCalls()) {
                    for (AgentMessage.ToolCall call : m.toolCalls) {
                        Row r = new Row();
                        r.type = TYPE_TOOL;
                        r.call = call;
                        AgentMessage result = results.get(call.id);
                        if (result != null) {
                            r.toolResult = result.content;
                            r.toolError = result.toolError;
                        }
                        rows.add(r);
                    }
                }
            }
        }
        if (running) {
            if (!liveText.isEmpty() || !liveCalls.isEmpty()) {
                Row r = new Row();
                r.type = TYPE_LIVE;
                r.liveText = liveText;
                r.liveCalls = new ArrayList<>(liveCalls);
                rows.add(r);
            } else {
                Row r = new Row();
                r.type = TYPE_THINKING;
                r.status = status;
                rows.add(r);
            }
        }
        if (error != null) {
            Row r = new Row();
            r.type = TYPE_ERROR;
            r.error = error;
            rows.add(r);
        }
        notifyDataSetChanged();
    }

    /* --------------------------------------------------------------------- */
    /* Recycler plumbing                                                     */
    /* --------------------------------------------------------------------- */

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).type;
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        switch (viewType) {
            case TYPE_USER:
                return new UserHolder(inflater.inflate(R.layout.item_agent_user, parent, false));
            case TYPE_ASSISTANT:
            case TYPE_LIVE:
                return new ContainerHolder(
                    inflater.inflate(R.layout.item_agent_assistant, parent, false));
            case TYPE_TOOL:
                return new ToolHolder(inflater.inflate(R.layout.item_agent_tool, parent, false));
            case TYPE_THINKING:
                return new ThinkingHolder(
                    inflater.inflate(R.layout.item_agent_thinking, parent, false));
            default:
                return new ErrorHolder(
                    inflater.inflate(R.layout.item_agent_error, parent, false));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Row row = rows.get(position);
        if (holder instanceof UserHolder) {
            ((UserHolder) holder).text.setText(row.message.displayText());
        } else if (holder instanceof ThinkingHolder) {
            ThinkingHolder h = (ThinkingHolder) holder;
            String newText = row.status == null || row.status.isEmpty()
                ? "Thinking" : row.status;
            crossfade(h.text, newText);
            h.avatar.setAgentState(com.larv.ide.ui.view.AgentAvatarView.STATE_THINKING);
        } else if (holder instanceof ErrorHolder) {
            ((ErrorHolder) holder).text.setText(row.error);
        } else if (holder instanceof ToolHolder) {
            bindTool((ToolHolder) holder, row);
        } else if (holder instanceof ContainerHolder) {
            ContainerHolder h = (ContainerHolder) holder;
            h.container.removeAllViews();
            if (row.type == TYPE_LIVE) {
                renderMarkdown(h.container, row.liveText, true);
                if (row.liveCalls != null) {
                    for (AgentMessage.ToolCall call : row.liveCalls) {
                        addLiveChip(h.container, call);
                    }
                }
            } else {
                renderMarkdown(h.container, row.message.content, false);
            }
        }
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        super.onViewRecycled(holder);
        holder.itemView.animate().cancel();
        holder.itemView.setAlpha(1f);
        holder.itemView.setTranslationX(0f);
        holder.itemView.setTranslationY(0f);
        if (holder instanceof ThinkingHolder) {
            ThinkingHolder h = (ThinkingHolder) holder;
            h.text.animate().cancel();
            h.text.setAlpha(1f);
            h.avatar.setAgentState(com.larv.ide.ui.view.AgentAvatarView.STATE_IDLE);
        } else if (holder instanceof ToolHolder) {
            ((ToolHolder) holder).status.animate().cancel();
        }
    }

    /* --------------------------------------------------------------------- */
    /* Tool cards                                                            */
    /* --------------------------------------------------------------------- */

    private void bindTool(ToolHolder h, Row row) {
        AgentMessage.ToolCall call = row.call;
        JsonObject args = parseObject(call.arguments);
        boolean isRunning = row.toolResult == null;
        boolean failed = row.toolError;

        h.itemView.animate().cancel();
        h.itemView.setAlpha(1f);
        h.itemView.setTranslationX(0f);
        h.itemView.setTranslationY(0f);
        h.status.animate().cancel();
        h.status.setScaleX(1f);
        h.status.setScaleY(1f);
        h.spinner.setVisibility(isRunning ? View.VISIBLE : View.GONE);

        h.title.setText(toolTitle(call.name, args));
        h.icon.setText(toolIcon(call.name));
        h.status.setText(isRunning ? "" : failed ? "failed" : "done");
        h.status.setTextColor(ContextCompat.getColor(context,
            failed ? R.color.error : R.color.success));

        h.body.removeAllViews();
        h.actions.removeAllViews();

        if (AgentTools.WRITE_FILE.equals(call.name)) {
            String path = optString(args, "path");
            String content = optString(args, "content");
            int max = expanded.contains(call.id) ? Integer.MAX_VALUE : MAX_CODE_LINES;
            addCodeBlock(h.body, content, languageFor(path), false, max, call.id);
            if (!undone.contains(call.id) && canUndo(row.toolResult)) {
                h.actions.addView(action("Undo", () ->
                    listener.onUndoRequested(call, row.toolResult)));
            } else if (undone.contains(call.id)) {
                TextView done = action("Undone", null);
                done.setTextColor(ContextCompat.getColor(context, R.color.text_disabled));
                h.actions.addView(done);
            }
            h.actions.addView(action("Copy", () ->
                listener.onCopyRequested(content)));
        } else if (AgentTools.RUN_COMMAND.equals(call.name)) {
            String command = optString(args, "command");
            String text;
            if (row.toolResult != null) {
                // The formatted result already starts with "$ <command>".
                text = row.toolResult;
            } else {
                StringBuilder live = liveOutput.get(call.id);
                text = "$ " + command + "\n" + (live == null ? "" : live.toString());
            }
            addTerminalBlock(h.body, text);
            if (row.toolResult != null) {
                h.actions.addView(action("Copy output", () ->
                    listener.onCopyRequested(row.toolResult)));
            }
        } else {
            String result = row.toolResult;
            if (result == null) {
                h.body.addView(note("Waiting for output…"));
            } else {
                int max = expanded.contains(call.id) ? Integer.MAX_VALUE : MAX_TOOL_LINES;
                addPlainBlock(h.body, result, max, call.id);
                h.actions.addView(action("Copy", () ->
                    listener.onCopyRequested(result)));
            }
        }
        animateToolCard(h, row, isRunning, failed);
    }

    /** Entrance slide, result pop / error shake for a tool card. */
    private void animateToolCard(ToolHolder h, Row row, boolean running, boolean failed) {
        if (Motion.reduced(context)) return;
        String id = row.call.id == null ? "" : row.call.id;
        if (animatedEntrance.add(id)) {
            h.itemView.setAlpha(0f);
            h.itemView.setTranslationY(dp(6));
            h.itemView.animate().alpha(1f).translationY(0f).setDuration(180).start();
        }
        if (!running && animatedResult.add(id)) {
            if (failed) {
                android.animation.ObjectAnimator shake =
                    android.animation.ObjectAnimator.ofFloat(h.itemView, "translationX",
                        0f, -dp(5), dp(5), -dp(3), dp(3), 0f);
                shake.setDuration(340);
                shake.start();
            } else {
                h.status.setScaleX(0.5f);
                h.status.setScaleY(0.5f);
                h.status.animate().scaleX(1.15f).scaleY(1.15f).setDuration(160)
                    .withEndAction(() -> h.status.animate()
                        .scaleX(1f).scaleY(1f).setDuration(120).start())
                    .start();
            }
        }
    }

    private void crossfade(TextView view, String text) {
        if (text.contentEquals(view.getText())) return;
        view.animate().cancel();
        if (Motion.reduced(context) || view.getText().length() == 0) {
            view.setText(text);
            view.setAlpha(1f);
            return;
        }
        final String target = text;
        view.animate().alpha(0f).setDuration(90).withEndAction(() -> {
            if (view.getParent() == null) return;
            view.setText(target);
            view.animate().alpha(1f).setDuration(160).start();
        }).start();
    }

    private boolean canUndo(String resultJson) {
        if (resultJson == null) return false;
        JsonObject o = parseObject(resultJson);
        return o.has("undoId") || (o.has("created") && o.get("created").getAsBoolean());
    }

    private String toolTitle(String name, JsonObject args) {
        String path = optString(args, "path");
        String query = optString(args, "query");
        String command = optString(args, "command");
        switch (name == null ? "" : name) {
            case AgentTools.READ_FILE:
                return "Read " + (path.isEmpty() ? "file" : path);
            case AgentTools.WRITE_FILE:
                return "Edit " + (path.isEmpty() ? "file" : path);
            case AgentTools.LIST_FILES:
                return "List " + (path.isEmpty() ? "project" : path);
            case AgentTools.SEARCH_TEXT:
                return "Search \"" + query + "\"";
            case AgentTools.RUN_COMMAND:
                return "Run " + abbreviate(command, 40);
            default:
                return name == null ? "Tool" : name;
        }
    }

    private static String toolIcon(String name) {
        if (name == null) return "\u25B8";
        switch (name) {
            case AgentTools.WRITE_FILE:
                return "\u270E";
            case AgentTools.SEARCH_TEXT:
                return "\u2315";
            case AgentTools.LIST_FILES:
                return "\u2630";
            case AgentTools.RUN_COMMAND:
                return "\u25B8";
            default:
                return "\u25B8";
        }
    }

    private void addLiveChip(LinearLayout container, AgentMessage.ToolCall call) {
        TextView chip = new TextView(context);
        chip.setText("\u2699 " + call.name + "…");
        chip.setTextSize(10);
        chip.setTextColor(ContextCompat.getColor(context, R.color.agent_accent));
        chip.setPadding(dp(2), dp(2), dp(2), dp(2));
        container.addView(chip);
    }

    /* --------------------------------------------------------------------- */
    /* Markdown-ish rendering                                                */
    /* --------------------------------------------------------------------- */

    private void renderMarkdown(LinearLayout container, String text, boolean streaming) {
        if (text == null) text = "";
        int i = 0;
        while (i < text.length()) {
            int fence = text.indexOf("```", i);
            String prose = fence < 0 ? text.substring(i) : text.substring(i, fence);
            if (!prose.trim().isEmpty()) addProse(container, prose);
            if (fence < 0) break;
            int lineEnd = text.indexOf('\n', fence);
            String lang = lineEnd < 0 ? "" : text.substring(fence + 3, lineEnd).trim();
            int codeStart = lineEnd < 0 ? fence + 3 : lineEnd + 1;
            int close = text.indexOf("```", codeStart);
            boolean open = close < 0;
            String code = open ? text.substring(codeStart) : text.substring(codeStart, close);
            addCodeBlock(container, code, lang, streaming && open,
                Integer.MAX_VALUE, null);
            if (open) break;
            i = close + 3;
        }
    }

    private void addProse(LinearLayout container, String text) {
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return;
        TextView tv = new TextView(context);
        tv.setTextSize(13);
        tv.setTextColor(ContextCompat.getColor(context, R.color.text_primary));
        tv.setLineSpacing(0, 1.1f);
        tv.setText(inlineMarkdown(trimmed));
        tv.setTextIsSelectable(true);
        tv.setPadding(0, dp(3), 0, dp(3));
        container.addView(tv);
    }

    /** Minimal inline markdown: **bold** and `code` (markers are removed). */
    private CharSequence inlineMarkdown(String s) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int i = 0;
        while (i < s.length()) {
            if (s.startsWith("**", i)) {
                int end = s.indexOf("**", i + 2);
                if (end > i) {
                    int start = sb.length();
                    sb.append(s, i + 2, end);
                    sb.setSpan(new StyleSpan(Typeface.BOLD), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }
            if (s.charAt(i) == '`') {
                int end = s.indexOf('`', i + 1);
                if (end > i) {
                    int start = sb.length();
                    sb.append(s, i + 1, end);
                    sb.setSpan(new TypefaceSpan("monospace"), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(ContextCompat.getColor(
                        context, R.color.accent_type)), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }
            sb.append(s.charAt(i));
            i++;
        }
        return sb;
    }

    private void addCodeBlock(LinearLayout container, String code, String language,
                              boolean streaming, int maxLines, String expandKey) {
        if (code == null) code = "";
        if (code.isEmpty() && !streaming) return;
        String shown = code;
        boolean truncated = false;
        int totalLines = countLines(code);
        if (maxLines < Integer.MAX_VALUE && totalLines > maxLines) {
            int index = 0;
            for (int k = 0; k < maxLines; k++) {
                int nl = shown.indexOf('\n', index);
                if (nl < 0) {
                    index = shown.length();
                    break;
                }
                index = nl + 1;
            }
            shown = code.substring(0, index);
            truncated = true;
        }
        if (streaming) {
            // Blink the block cursor as the text updates: cheap, no timer.
            boolean cursorOn = (SystemClock.uptimeMillis() / 450) % 2 == 0;
            shown = shown + (cursorOn ? "\u258D" : " ");
        }
        if (language != null && !language.isEmpty()) {
            TextView tag = new TextView(context);
            tag.setText(language);
            tag.setTextSize(9);
            tag.setTextColor(ContextCompat.getColor(context, R.color.text_disabled));
            tag.setPadding(0, dp(4), 0, dp(2));
            container.addView(tag);
        }

        TextView codeView = new TextView(context);
        codeView.setTypeface(Typeface.MONOSPACE);
        codeView.setTextSize(11.5f);
        codeView.setTextColor(ContextCompat.getColor(context, R.color.text_primary));
        codeView.setBackgroundResource(R.drawable.bg_agent_code);
        codeView.setPadding(dp(8), dp(6), dp(8), dp(6));
        codeView.setTextIsSelectable(true);
        codeView.setText(highlightStreaming(shown, language, streaming));

        HorizontalScrollView h = new HorizontalScrollView(context);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(codeView);
        container.addView(h);

        if (truncated && expandKey != null) {
            TextView more = new TextView(context);
            more.setText("… " + (totalLines - maxLines) + " more lines · Show all");
            more.setTextSize(10);
            more.setTextColor(ContextCompat.getColor(context, R.color.agent_accent));
            more.setPadding(0, dp(2), 0, dp(2));
            more.setOnClickListener(v -> {
                expanded.add(expandKey);
                int index = indexOfTool(expandKey);
                if (index >= 0) notifyItemChanged(index);
            });
            container.addView(more);
        }
    }

    /**
     * Highlights code; while streaming, the newest (last) line is kept dim so
     * it reads as "still being written" next to the blinking cursor.
     */
    private CharSequence highlightStreaming(String code, String language, boolean streaming) {
        if (!streaming) return CodeHighlighter.highlight(context, code, language);
        int lastNl = code.lastIndexOf('\n');
        if (lastNl <= 0 || lastNl >= code.length() - 1) {
            return CodeHighlighter.highlight(context, code, language);
        }
        CharSequence head = CodeHighlighter.highlight(
            context, code.substring(0, lastNl + 1), language);
        SpannableString tail = new SpannableString(code.substring(lastNl + 1));
        tail.setSpan(new ForegroundColorSpan(
                ContextCompat.getColor(context, R.color.text_secondary)),
            0, tail.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        SpannableStringBuilder sb = new SpannableStringBuilder(head);
        sb.append(tail);
        return sb;
    }

    private void addPlainBlock(LinearLayout container, String text, int maxLines,
                               String expandKey) {
        if (text == null) return;
        String shown = text;
        boolean truncated = false;
        int totalLines = countLines(text);
        if (maxLines < Integer.MAX_VALUE && totalLines > maxLines) {
            int index = 0;
            for (int k = 0; k < maxLines; k++) {
                int nl = shown.indexOf('\n', index);
                if (nl < 0) {
                    index = shown.length();
                    break;
                }
                index = nl + 1;
            }
            shown = text.substring(0, index);
            truncated = true;
        }
        TextView tv = note(shown);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(10.5f);
        container.addView(tv);
        if (truncated) {
            TextView more = new TextView(context);
            more.setText("… " + (totalLines - maxLines) + " more lines · Show all");
            more.setTextSize(10);
            more.setTextColor(ContextCompat.getColor(context, R.color.agent_accent));
            more.setOnClickListener(v -> {
                expanded.add(expandKey);
                int index = indexOfTool(expandKey);
                if (index >= 0) notifyItemChanged(index);
            });
            container.addView(more);
        }
    }

    private void addTerminalBlock(LinearLayout container, String text) {
        TextView tv = new TextView(context);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(10.5f);
        tv.setTextColor(ContextCompat.getColor(context, R.color.text_secondary));
        tv.setBackgroundResource(R.drawable.bg_agent_code);
        tv.setPadding(dp(8), dp(6), dp(8), dp(6));
        tv.setText(text);
        tv.setTextIsSelectable(true);
        container.addView(tv);
    }

    private TextView note(String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextColor(ContextCompat.getColor(context, R.color.text_secondary));
        tv.setTypeface(Typeface.MONOSPACE);
        return tv;
    }

    private TextView action(String label, Runnable onClick) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(11);
        tv.setTextColor(ContextCompat.getColor(context,
            onClick == null ? R.color.text_disabled : R.color.agent_accent));
        tv.setPadding(dp(8), dp(6), dp(0), dp(2));
        if (onClick != null) tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private static int countLines(String s) {
        if (s == null || s.isEmpty()) return 0;
        int count = 1;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\n') count++;
        }
        return count;
    }

    private static String abbreviate(String s, int max) {
        if (s == null) return "";
        s = s.trim().replaceAll("\\s+", " ");
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    private static JsonObject parseObject(String json) {
        try {
            return JsonParser.parseString(json == null || json.isEmpty() ? "{}" : json)
                .getAsJsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    private static String optString(JsonObject o, String key) {
        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    /** Maps a file name to a fence language for the highlighter. */
    public static String languageFor(String path) {
        if (path == null) return "";
        String p = path.toLowerCase(Locale.ROOT);
        int dot = p.lastIndexOf('.');
        String ext = dot < 0 ? "" : p.substring(dot + 1);
        switch (ext) {
            case "java": return "java";
            case "kt": case "kts": return "kotlin";
            case "js": case "mjs": case "cjs": return "javascript";
            case "ts": return "typescript";
            case "tsx": case "jsx": return "javascript";
            case "py": return "python";
            case "go": return "go";
            case "rs": return "rust";
            case "c": case "h": return "c";
            case "cpp": case "cc": case "hpp": return "cpp";
            case "sh": case "bash": return "bash";
            case "json": return "json";
            case "xml": case "html": return "xml";
            case "md": return "markdown";
            case "gradle": return "groovy";
            case "toml": return "toml";
            case "yml": case "yaml": return "yaml";
            case "sql": return "sql";
            case "php": return "php";
            case "rb": return "ruby";
            default: return "";
        }
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /* --------------------------------------------------------------------- */
    /* View holders                                                          */
    /* --------------------------------------------------------------------- */

    static final class UserHolder extends RecyclerView.ViewHolder {
        final TextView text;

        UserHolder(View itemView) {
            super(itemView);
            text = itemView.findViewById(R.id.messageText);
        }
    }

    static final class ContainerHolder extends RecyclerView.ViewHolder {
        final LinearLayout container;

        ContainerHolder(View itemView) {
            super(itemView);
            container = itemView.findViewById(R.id.contentContainer);
        }
    }

    static final class ThinkingHolder extends RecyclerView.ViewHolder {
        final TextView text;
        final com.larv.ide.ui.view.AgentAvatarView avatar;

        ThinkingHolder(View itemView) {
            super(itemView);
            text = itemView.findViewById(R.id.thinkingText);
            avatar = itemView.findViewById(R.id.thinkingAvatar);
        }
    }

    static final class ErrorHolder extends RecyclerView.ViewHolder {
        final TextView text;

        ErrorHolder(View itemView) {
            super(itemView);
            text = itemView.findViewById(R.id.errorText);
        }
    }

    final class ToolHolder extends RecyclerView.ViewHolder {
        final TextView icon;
        final TextView title;
        final TextView status;
        final ProgressBar spinner;
        final LinearLayout body;
        final LinearLayout actions;

        ToolHolder(View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.toolIcon);
            title = itemView.findViewById(R.id.toolTitle);
            status = itemView.findViewById(R.id.toolStatus);
            spinner = itemView.findViewById(R.id.toolSpinner);
            body = itemView.findViewById(R.id.toolBody);
            actions = itemView.findViewById(R.id.toolActions);
        }
    }
}
