package com.flottest.com;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;

/** Transparent trampoline for runtime permission requests needed by a floating WebView
 *  (location, camera, mic) — a service cannot call requestPermissions itself. */
public class PermissionActivity extends Activity {
    public interface Callback {
        void onResult(boolean allGranted);
    }

    private static final int REQ = 9;
    private static String[] perms;
    private static Callback callback;

    public static void request(Context ctx, String[] permissions, Callback cb) {
        perms = permissions;
        callback = cb;
        Intent i = new Intent(ctx, PermissionActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (perms == null || savedInstanceState != null) {
            finish();
            return;
        }
        requestPermissions(perms, REQ);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean all = grantResults.length > 0;
        for (int r : grantResults) {
            if (r != PackageManager.PERMISSION_GRANTED) {
                all = false;
                break;
            }
        }
        Callback cb = callback;
        perms = null;
        callback = null;
        if (cb != null) cb.onResult(all);
        finish();
    }
}
