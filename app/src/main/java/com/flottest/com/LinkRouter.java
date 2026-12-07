package com.flottest.com;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.webkit.WebView;
import android.widget.Toast;

import java.util.Locale;

/** Routes URLs the WebView should not load itself: external apps, intent:// links, market links. */
public final class LinkRouter {
    private LinkRouter() {}

    /** Returns true when the URL was consumed here and the WebView must not load it. */
    public static boolean handle(Context ctx, WebView web, String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.US);
        if (lower.startsWith("http://") || lower.startsWith("https://")) return false;
        if (lower.startsWith("about:") || lower.startsWith("data:")
                || lower.startsWith("javascript:") || lower.startsWith("blob:")
                || lower.startsWith("file:")) return false;

        if (lower.startsWith("intent:")) {
            try {
                Intent i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                if (i != null) {
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    i.setComponent(null);
                    i.setSelector(null);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        ctx.startActivity(i);
                    } catch (ActivityNotFoundException e) {
                        String fallback = i.getStringExtra("browser_fallback_url");
                        if (fallback != null && web != null) {
                            web.loadUrl(fallback);
                            return true;
                        }
                        if (i.getPackage() != null) openMarket(ctx, i.getPackage());
                        else unsupported(ctx, url);
                    }
                }
            } catch (Exception ignored) {}
            return true;
        }

        if (lower.startsWith("market://details")) {
            String pkg = Uri.parse(url).getQueryParameter("id");
            if (pkg != null) {
                openMarket(ctx, pkg);
                return true;
            }
        }

        // tel:, mailto:, sms:, smsto:, geo:, whatsapp:, tg:, fb:, etc.
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception e) {
            unsupported(ctx, url);
        }
        return true;
    }

    /** Never fail silently: tell the user which scheme no installed app can open. */
    private static void unsupported(Context ctx, String url) {
        String scheme = Uri.parse(url).getScheme();
        try {
            Toast.makeText(ctx, ctx.getString(R.string.unsupported_link,
                    scheme == null ? url : scheme), Toast.LENGTH_LONG).show();
        } catch (Exception ignored) {}
    }

    private static void openMarket(Context ctx, String pkg) {
        try {
            Intent m = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg));
            m.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(m);
        } catch (Exception e) {
            try {
                Intent w = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=" + pkg));
                w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(w);
            } catch (Exception ignored) {}
        }
    }
}
