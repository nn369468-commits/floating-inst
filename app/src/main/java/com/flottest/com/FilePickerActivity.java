package com.flottest.com;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.ValueCallback;

/** Transparent trampoline: a service cannot startActivityForResult, so this activity
 *  launches the system file chooser and delivers the result back to the waiting WebView. */
public class FilePickerActivity extends Activity {
    private static final int REQ = 41;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent target = FilePickerBridge.intent;
        if (target == null || savedInstanceState != null) {
            finish();
            return;
        }
        try {
            startActivityForResult(Intent.createChooser(target, getString(R.string.pick_file)), REQ);
        } catch (Exception e) {
            ValueCallback<Uri[]> cb = FilePickerBridge.pending;
            FilePickerBridge.pending = null;
            FilePickerBridge.intent = null;
            if (cb != null) cb.onReceiveValue(null);
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        ValueCallback<Uri[]> cb = FilePickerBridge.pending;
        FilePickerBridge.pending = null;
        FilePickerBridge.intent = null;
        if (cb != null) {
            Uri[] uris = null;
            if (resultCode == RESULT_OK && data != null) {
                ClipData cd = data.getClipData();
                if (cd != null && cd.getItemCount() > 0) {
                    uris = new Uri[cd.getItemCount()];
                    for (int i = 0; i < cd.getItemCount(); i++) uris[i] = cd.getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    uris = new Uri[]{data.getData()};
                }
            }
            cb.onReceiveValue(uris);
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // If the system tore this activity down without a result, free the slot so uploads keep working.
        if (isFinishing() && FilePickerBridge.pending != null) {
            ValueCallback<Uri[]> cb = FilePickerBridge.pending;
            FilePickerBridge.pending = null;
            FilePickerBridge.intent = null;
            try { cb.onReceiveValue(null); } catch (Exception ignored) {}
        }
    }
}
