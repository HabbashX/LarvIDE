package com.larv.ide.ui.fragment;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.gson.Gson;
import com.larv.ide.R;
import com.larv.ide.infrastructure.completion.CompletionItem;
import com.larv.ide.infrastructure.model.Diagnostic;

import java.util.List;

public class EditorFragment extends Fragment {

    public interface EditorListener {
        void onContentChange(String file, String content);
        void onCursorChange(int line, int column);
        void onCompletionsRequested(String file, int line, int column, String prefix,
                                    String memberOf, String currentContent, int requestId,
                                    CompletionCallback callback);
        String onImportCandidatesRequested(String className);
        void onEditorReady();
        /** Editor-initiated LSP action: definition, references, hover, symbols, rename. */
        void onLspAction(String action);
    }
    public interface CompletionCallback { void onCompletions(List<CompletionItem> completions);}

    private static final Gson GSON = new Gson();

    private WebView webView;
    private EditorListener listener;
    private boolean isReady = false;
    /** Settings applied before the page finished loading — flushed on ready. */
    private String pendingSettingsJs = null;


    public void setListener(EditorListener listener) {
        this.listener = listener;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_editor, container, false);
        webView = view.findViewById(R.id.editorWebView);
        setupWebView();
        setupSymbolBar(view);
        return view;
    }

    /** Phone keyboards lack code symbols — one-tap bar above the editor. */
    private static final String[] SYMBOLS = {
        "Tab", "{", "}", "(", ")", "[", "]", ";", ":", "\"", "'",
        "=", "+", "-", "*", "/", "<", ">", "!", "_", "$", "@", "#", "\\", "|", "&", "?"
    };

    private void setupSymbolBar(View root) {
        android.widget.HorizontalScrollView bar =
            root.findViewById(R.id.editorSymbolBar);
        if (bar == null) return;
        android.widget.LinearLayout row =
            (android.widget.LinearLayout) bar.getChildAt(0);
        if (row == null) return;
        for (String s : SYMBOLS) {
            android.widget.Button b = new android.widget.Button(
                requireContext(), null, 0);
            b.setText(s.equals("Tab") ? "⇥" : s);
            b.setTextSize(14);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            int p = Math.round(10 * getResources().getDisplayMetrics().density);
            b.setPadding(p, p / 2, p, p / 2);
            final String symbol = s;
            b.setOnClickListener(v -> insertSymbol(symbol));
            row.addView(b);
        }
    }

    /**
     * Insert a symbol at the cursor via Monaco executeEdits (undo-safe).
     * "Tab" triggers a real indent. Edits flow back through the normal
     * onContentChange bridge, so save/compile/session all stay consistent.
     */
    public void insertSymbol(String symbol) {
        if (!isReady || webView == null || symbol == null) return;
        final String arg = "Tab".equals(symbol) ? "TAB" : escapeForJs(symbol);
        postJs("window.insertText('" + arg + "');");
    }

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);

        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);

        webView.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                v.requestFocus();
                InputMethodManager imm = (InputMethodManager) requireContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(webView, InputMethodManager.SHOW_FORCED);
                }
            }
            return false;
        });

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                isReady = true;
                view.requestFocus();
                if (pendingSettingsJs != null) {
                    final String pending = pendingSettingsJs;
                    pendingSettingsJs = null;
                    view.post(() -> view.evaluateJavascript(pending, null));
                }
                pushSnippets();
                if (listener != null) {
                    listener.onEditorReady();
                }
            }
        });

        webView.addJavascriptInterface(new EditorBridge(), "LarvIDE");
        webView.loadUrl("file:///android_asset/editor.html");
    }

    public void setContent(String file, String content) {
        if (isReady && webView != null) {
            webView.post(() -> {
                String escaped = escapeForJs(content);
                webView.evaluateJavascript("window.setContent('" + escapeForJs(file) + "', '" + escaped + "');", null);
            });
        }
    }

    public String getContent() {
        if (isReady && webView != null) {
        }
        return "";
    }

    /**
     * Ask Monaco to push debounced edits to the host immediately.
     * Call before Run/compile so OpenFile content is never stale.
     * Delivery is async (JS bridge); allow ~250ms before compiling.
     */
    public void flushContent() {
        if (isReady && webView != null) {
            webView.post(() -> webView.evaluateJavascript("window.flushContent();", null));
        }
    }

    public void showDiagnostics(List<Diagnostic> diagnostics) {
        if (isReady && webView != null) {
            String json = GSON.toJson(diagnostics);
            showDiagnosticsJson(json);
        }
    }

    /**
     * Posts JS to the live editor WebView. The view is captured locally and
     * re-checked inside the runnable: a queued post can outlive the fragment
     * (project switch, activity recreation) and the field becomes null.
     */
    private void postJs(String js) {
        final WebView view = webView;
        if (!isReady || view == null) return;
        view.post(() -> {
            if (view == webView) view.evaluateJavascript(js, null);
        });
    }

    public void showDiagnosticsJson(String json) {
        postJs("window.showDiagnostics(" + json + ");");
    }

    public void clearDiagnostics() {
        postJs("window.clearDiagnostics();");
    }

    public void focus() {
        postJs("window.focus();");
    }

    public void execAction(String action) {
        postJs("window.execAction('" + action + "');");
    }

    /** Move the caret to a 1-based line and scroll it into view. */
    public void revealLine(int line) {
        if (line > 0) postJs("window.revealLine(" + line + ");");
    }

    public void applyEditorSettings(int fontSize, int tabSize, boolean lineNumbers, boolean wordWrap) {
        applyEditorSettings(fontSize, tabSize, lineNumbers, wordWrap,
            false, true, true, "jetbrains");
    }

    public void applyEditorSettings(int fontSize, int tabSize, boolean lineNumbers, boolean wordWrap,
                                    boolean minimap, boolean indentGuides, boolean highlightLine,
                                    String fontFamily) {
        String js = "window.applyEditorSettings({fontSize:" + fontSize
            + ",tabSize:" + tabSize
            + ",lineNumbers:" + lineNumbers
            + ",wordWrap:" + wordWrap
            + ",minimap:" + minimap
            + ",indentGuides:" + indentGuides
            + ",highlightLine:" + highlightLine
            + ",fontFamily:'" + (fontFamily == null ? "jetbrains"
                : fontFamily.replace("'", "")) + "'});";
        if (!isReady || webView == null) {
            // Never silently drop: deliver once the page finishes loading.
            pendingSettingsJs = js;
            return;
        }
        postJs(js);
    }

    public void applyEditorTheme(String themeId) {
        if (themeId == null || themeId.isEmpty()) return;
        final String safe = themeId.replaceAll("[^a-zA-Z0-9\\-]", "");
        postJs("window.setEditorTheme('" + safe + "');");
    }

    public void setCursorPositions(String positionsJson) {
        postJs("window.setCursorPositions(" + positionsJson + ");");
    }

    /** Managed files (larv_config) are view-only in the editor. */
    public void setReadOnly(boolean readOnly) {
        postJs("window.setReadOnly(" + readOnly + ");");
    }

    /** Sends the live-template catalog once the page is ready. */
    private void pushSnippets() {
        if (getContext() == null) return;
        boolean enabled = requireContext()
            .getSharedPreferences("larv_ide", Context.MODE_PRIVATE)
            .getBoolean("snippetsEnabled", true);
        String json = enabled
            ? GSON.toJson(com.larv.ide.infrastructure.editor.SnippetCatalog.all())
            : "[]";
        postJs("window.registerSnippets(" + json + ");");
    }

    @Override
    public void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
    }

    @Override
    public void onPause() {
        if (webView != null) {
            webView.onPause();
        }
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        if (webView != null) {
            webView.onPause();
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) {
                parent.removeView(webView);
            }
            webView.removeAllViews();
            webView.destroy();
            webView = null;
        }
        isReady = false;
        super.onDestroyView();
    }

    @NonNull
    private String escapeForJs(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '\'': sb.append("\\'"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '/':
                    if (i + 1 < s.length() && s.charAt(i + 1) == '<') {
                        sb.append("\\/");
                    } else {
                        sb.append(c);
                    }
                    break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    private class EditorBridge {
        @JavascriptInterface
        public void onContentChange(String file, String content) {
            if (listener != null) {
                listener.onContentChange(file, content);
            }
        }

        @JavascriptInterface
        public void onCursorChange(int line, int column) {
            if (listener != null) {
                listener.onCursorChange(line, column);
            }
        }

        @JavascriptInterface
        public void requestCompletions(String file, int line, int column, final int requestId,
                                       final String prefix, final String memberOf,
                                       final String currentContent) {
            if (listener != null) {
                listener.onCompletionsRequested(file, line, column,
                    prefix == null ? "" : prefix, memberOf == null ? "" : memberOf,
                    currentContent, requestId,
                    completions -> {
                        String json = GSON.toJson(completions);
                        postJs("window.__larvDeliverCompletions(" + requestId + "," + json + ");");
                    });
            }
        }

        @JavascriptInterface
        public String importCandidates(String className) {
            if (listener != null) {
                return listener.onImportCandidatesRequested(className);
            }
            return "[]";
        }

        @JavascriptInterface
        public void onEditorReady() {
            if (listener != null) {
                listener.onEditorReady();
            }
        }

        @JavascriptInterface
        public void onLspAction(String action) {
            if (listener != null) {
                listener.onLspAction(action == null ? "" : action);
            }
        }
    }
}
