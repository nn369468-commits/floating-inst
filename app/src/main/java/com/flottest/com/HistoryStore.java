package com.flottest.com;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Local-only browsing history (SharedPreferences, newest first, capped). Never synced. */
public class HistoryStore {
    public static class Entry {
        public final String title;
        public final String url;
        public final long ts;
        Entry(String title, String url, long ts) { this.title = title; this.url = url; this.ts = ts; }
    }

    private static final String PREF = "history";
    private static final String KEY = "items";
    private static final int MAX = 200;

    public static synchronized void add(Context c, String url, String title) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return;
        try {
            SharedPreferences p = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONArray arr = new JSONArray(p.getString(KEY, "[]"));
            JSONArray out = new JSONArray();
            JSONObject e = new JSONObject();
            e.put("t", title == null ? "" : title);
            e.put("u", url);
            e.put("ts", System.currentTimeMillis());
            out.put(e);
            for (int i = 0; i < arr.length() && out.length() < MAX; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (url.equals(o.optString("u"))) continue;
                out.put(o);
            }
            p.edit().putString(KEY, out.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static synchronized List<Entry> list(Context c) {
        List<Entry> r = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) r.add(new Entry(o.optString("t"), o.optString("u"), o.optLong("ts")));
            }
        } catch (Exception ignored) {}
        return r;
    }

    public static synchronized void clear(Context c) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(KEY).apply();
    }
}
