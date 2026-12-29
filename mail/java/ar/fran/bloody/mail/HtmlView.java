package ar.fran.bloody.mail;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.MotionEvent;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A message written in HTML, shut in: no scripts, no files, no storage, no cookies and, until the person asks for the
 * images, no network at all. What it links to opens outside, and only when tapped.
 */
@SuppressLint("ViewConstructor")
final class HtmlView extends WebView {
    private static final Pattern WIDTH = Pattern.compile(
            "(?i)(?:\\swidth\\s*=\\s*[\"']?|(?<![-\\w])(?:min-)?width\\s*:\\s*)(\\d{3,4})(?![\\d.]*\\s*%)");
    private static final Pattern COLORED = Pattern.compile("(?i)bgcolor\\s*=|background(-color)?\\s*:|<font[^>]*\\scolor"
            + "|(?<![-\\w])color\\s*:");
    private static final Pattern IMG = Pattern.compile("(?i)<img\\b[^>]*>");
    private static final Pattern DOT_WIDE = Pattern.compile(
            "(?i)(?:\\swidth\\s*=\\s*[\"']?|(?<![-\\w])width\\s*:\\s*)[01](?![\\d.%])");
    private static final Pattern DOT_HIGH = Pattern.compile(
            "(?i)(?:\\sheight\\s*=\\s*[\"']?|(?<![-\\w])height\\s*:\\s*)[01](?![\\d.%])");
    private boolean images;

    /** Without the pictures of one dot, which nobody sees and only tell the sender that the message was opened. */
    static String withoutDots(String html) {
        StringBuilder out = new StringBuilder(html.length());
        int from = 0;
        Matcher m = IMG.matcher(html);
        while (m.find()) {
            String img = m.group();
            if (!DOT_WIDE.matcher(img).find() || !DOT_HIGH.matcher(img).find()) continue;
            out.append(html, from, m.start());
            from = m.end();
        }
        return from == 0 ? html : out.append(html, from, html.length()).toString();
    }

    interface Links {
        void open(String url);

        void show(String url);

        /** The process that draws pages died: this view can no longer be used. */
        void broken();
    }

    HtmlView(Context c, Links links) {
        super(c);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        WebSettings s = getSettings();
        s.setJavaScriptEnabled(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setDomStorageEnabled(false);
        s.setDatabaseEnabled(false);
        s.setSaveFormData(false);
        s.setGeolocationEnabled(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setBlockNetworkLoads(true);
        // It would send addresses of a message to a third party.
        if (Build.VERSION.SDK_INT >= 26) s.setSafeBrowsingEnabled(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        CookieManager.getInstance().setAcceptCookie(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false);
        setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (r.hasGesture()) links.open(r.getUrl().toString());
                return true;
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return allowed(r.getUrl(), r.getRequestHeaders()) ? null
                        : new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
            }

            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                links.broken();
                return true;
            }
        });
        setOnLongClickListener(v -> {
            HitTestResult hit = getHitTestResult();
            if (hit.getType() != HitTestResult.SRC_ANCHOR_TYPE && hit.getType() != HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                return false;
            }
            Message ask = new Handler(Looper.getMainLooper(), m -> {
                String url = m.getData().getString("url");
                if (url != null) links.show(url);
                return true;
            }).obtainMessage();
            requestFocusNodeHref(ask);
            return true;
        });
    }

    /** Only images of the web, and only once they were asked for. */
    private boolean allowed(Uri url, Map<String, String> headers) {
        String scheme = url.getScheme();
        // The message's own pictures are written inside it: nothing is asked of anybody.
        if ("data".equals(scheme)) return true;
        if (!"http".equals(scheme) && !"https".equals(scheme)) return false;
        String accept = headers == null ? null : headers.get("Accept");
        return images && accept != null && accept.startsWith("image/");
    }

    /** A message ready to be drawn. */
    static final class Page {
        private final String html;
        private final int back;
        private final boolean images;

        private Page(String html, int back, boolean images) {
            this.html = html;
            this.back = back;
            this.images = images;
        }
    }

    /**
     * Not for the main thread: the message may be megabytes. {@code html} is the core's cleaned message, with its own
     * pictures already inside it. {@code back}, {@code ink} and {@code link} are the colors of the screen, used only
     * by a message that brings none of its own.
     */
    static Page page(String html, boolean withImages, int screenDp, int ink, int back, int link) {
        if (withImages) html = withoutDots(html);
        boolean colored = COLORED.matcher(html).find();
        int widest = 0;
        // Pictures shrink to fit, and a width far beyond any newsletter's is not a layout: neither sets the page.
        Matcher m = WIDTH.matcher(IMG.matcher(html).replaceAll(""));
        while (m.find()) {
            int w = Integer.parseInt(m.group(1));
            if (w <= 900) widest = Math.max(widest, w);
        }
        // A newsletter laid out wider than the phone is seen whole, smaller, and can be pinched.
        String viewport = widest + 16 > screenDp ? Integer.toString(widest + 16) : "device-width";
        String paper = colored ? "#ffffff" : hex(back), text = colored ? "#1a1918" : hex(ink),
                accent = colored ? "#a3121d" : hex(link);
        String page = "<!DOCTYPE html><meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src "
                + "'unsafe-inline'; img-src data:" + (withImages ? " http: https:" : "") + "\">"
                + "<meta name=\"viewport\" content=\"width=" + viewport + "\">"
                + "<style>html,body{margin:0;padding:0;background:" + paper + "}body{padding:12px;color:" + text
                + ";font-family:sans-serif;font-size:16px;line-height:1.45;word-wrap:break-word}"
                + "img{max-width:100%}" + (withImages ? "img" : "img[src^=data]") + "{height:auto}div,table{max-width:100%!important}a{color:" + accent
                + "}pre{white-space:pre-wrap}"
                + "blockquote{margin:8px 0 8px 2px;padding-left:10px;border-left:2px solid #999}</style>" + html;
        return new Page(page, colored ? 0xFFFFFFFF : back, withImages);
    }

    void show(Page page) {
        images = page.images;
        getSettings().setBlockNetworkLoads(!page.images);
        setBackgroundColor(page.back);
        loadDataWithBaseURL(null, page.html, "text/html", "utf-8", null);
    }

    private static String hex(int color) {
        return String.format("#%06x", color & 0xFFFFFF);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        // Two fingers, or a page enlarged: its own movement, not the screen's scroll.
        if (e.getPointerCount() > 1 || canScrollHorizontally(1) || canScrollHorizontally(-1)) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        return super.onTouchEvent(e);
    }
}
