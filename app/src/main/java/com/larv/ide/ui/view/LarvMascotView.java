package com.larv.ide.ui.view;

import android.content.Context;
import android.graphics.Color;
import android.util.AttributeSet;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * The animated Larv character (the SVG mascot) rendered in a WebView.
 *
 * <p>Self-contained: it loads the SVG from assets, exposes {@link #setLarvState}
 * for thinking/writing/done/error reactions, pauses the SVG animation while
 * hidden and respects the system's reduced-motion setting.
 */
public class LarvMascotView extends WebView {

    private boolean ready;
    private String state = "";

    public LarvMascotView(Context context) {
        this(context, null);
    }

    public LarvMascotView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setBackgroundColor(Color.TRANSPARENT);
        WebSettings settings = getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        setVerticalScrollBarEnabled(false);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setFocusable(false);
        setClickable(false);
        setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                ready = true;
                applyState();
                setAnimationsRunning(getVisibility() == VISIBLE);
            }
        });
        loadDataWithBaseURL(null, buildHtml(), "text/html", "utf-8", null);
    }

    /** Empty string for idle, or thinking/writing/done/error. */
    public void setLarvState(String state) {
        this.state = state == null ? "" : state;
        applyState();
    }

    private void applyState() {
        if (!ready) return;
        evaluateJavascript("setLarvState('" + state + "')", null);
    }

    private void setAnimationsRunning(boolean running) {
        if (!ready) return;
        // The character animates itself with SMIL, so pause that (plus any
        // wrapper reaction) while the view is off-screen: no wasted CPU.
        evaluateJavascript("(function(){var s=document.querySelector('svg');"
            + "if(s&&s.pauseAnimations){" + (running
                ? "s.unpauseAnimations();" : "s.pauseAnimations();") + "}"
            + "document.body.classList." + (running ? "remove" : "add")
            + "('paused');})()", null);
    }

    @Override
    protected void onVisibilityChanged(android.view.View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        setAnimationsRunning(visibility == VISIBLE);
    }

    private String buildHtml() {
        // The character ships with its own SMIL animation (twinkling stars,
        // floating head, blinking eyes). It is embedded byte for byte and never
        // rewritten: the WebView plays it natively.
        String svg = readAsset("larv_agent.svg");
        boolean motion = !Motion.reduced(getContext());
        return "<html><head><meta name=\"viewport\" content=\"width=device-width, "
            + "initial-scale=1\"><style>"
            + "html,body{margin:0;padding:0;background:transparent;height:100%;overflow:hidden}"
            + "body.paused *{animation-play-state:paused!important}"
            + "#larvWrap{width:100%;height:100%;display:flex;align-items:center;"
            + "justify-content:center}"
            + "svg{width:100%!important;height:100%!important}"
            + (motion ? stateCss() : "")
            + "</style></head><body><div id=\"larvWrap\">" + svg + "</div>"
            + "<script>function setLarvState(s){document.getElementById('larvWrap')"
            + ".className=s||'';}</script></body></html>";
    }

    /**
     * Extra reactions layered on the wrapper for agent states. The SVG and its
     * own animation are never touched - only the container moves.
     */
    private static String stateCss() {
        return "@keyframes larvSway{0%,100%{transform:rotate(-2.5deg)}"
            + "50%{transform:rotate(2.5deg)}}"
            + "@keyframes larvBob{0%,100%{transform:translateY(0)}"
            + "50%{transform:translateY(-4px)}}"
            + "@keyframes larvPop{0%{transform:scale(1)}45%{transform:scale(1.1)}"
            + "100%{transform:scale(1)}}"
            + "@keyframes larvShake{0%,100%{transform:translateX(0)}"
            + "25%{transform:translateX(-5px)}75%{transform:translateX(5px)}}"
            + "#larvWrap.thinking{animation:larvSway 2.6s ease-in-out infinite}"
            + "#larvWrap.writing{animation:larvBob .45s ease-in-out infinite}"
            + "#larvWrap.done{animation:larvPop .6s ease-out}"
            + "#larvWrap.error{animation:larvShake .45s ease-in-out 2}";
    }

    private String readAsset(String name) {
        try (InputStream in = getContext().getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
