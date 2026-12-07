package com.flottest.com;

import android.content.Intent;
import android.net.Uri;
import android.webkit.ValueCallback;

/** Holds the in-flight file chooser request between a floating WebView and FilePickerActivity. */
public final class FilePickerBridge {
    public static ValueCallback<Uri[]> pending;
    public static Intent intent;

    private FilePickerBridge() {}
}
