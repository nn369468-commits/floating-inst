package com.flottest.com;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Home: permission setup, URL entry, open-window manager. */
public class MainActivity extends Activity {

    private TextView overlayStatus;
    private Button btnOverlay;
    private EditText homeAddress;
    private LinearLayout listWindows;
    private TextView emptyWindows;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        overlayStatus = findViewById(R.id.overlayStatus);
        btnOverlay = findViewById(R.id.btnOverlay);
        homeAddress = findViewById(R.id.homeAddress);
        listWindows = findViewById(R.id.listWindows);
        emptyWindows = findViewById(R.id.emptyWindows);

        btnOverlay.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        });

        findViewById(R.id.btnOpen).setOnClickListener(v -> {
            openFloating(homeAddress.getText().toString());
            moveTaskToBack(true);
        });

        homeAddress.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_NULL) {
                openFloating(homeAddress.getText().toString());
                moveTaskToBack(true);
                return true;
            }
            return false;
        });

        findViewById(R.id.quickGoogle).setOnClickListener(v -> quickOpen("https://www.google.com"));
        findViewById(R.id.quickYoutube).setOnClickListener(v -> quickOpen("https://m.youtube.com"));
        findViewById(R.id.quickWiki).setOnClickListener(v -> quickOpen("https://wikipedia.org"));

        requestRuntimePermissions();
        handleExternalIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleExternalIntent(intent);
    }

    private void quickOpen(String url) {
        openFloating(url);
        moveTaskToBack(true);
    }

    private void requestRuntimePermissions() {
        // Only the notification permission is asked at launch. Camera/mic/location are
        // requested later, only when a site actually needs them and the user consents.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    /** Links tapped in other apps (VIEW) or shared text (SEND) open directly in a floating window. */
    private void handleExternalIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String url = null;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            url = intent.getData().toString();
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (text != null) url = text.trim();
        }
        if (url != null && !url.isEmpty()) {
            if (openFloating(url)) finish();
            // Without the overlay permission stay on the home screen so the user sees why.
        }
    }

    private boolean openFloating(String input) {
        if (!Settings.canDrawOverlays(this)) {
            overlayStatus.setText(R.string.overlay_needed);
            btnOverlay.setVisibility(View.VISIBLE);
            return false;
        }
        String url = (input == null || input.trim().isEmpty())
                ? FloatingService.HOME_URL
                : FloatingWindow.toUrl(input.trim());
        Intent i = new Intent(this, FloatingService.class)
                .setAction(FloatingService.ACTION_NEW)
                .putExtra(FloatingService.EXTRA_URL, url);
        startForegroundService(i);
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean granted = Settings.canDrawOverlays(this);
        overlayStatus.setText(granted ? R.string.overlay_granted : R.string.overlay_needed);
        btnOverlay.setVisibility(granted ? View.GONE : View.VISIBLE);
        refreshWindowList();
    }

    private void refreshWindowList() {
        listWindows.removeAllViews();
        FloatingService svc = FloatingService.instance;
        int count = svc == null ? 0 : svc.windows.size();
        emptyWindows.setVisibility(count == 0 ? View.VISIBLE : View.GONE);
        if (svc == null) return;
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        for (FloatingWindow w : svc.windows) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(pad, pad / 2, pad, pad / 2);

            TextView t = new TextView(this);
            t.setText(w.currentTitle());
            t.setTextColor(0xFFF2F3F7);
            t.setTextSize(13);
            t.setSingleLine(true);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(t, tp);

            Button show = new Button(this);
            show.setText(R.string.bring_front);
            show.setTextSize(12);
            show.setTextColor(0xFFF2F3F7);
            show.setBackgroundResource(R.drawable.bg_button_ghost);
            show.setOnClickListener(v -> {
                w.bringToFront();
                moveTaskToBack(true);
            });
            row.addView(show);

            Button close = new Button(this);
            close.setText(R.string.close);
            close.setTextSize(12);
            close.setTextColor(0xFFFF5C7A);
            close.setBackgroundResource(R.drawable.bg_button_ghost);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cp.setMarginStart(pad / 2);
            close.setOnClickListener(v -> {
                w.destroy();
                refreshWindowList();
            });
            row.addView(close, cp);

            listWindows.addView(row);
        }
    }
}
