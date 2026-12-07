package com.flottest.com;

import android.annotation.SuppressLint;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Environment;
import android.os.Message;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.net.URLEncoder;
import android.content.ClipData;
import android.content.ClipboardManager;
import java.util.Locale;

/** One floating browser window: draggable, resizable, minimizable overlay hosting a full WebView. */
public class FloatingWindow {

    private final FloatingService service;
    private final WindowManager wm;
    private final WindowManager.LayoutParams lp;
    private final View root;
    private final View contentArea;
    private final View grip;
    private final View titleBar;
    private WebView web; // active tab's WebView
    private static final int MAX_TABS = 10;
    private final java.util.ArrayList<Tab> tabs = new java.util.ArrayList<>();
    private Tab activeTab;
    private FrameLayout webContainer;
    private LinearLayout tabStrip;
    private HorizontalScrollView tabScroll;
    private View.OnTouchListener activateListener;
    private final float density;

    /** One browser tab: its own WebView plus the UI state restored when it becomes active. */
    private static class Tab {
        WebView web;
        String title = "";
        String url = "";
        Bitmap icon;
        int progress = 100;
        boolean desktop = false;
    }
    private final EditText address;
    private final TextView titleView;
    private final ImageView favicon;
    private final ProgressBar progress;

    private boolean collapsed = false;
    private boolean maximized = false;
    private boolean desktopMode = false;
    private int expandedHeight;
    private int savedBX, savedBY, savedBW, savedBH;
    private static int spawnIndex = 0;

    // Fullscreen video state
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private int savedX, savedY, savedW, savedH;

    // Per-session per-origin consent memory
    private static final java.util.Set<String> geoAllowed = new java.util.HashSet<>();
    private static final java.util.Set<String> geoDenied = new java.util.HashSet<>();
    private final View windowBody;

    private final int minW;
    private final int minH;
    private final int narrowLimit;
    private final int screenW;
    private final int screenH;

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
    FloatingWindow(FloatingService service, String initialUrl, boolean loadInitial) {
        this.service = service;
        wm = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);

        Resources res = Resources.getSystem();
        screenW = res.getDisplayMetrics().widthPixels;
        screenH = res.getDisplayMetrics().heightPixels;
        density = res.getDisplayMetrics().density;
        minW = (int) (150 * density);
        minH = (int) (150 * density);
        narrowLimit = (int) (240 * density);

        root = LayoutInflater.from(service).inflate(R.layout.floating_window, null, false);
        windowBody = root.findViewById(R.id.windowBody);
        contentArea = root.findViewById(R.id.contentArea);
        grip = root.findViewById(R.id.grip);
        address = root.findViewById(R.id.address);
        titleView = root.findViewById(R.id.winTitle);
        favicon = root.findViewById(R.id.favicon);
        progress = root.findViewById(R.id.progress);
        titleBar = root.findViewById(R.id.titleBar);
        ImageButton btnMin = root.findViewById(R.id.btnMin);
        ImageButton btnMax = root.findViewById(R.id.btnMax);
        ImageButton btnClose = root.findViewById(R.id.btnClose);
        ImageButton btnGo = root.findViewById(R.id.btnGo);
        webContainer = root.findViewById(R.id.webContainer);
        tabStrip = root.findViewById(R.id.tabStrip);
        tabScroll = root.findViewById(R.id.tabScroll);
        root.findViewById(R.id.btnNewTab).setOnClickListener(v -> openNewTab(FloatingService.HOME_URL));

