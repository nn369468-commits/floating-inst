package com.flottest.com;

import android.net.Uri;

import java.util.Locale;

/**
 * Lightweight host-based request blocker. Blocks known ad/tracker hosts only;
 * no cosmetic filtering and no full filter lists, so it is deliberately modest.
 */
public class AdBlocker {
    public static volatile boolean enabled = true;

    private static final String[] HOSTS = {
            "doubleclick.net", "googlesyndication.com", "adservice.google.com",
            "google-analytics.com", "googletagservices.com", "ads.yahoo.com",
            "amazon-adsystem.com", "adnxs.com", "taboola.com", "outbrain.com",
            "criteo.com", "criteo.net", "moatads.com", "scorecardresearch.com",
            "advertising.com", "adform.net", "pubmatic.com", "rubiconproject.com",
            "openx.net", "casalemedia.com", "bidswitch.net", "smartadserver.com",
            "zedo.com", "adcolony.com", "applovin.com", "chartboost.com",
            "inmobi.com", "flurry.com", "media.net", "quantserve.com"
    };

    public static boolean isBlocked(String url) {
        if (!enabled || url == null) return false;
        String host;
        try { host = Uri.parse(url).getHost(); } catch (Exception e) { return false; }
        if (host == null) return false;
        host = host.toLowerCase(Locale.US);
        for (String h : HOSTS) {
            if (host.equals(h) || host.endsWith("." + h)) return true;
        }
        return false;
    }
}
