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
        // The character is driven by CSS keyframes, so pause those (SMIL pause
        // would have no effect). Off-screen WebViews stop burning CPU.
        evaluateJavascript("document.body.classList."
            + (running ? "remove" : "add") + "('paused')", null);
    }

    @Override
    protected void onVisibilityChanged(android.view.View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        setAnimationsRunning(visibility == VISIBLE);
    }

    private String buildHtml() {
        String svg = readAsset("larv_agent.svg");
        // Drive the character with CSS instead of SMIL: WebView support for
        // <animate> varies and when it is off the eye overlays stay opaque,
        // hiding the eyes entirely. Removing the SMIL nodes and the overlay
        // rects leaves a clean static character that CSS animates everywhere.
        svg = svg.replaceAll("<animate[^>]*/>", "")
            .replaceAll("<animateTransform[^>]*/>", "")
            .replaceAll("<rect fill=\"#8B5CF6\"[\\s\\S]*?</rect>", "");
        boolean motion = !Motion.reduced(getContext());
        return "<html><head><meta name=\"viewport\" content=\"width=device-width, "
            + "initial-scale=1\"><style>"
            + "html,body{margin:0;padding:0;background:transparent;height:100%;overflow:hidden}"
            + "body{background:radial-gradient(circle at 50% 56%,"
            + "rgba(139,92,246,.22),rgba(139,92,246,.06) 42%,transparent 68%)}"
            + "body.paused *{animation-play-state:paused!important}"
            + "#larvWrap{position:relative;width:100%;height:100%;display:flex;"
            + "align-items:center;justify-content:center}"
            + "#larvGlow{position:absolute;left:10%;top:10%;width:80%;height:80%;"
            + "border-radius:50%;background:radial-gradient(circle,"
            + "rgba(139,92,246,.38),rgba(139,92,246,.10) 45%,transparent 70%)}"
            + "svg{position:relative;width:100%!important;height:100%!important;"
            + "transform-origin:50% 60%;"
            + "filter:drop-shadow(0 0 6px rgba(139,92,246,.45))}"
            + (motion ? motionCss() : "")
            + "#larvWrap.thinking{animation:larvSway 2.6s ease-in-out infinite}"
            + "#larvWrap.writing{animation:larvBob .45s ease-in-out infinite}"
            + "#larvWrap.done{animation:larvPop .6s ease-out}"
            + "#larvWrap.error{animation:larvShake .45s ease-in-out 2}"
            + "@keyframes larvSway{0%,100%{transform:rotate(-4deg)}50%{transform:rotate(4deg)}}"
            + "@keyframes larvBob{0%,100%{transform:translateY(0)}50%{transform:translateY(-5px)}}"
            + "@keyframes larvPop{0%{transform:scale(1)}45%{transform:scale(1.12)}"
            + "100%{transform:scale(1)}}"
            + "@keyframes larvShake{0%,100%{transform:translateX(0)}"
            + "25%{transform:translateX(-5px)}75%{transform:translateX(5px)}}"
            + "</style></head><body><div id=\"larvWrap\"><div id=\"larvGlow\"></div>"
            + svg + "</div>"
            + "<script>function setLarvState(s){document.getElementById('larvWrap')"
            + ".className=s||'';}</script></body></html>";
    }

    /**
     * Idle life for the character, pure CSS: breathing body, pulsing glow,
     * twinkling stars with staggered timing, floating head and blinking eyes.
     * State classes speed it up (thinking/writing) or flash it (done/error).
     */
    private static String motionCss() {
        StringBuilder css = new StringBuilder();
        css.append("@keyframes larvSpark{0%,100%{opacity:.12}50%{opacity:1}}")
            .append("@keyframes larvFloat{0%,100%{transform:translateY(0)}")
            .append("50%{transform:translateY(-1.6px)}}")
            .append("@keyframes larvBlink{0%,74%,88%,100%{opacity:1}80%{opacity:0}}")
            .append("@keyframes larvBreath{0%,100%{transform:scale(1)}")
            .append("50%{transform:scale(1.025)}}")
            .append("@keyframes larvGlow{0%,100%{opacity:.45;transform:scale(.94)}")
            .append("50%{opacity:.9;transform:scale(1.05)}}")
            .append("@keyframes larvBurst{0%{opacity:.9;transform:scale(.7)}")
            .append("100%{opacity:0;transform:scale(1.35)}}")
            .append("@keyframes larvErrorGlow{0%,100%{opacity:.3}")
            .append("50%{opacity:.9;background:radial-gradient(circle,")
            .append("rgba(244,67,84,.45),transparent 70%)}}")
            .append("svg{animation:larvBreath 4.8s ease-in-out infinite}")
            .append("#larvGlow{animation:larvGlow 3.4s ease-in-out infinite}")
            .append("svg>g:first-of-type>path{animation:larvSpark 2.6s ease-in-out infinite}")
            .append("svg>g:nth-of-type(2){animation:larvFloat 1.6s ease-in-out infinite}")
            .append("svg>g:nth-of-type(2)>rect{animation:larvBlink 3.2s linear infinite}");
        String[] sparkDurations = {"2.4s", "3.1s", "2.0s", "2.7s", "2.5s", "3.4s", "2.2s"};
        String[] sparkDelays = {"0s", ".8s", "1.5s", ".4s", "1.9s", "1.1s", "2.4s"};
        for (int i = 1; i <= sparkDurations.length; i++) {
            css.append("svg>g:first-of-type>path:nth-child(").append(i)
                .append("){animation-duration:").append(sparkDurations[i - 1])
                .append(";animation-delay:").append(sparkDelays[i - 1]).append('}');
        }
        // State reactions layered over the idle motion.
        css.append("#larvWrap.thinking svg{animation-duration:1.7s}")
            .append("#larvWrap.thinking svg>g:first-of-type>path")
            .append("{animation-duration:1.1s!important;animation-delay:0s!important}")
            .append("#larvWrap.thinking #larvGlow{animation-duration:1.4s}")
            .append("#larvWrap.writing svg{animation-duration:.9s}")
            .append("#larvWrap.writing svg>g:nth-of-type(2){animation-duration:.45s}")
            .append("#larvWrap.writing #larvGlow{animation-duration:1s}")
            .append("#larvWrap.done #larvGlow{animation:larvBurst .8s ease-out}")
            .append("#larvWrap.error #larvGlow{animation:larvErrorGlow .5s ease-in-out 3}");
        return css.toString();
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