        lp = new WindowManager.LayoutParams(
                WindowGeometry.START_W_FRAC > 0 ? Math.round(screenW * WindowGeometry.START_W_FRAC) : 0,
                Math.round(screenH * WindowGeometry.START_H_FRAC),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        // First window: size and place the owner chose (from his screenshot). Each later one steps right and
        // down, wrapping back to the first spot so it never leaves the screen. Moving/resizing is unchanged.
        int[] pos = WindowGeometry.spawn(service.windows.size(), screenW, screenH, lp.width, lp.height,
                (int) (28 * density));
        lp.x = pos[0];
        lp.y = pos[1];
        expandedHeight = lp.height;


        ImageButton btnMenu = root.findViewById(R.id.btnMenu);
        btnMenu.setOnClickListener(v -> showWindowMenu(v));
        btnClose.setOnClickListener(v -> destroy());
        btnMin.setOnClickListener(v -> toggleCollapsed());
        btnMax.setOnClickListener(v -> toggleMaximized());
        btnGo.setOnClickListener(v -> navigate(address.getText().toString()));

        address.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_NULL) {
                navigate(address.getText().toString());
                return true;
            }
            return false;
        });

        // Focus handoff: the window is not focusable by default so the app underneath keeps
        // the keyboard. Touching this window makes it focusable; touching outside gives it back.
        View.OnTouchListener activate = (v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) activateFocus();
            return false;
        };
        activateListener = activate;
        address.setOnTouchListener(activate);
        btnGo.setOnTouchListener(activate);
        root.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) releaseFocus();
            return false;
        });
        titleBar.setOnTouchListener(new DragTouchListener());
        grip.setOnTouchListener(new ResizeTouchListener());

        // Hardware back: page history first, then collapse the window.
        root.setFocusableInTouchMode(true);
        root.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                    && event.getAction() == android.view.KeyEvent.ACTION_UP) {
                if (customView != null) {
                    exitFullscreen();
                } else if (web.canGoBack()) {
                    web.goBack();
                } else if (!collapsed) {
                    toggleCollapsed();
                }
                return true;
            }
            return false;
        });

        Tab first = createTab();
        activateTab(first);
        if (loadInitial && initialUrl != null) {
            address.setText(initialUrl);
            first.url = initialUrl;
            web.loadUrl(initialUrl);
        }
        refreshTabs();
    }

    // ---------------------------------------------------------------- tabs

    private Tab createTab() {
        Tab t = new Tab();
        t.web = new WebView(service);
        t.web.setOnTouchListener(activateListener);
        configureWebView(t);
        tabs.add(t);
        return t;
    }

    /** Opens a new tab in this window and switches to it. Returns null at the tab cap. */
    private Tab openNewTab(String url) {
        if (customView != null) return null;
        if (tabs.size() >= MAX_TABS) {
            Toast.makeText(service, R.string.max_tabs, Toast.LENGTH_SHORT).show();
            return null;
        }
        if (collapsed) toggleCollapsed();
        Tab t = createTab();
        activateTab(t);
        if (url != null) { t.url = url; address.setText(url); web.loadUrl(url); }
        refreshTabs();
        return t;
    }

    /** Swap the visible WebView and restore the address/title/icon/progress of that tab. */
    private void activateTab(Tab t) {
        if (t == activeTab) return;
        if (activeTab != null) {
            try { activeTab.web.onPause(); } catch (Exception ignored) {}
            try { webContainer.removeView(activeTab.web); } catch (Exception ignored) {}
        }
        activeTab = t;
        web = t.web;
        if (web.getParent() != null) ((android.view.ViewGroup) web.getParent()).removeView(web);
        webContainer.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        try { web.onResume(); } catch (Exception ignored) {}
        if (focusActive) {
            // keep keyboard focus on the page after a switch
            web.requestFocus();
        }
        address.setText(t.url == null ? "" : t.url);
        titleView.setText(t.title == null || t.title.isEmpty()
                ? service.getString(R.string.app_name) : t.title);
        if (t.icon != null) favicon.setImageBitmap(t.icon); else favicon.setImageResource(R.drawable.ic_globe);
        progress.setProgress(t.progress);
        progress.setVisibility(t.progress >= 100 ? View.GONE : View.VISIBLE);
        refreshTabs();
    }

    private void switchTab(Tab t) {
        if (customView != null || t == activeTab) return;
        activateTab(t);
    }

    private void closeTab(Tab t) {
        if (customView != null) return;
        if (tabs.size() <= 1) { destroy(); return; }
        int idx = tabs.indexOf(t);
        if (idx < 0) return;
        if (t == activeTab) {
            Tab next = tabs.get(idx > 0 ? idx - 1 : 1);
            activateTab(next);
        }
        tabs.remove(t);
        destroyTabWebView(t);
        refreshTabs();
    }

    private void destroyTabWebView(Tab t) {
        try {
            t.web.stopLoading();
            t.web.setWebViewClient(new WebViewClient());
            t.web.setWebChromeClient(null);
            t.web.loadUrl("about:blank");
            if (t.web.getParent() != null) ((android.view.ViewGroup) t.web.getParent()).removeView(t.web);
            t.web.destroy();
        } catch (Exception ignored) {}
    }

    private int dp(int v) { return (int) (v * density); }

    /** Rebuild the tab chips. Cheap: at most MAX_TABS children. */
    private void refreshTabs() {
        if (tabStrip == null) return;
        String[] labels = new String[tabs.size()];
        int active = 0;
        for (int i = 0; i < tabs.size(); i++) {
            Tab t = tabs.get(i);
            labels[i] = TabStrip.label(service, t.title, t.url);
            if (t == activeTab) active = i;
        }
        final View chip = TabStrip.bind(service, tabStrip, labels, active, density, new TabStrip.Listener() {
            @Override public void onSelect(int index) { if (index < tabs.size()) switchTab(tabs.get(index)); }
            @Override public void onClose(int index) { if (index < tabs.size()) closeTab(tabs.get(index)); }
        });
        if (chip != null) {
            chip.post(() -> {
                try { tabScroll.smoothScrollTo(Math.max(0, chip.getLeft() - dp(24)), 0); } catch (Exception ignored) {}
            });
        }
    }

    private boolean focusActive = false;

    /** Make this window the keyboard target (user touched it). */
    private void activateFocus() {
        if (focusActive || !root.isAttachedToWindow()) return;
        focusActive = true;
        lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
        root.postDelayed(() -> {
            if (!focusActive) return;
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    service.getSystemService(Context.INPUT_METHOD_SERVICE);
            View f = root.findFocus();
            if (imm != null && f != null && f.onCheckIsTextEditor()) {
                imm.restartInput(f);
                if (f == address) imm.showSoftInput(f, 0);
            }
        }, 120);
    }

    /** Give keyboard focus back to the app underneath (user touched outside). */
    private void releaseFocus() {
        if (!focusActive) return;
        focusActive = false;
        try {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    service.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
        } catch (Exception ignored) {}
        try { address.clearFocus(); web.clearFocus(); } catch (Exception ignored) {}
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        try { if (root.isAttachedToWindow()) wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
    }

    void show() {
        wm.addView(root, lp);
    }

    WebView getWebView() {
        return web;
    }

    String currentTitle() {
        CharSequence t = titleView.getText();
        return t == null || t.length() == 0 ? service.getString(R.string.app_name) : t.toString();
    }

    void bringToFront() {
        if (root.isAttachedToWindow()) wm.updateViewLayout(root, lp);
    }

    private void toggleCollapsed() {
        collapsed = !collapsed;
        if (collapsed) {
            expandedHeight = lp.height;
            contentArea.setVisibility(View.GONE);
            grip.setVisibility(View.GONE);
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        } else {
            contentArea.setVisibility(View.VISIBLE);
            grip.setVisibility(View.VISIBLE);
            lp.height = expandedHeight;
        }
        wm.updateViewLayout(root, lp);
    }

    /** Toggle between the window's saved bounds and full screen. */
    private void toggleMaximized() {
        if (collapsed) toggleCollapsed();
        if (maximized) {
            lp.x = savedBX; lp.y = savedBY; lp.width = savedBW; lp.height = savedBH;
            maximized = false;
            grip.setVisibility(View.VISIBLE);
            applyNarrowMode();
        } else {
            savedBX = lp.x; savedBY = lp.y; savedBW = lp.width; savedBH = lp.height;
            lp.x = 0; lp.y = 0; lp.width = screenW; lp.height = screenH;
            maximized = true;
            grip.setVisibility(View.GONE);
        }
        try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
    }

    /** Below a narrow threshold, hide favicon/title so the control buttons stay reachable. */
    private void applyNarrowMode() {
        boolean narrow = lp.width < narrowLimit;
        int vis = narrow ? View.GONE : View.VISIBLE;
        if (favicon.getVisibility() != vis) {
            favicon.setVisibility(vis);
            titleView.setVisibility(vis);
            int d = (int) (4 * Resources.getSystem().getDisplayMetrics().density);
            if (narrow) titleBar.setPadding(d, 0, d, 0);
            else titleBar.setPadding((int) (10 * Resources.getSystem().getDisplayMetrics().density), 0,
                    (int) (6 * Resources.getSystem().getDisplayMetrics().density), 0);
        }
    }

    /** Per-window three-dot menu; every entry does something real. */
    private void showWindowMenu(View anchor) {
        android.widget.PopupMenu pm = new android.widget.PopupMenu(service, anchor);
        android.view.Menu m = pm.getMenu();
        m.add(0, 1, 0, service.getString(R.string.menu_back));
        m.add(0, 2, 1, service.getString(R.string.menu_forward));
        m.add(0, 3, 2, service.getString(R.string.menu_reload));
        m.add(0, 4, 3, service.getString(R.string.menu_copy_link));
        m.add(0, 5, 4, service.getString(R.string.menu_translate));
        m.add(0, 6, 5, service.getString(R.string.menu_desktop)).setCheckable(true).setChecked(activeTab.desktop);
        m.add(0, 7, 6, service.getString(AdBlocker.enabled
                ? R.string.menu_adblock_on : R.string.menu_adblock_off))
                .setCheckable(true).setChecked(AdBlocker.enabled);
        m.add(0, 8, 7, service.getString(R.string.menu_history));
        m.add(0, 9, 8, service.getString(R.string.menu_clear_history));
        m.add(0, 10, 9, service.getString(R.string.menu_settings));
        m.add(0, 11, 10, service.getString(R.string.menu_downloads));
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: if (web.canGoBack()) web.goBack(); return true;
                case 2: if (web.canGoForward()) web.goForward(); return true;
                case 3: web.reload(); return true;
                case 4: copyLink(); return true;
                case 5: translatePage(); return true;
                case 6: setDesktopMode(!activeTab.desktop); return true;
                case 7: AdBlocker.enabled = !AdBlocker.enabled; return true;
                case 8: showHistoryDialog(); return true;
                case 11: DownloadsDialog.show(service); return true;
                case 9:
                    HistoryStore.clear(service);
                    Toast.makeText(service, R.string.history_cleared, Toast.LENGTH_SHORT).show();
                    return true;
                case 10:
                    try {
                        Intent i = new Intent(service, MainActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        service.startActivity(i);
                    } catch (Exception ignored) {}
                    return true;
                default: return false;
            }
        });
        pm.show();
    }

    private void copyLink() {
        String url = web.getUrl();
        if (url == null) return;
        try {
            ClipboardManager cm = (ClipboardManager) service.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("url", url));
            Toast.makeText(service, R.string.link_copied, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {}
    }

    /** Opens the current page inside Google Translate (Arabic target). */
    private void translatePage() {
        String url = web.getUrl();
        if (url == null || !url.startsWith("http")) return;
        try {
            web.loadUrl("https://translate.google.com/translate?sl=auto&tl=ar&u="
                    + URLEncoder.encode(url, "UTF-8"));
        } catch (Exception ignored) {}
    }

    private void setDesktopMode(boolean on) {
        desktopMode = on;
        activeTab.desktop = on;
        WebSettings s = web.getSettings();
        if (on) {
            s.setUserAgentString("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(true);
        } else {
            s.setUserAgentString(null);
        }
        web.reload();
    }

    /** Local history list; tap reopens in this window. Stored on-device only. */
    private void showHistoryDialog() {
        try {
            final java.util.List<HistoryStore.Entry> items = HistoryStore.list(service);
            android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(service);
            b.setTitle(R.string.menu_history);
            if (items.isEmpty()) {
                b.setMessage(R.string.history_empty);
                b.setPositiveButton(android.R.string.ok, null);
            } else {
                String[] labels = new String[items.size()];
                for (int i = 0; i < items.size(); i++) {
                    HistoryStore.Entry e = items.get(i);
                    labels[i] = (e.title == null || e.title.isEmpty()) ? e.url : e.title;
                }
                b.setItems(labels, (d, which) -> {
                    if (collapsed) toggleCollapsed();
                    web.loadUrl(items.get(which).url);
                });
                b.setNegativeButton(R.string.menu_clear_history, (d, w) -> {
                    HistoryStore.clear(service);
                    Toast.makeText(service, R.string.history_cleared, Toast.LENGTH_SHORT).show();
                });
                b.setPositiveButton(R.string.close, null);
            }
            android.app.AlertDialog dialog = b.create();
            if (dialog.getWindow() != null) {
                dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            }
            dialog.show();
        } catch (Exception ignored) {}
    }

    private void navigate(String input) {
        if (input == null) return;
        String q = input.trim();
        if (q.isEmpty()) return;
        web.loadUrl(toUrl(q));
    }

    static String toUrl(String q) {
        boolean looksLikeUrl = !q.contains(" ")
                && (q.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*") || q.matches("^[\\w-]+(\\.[\\w-]+)+.*"));
        if (looksLikeUrl) {
            return q.contains("://") ? q : "https://" + q;
        }
        try {
            return "https://www.google.com/search?q=" + URLEncoder.encode(q, "UTF-8");
        } catch (Exception e) {
            return "https://www.google.com/search?q=" + q;
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void configureWebView(final Tab tab) {
        final WebView w = tab.web;
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadsImagesAutomatically(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setSafeBrowsingEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);

        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl() == null ? null : request.getUrl().toString();
                return LinkRouter.handle(service, view, url);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap fav) {
                String host = Uri.parse(url == null ? "" : url).getHost();
                tab.url = url == null ? "" : url;
                tab.progress = 0;
                tab.title = host != null ? host : (view.getTitle() == null ? "" : view.getTitle());
                if (tab == activeTab) {
                    progress.setVisibility(View.VISIBLE);
                    progress.setProgress(0);
                    titleView.setText(tab.title);
                    if (!address.hasFocus() && url != null) address.setText(url);
                }
                refreshTabs();
            }

            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (!request.isForMainFrame() && request.getUrl() != null
                        && AdBlocker.isBlocked(request.getUrl().toString())) {
                    return new android.webkit.WebResourceResponse("text/plain", "utf-8",
                            new java.io.ByteArrayInputStream(new byte[0]));
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null) tab.url = url;
                String t = view.getTitle();
                if (t != null && !t.isEmpty()) tab.title = t;
                if (tab == activeTab) {
                    if (url != null && !address.hasFocus()) address.setText(url);
                    if (t != null && !t.isEmpty()) titleView.setText(t);
                }
                refreshTabs();
                HistoryStore.add(service, url, t);
            }
        });

        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                tab.progress = newProgress;
                if (tab != activeTab) return;
                progress.setProgress(newProgress);
                progress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (title != null && !title.isEmpty()) {
                    tab.title = title;
                    if (tab == activeTab) titleView.setText(title);
                    refreshTabs();
                }
            }

            @Override
            public void onReceivedIcon(WebView view, Bitmap icon) {
                if (icon != null) {
                    tab.icon = icon;
                    if (tab == activeTab) favicon.setImageBitmap(icon);
                }
            }

            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                // Only one chooser at a time: a second request is cancelled instead of replacing
                // the first, so the result can never be delivered to the wrong page/tab.
                if (FilePickerBridge.pending != null) {
                    callback.onReceiveValue(null);
                    return true;
                }
                FilePickerBridge.pending = callback;
                try {
                    FilePickerBridge.intent = params.createIntent();
                } catch (Exception e) {
                    FilePickerBridge.intent = new Intent(Intent.ACTION_GET_CONTENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*");
                }
                try {
                    Intent i = new Intent(service, FilePickerActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    service.startActivity(i);
                    return true;
                } catch (Exception e) {
                    FilePickerBridge.pending = null;
                    FilePickerBridge.intent = null;
                    return false;
                }
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                // Pop-ups / target=_blank open as a new tab in this same window.
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                if (customView == null && tabs.size() < MAX_TABS) {
                    Tab nt = openNewTab(null);
                    if (nt != null) {
                        transport.setWebView(nt.web);
                        resultMsg.sendToTarget();
                        return true;
                    }
                }
                FloatingWindow nw = service.newDialogWindow();
                if (nw == null) return false;
                transport.setWebView(nw.getWebView());
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, android.webkit.GeolocationPermissions.Callback callback) {
                if (geoAllowed.contains(origin)) { callback.invoke(origin, true, false); return; }
                if (geoDenied.contains(origin)) { callback.invoke(origin, false, false); return; }
                askConsent(origin, service.getString(R.string.geo_prompt), () -> {
                    geoAllowed.add(origin);
                    if (service.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                            == PackageManager.PERMISSION_GRANTED) {
                        callback.invoke(origin, true, false);
                    } else {
                        PermissionActivity.request(service,
                                new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                                        android.Manifest.permission.ACCESS_COARSE_LOCATION},
                                ok -> callback.invoke(origin, ok, false));
                    }
                }, () -> {
                    geoDenied.add(origin);
                    callback.invoke(origin, false, false);
                });
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, final android.webkit.JsResult result) {
                showJsDialog(null, message, result, null);
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final android.webkit.JsResult result) {
                showJsDialog(null, message, result, null);
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue,
                                      final android.webkit.JsPromptResult result) {
                showJsDialog(message, defaultValue, result, result);
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                final java.util.List<String> wanted = new java.util.ArrayList<>();
                final java.util.List<String> needPerms = new java.util.ArrayList<>();
                for (String res : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                        wanted.add(res);
                        if (service.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                                != PackageManager.PERMISSION_GRANTED) {
                            needPerms.add(android.Manifest.permission.RECORD_AUDIO);
                        }
                    } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                        wanted.add(res);
                        if (service.checkSelfPermission(android.Manifest.permission.CAMERA)
                                != PackageManager.PERMISSION_GRANTED) {
                            needPerms.add(android.Manifest.permission.CAMERA);
                        }
                    }
                }
                if (wanted.isEmpty()) { request.deny(); return; }
                String origin = request.getOrigin() != null ? request.getOrigin().toString() : "";
                askConsent(origin, service.getString(R.string.media_prompt), () -> {
                    if (needPerms.isEmpty()) {
                        grantMedia(request, wanted);
                    } else {
                        PermissionActivity.request(service,
                                needPerms.toArray(new String[0]),
                                ok -> grantMedia(request, wanted));
                    }
                }, request::deny);
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null || tab != activeTab) { callback.onCustomViewHidden(); return; }
                customView = view;
                customViewCallback = callback;
                savedX = lp.x; savedY = lp.y; savedW = lp.width; savedH = lp.height;
                ((FrameLayout) root).addView(view, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                windowBody.setVisibility(View.GONE);
                grip.setVisibility(View.GONE);
                lp.x = 0; lp.y = 0;
                lp.width = screenW; lp.height = screenH;
                try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
            }

            @Override
            public void onHideCustomView() {
                exitFullscreen();
            }
        });

        w.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                if (url == null || url.startsWith("blob:") || url.startsWith("data:")) {
                    Toast.makeText(service, R.string.download_unsupported, Toast.LENGTH_LONG).show();
                    return;
                }
                // Public Downloads dir needs WRITE_EXTERNAL_STORAGE before Android 10.
                if (android.os.Build.VERSION.SDK_INT < 29
                        && service.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
                    PermissionActivity.request(service,
                            new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},
                            ok -> {
                                if (ok) enqueueDownload(url, userAgent, contentDisposition, mimeType);
                                else Toast.makeText(service, R.string.download_failed, Toast.LENGTH_SHORT).show();
                            });
                    return;
                }
                enqueueDownload(url, userAgent, contentDisposition, mimeType);
            }
        });
    }

    private void exitFullscreen() {
        if (customView == null) return;
        try { ((FrameLayout) root).removeView(customView); } catch (Exception ignored) {}
        customView = null;
        windowBody.setVisibility(View.VISIBLE);
        if (!collapsed) grip.setVisibility(View.VISIBLE);
        lp.x = savedX; lp.y = savedY; lp.width = savedW; lp.height = savedH;
        try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
        try { customViewCallback.onCustomViewHidden(); } catch (Exception ignored) {}
        customViewCallback = null;
    }

    private void grantMedia(PermissionRequest request, java.util.List<String> wanted) {
        java.util.List<String> grant = new java.util.ArrayList<>();
        for (String res : wanted) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                    && service.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                grant.add(res);
            } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                    && service.checkSelfPermission(android.Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED) {
                grant.add(res);
            }
        }
        try {
            if (grant.isEmpty()) request.deny();
            else request.grant(grant.toArray(new String[0]));
        } catch (Exception ignored) {}
    }

    private void askConsent(String title, String message, Runnable onAllow, Runnable onDeny) {
        try {
            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(service)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(R.string.allow, (d, w) -> onAllow.run())
                    .setNegativeButton(R.string.deny, (d, w) -> onDeny.run())
                    .setOnCancelListener(d -> onDeny.run())
                    .create();
            if (dialog.getWindow() != null) {
                dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            }
            dialog.show();
        } catch (Exception e) {
            onDeny.run();
        }
    }

    private void enqueueDownload(String url, String userAgent, String contentDisposition, String mimeType) {
        try {
            String name = DownloadNames.fileName(url, contentDisposition, mimeType);
            String type = DownloadNames.mimeFor(name, mimeType);
            // Browsers send the page address as Referer on downloads; some hosts refuse without it.
            String page = activeTab != null ? activeTab.url : null;
            String referer = page != null && page.startsWith("http") ? page : "";
            Downloads.enqueue(service, url, userAgent, referer, name, type);
            Toast.makeText(service, service.getString(R.string.download_started) + ": " + name,
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(service, R.string.download_failed, Toast.LENGTH_SHORT).show();
        }
    }

    void destroy() {
        try {
            if (customViewCallback != null) customViewCallback.onCustomViewHidden();
        } catch (Exception ignored) {}
        for (Tab t : new java.util.ArrayList<>(tabs)) destroyTabWebView(t);
        tabs.clear();
        try {
            if (root.isAttachedToWindow()) wm.removeView(root);
        } catch (Exception ignored) {}
        service.unregister(this);
    }

    /** Drag the whole window by its title bar. */
    private class DragTouchListener implements View.OnTouchListener {
        private int startX, startY;
        private float touchX, touchY;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX = lp.x;
                    startY = lp.y;
                    touchX = e.getRawX();
                    touchY = e.getRawY();
                    bringToFront();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    lp.x = startX + (int) (e.getRawX() - touchX);
                    lp.y = Math.max(0, startY + (int) (e.getRawY() - touchY));
                    try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
                    return true;
                default:
                    return false;
            }
        }
    }

    /** Resize from the bottom-right grip. */
    private class ResizeTouchListener implements View.OnTouchListener {
        private int startW, startH;
        private float touchX, touchY;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startW = lp.width;
                    startH = lp.height;
                    touchX = e.getRawX();
                    touchY = e.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    lp.width = clamp(startW + (int) (e.getRawX() - touchX), minW, screenW);
                    lp.height = clamp(startH + (int) (e.getRawY() - touchY), minH, (int) (screenH * 0.95f));
                    applyNarrowMode();
                    try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
                    return true;
                default:
                    return false;
            }
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(v, hi));
    }

    /** JS dialogs from a Service-context WebView need an overlay-typed window or they crash. */
    private void showJsDialog(String message, String defOrMessage, final android.webkit.JsResult result,
                              final android.webkit.JsPromptResult promptResult) {
        try {
            android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(service);
            final EditText input;
            if (promptResult != null) {
                b.setTitle(message);
                input = new EditText(service);
                if (defOrMessage != null) input.setText(defOrMessage);
                b.setView(input);
            } else {
                b.setMessage(defOrMessage);
                input = null;
            }
            b.setPositiveButton(android.R.string.ok, (d, which) -> {
                if (promptResult != null) promptResult.confirm(input.getText().toString());
                else result.confirm();
            });
            b.setNegativeButton(android.R.string.cancel, (d, which) -> result.cancel());
            b.setOnCancelListener(d -> result.cancel());
            android.app.AlertDialog dialog = b.create();
            if (dialog.getWindow() != null) {
                dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            }
            dialog.show();
        } catch (Exception e) {
            result.cancel();
        }
    }
}
