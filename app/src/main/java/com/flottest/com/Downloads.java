package com.flottest.com;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.CookieManager;

import org.json.JSONArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * App-owned download manager: queue, pause/resume (HTTP Range, see DownloadCore), cancel (row kept),
 * restart-from-zero, and a persisted list of the last 50 downloads. Replaces DownloadManager for
 * downloads started from the browser windows.
 */
final class Downloads {
    private static final String PREF = "downloads";
    private static final String KEY = "items";
    private static final int MAX_ROWS = 50;

    private static final Object LOCK = new Object();
    private static final List<DownloadItem> items = new ArrayList<>();
    private static final Map<Long, DownloadCore.Control> controls = new HashMap<>();
    private static final ExecutorService pool = Executors.newFixedThreadPool(3);
    private static Context app;
    private static boolean loaded = false;
    private static long lastSave = 0;

    private Downloads() {}

    // ---------- list ----------

    static List<DownloadItem> list(Context ctx) {
        synchronized (LOCK) {
            init(ctx);
            List<DownloadItem> out = new ArrayList<>();
            for (DownloadItem d : items) out.add(d.copy());
            return out;
        }
    }

    static boolean hasActive(Context ctx) {
        synchronized (LOCK) {
            init(ctx);
            for (DownloadItem d : items) if (d.active()) return true;
            return false;
        }
    }

    private static void init(Context ctx) {
        if (loaded) return;
        app = ctx.getApplicationContext();
        loaded = true;
        try {
            JSONArray a = new JSONArray(prefs().getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) items.add(DownloadItem.fromJson(a.getJSONObject(i)));
        } catch (Exception ignored) {}
        // A process restart interrupts running transfers: they come back as paused with their partial file.
        for (DownloadItem d : items) {
            if (d.active()) {
                d.state = DownloadItem.PAUSED;
                d.message = app.getString(R.string.dl_interrupted);
                File p = partFile(d);
                d.done = p.exists() ? p.length() : 0;
            }
        }
        save(true);
    }

    private static SharedPreferences prefs() { return app.getSharedPreferences(PREF, Context.MODE_PRIVATE); }

    private static void save(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastSave < 1000) return;
        lastSave = now;
        try {
            JSONArray a = new JSONArray();
            for (DownloadItem d : items) a.put(d.toJson());
            prefs().edit().putString(KEY, a.toString()).apply();
        } catch (Exception ignored) {}
    }

    private static DownloadItem find(long id) {
        for (DownloadItem d : items) if (d.id == id) return d;
        return null;
    }

    static File partFile(DownloadItem d) {
        File dir = app.getExternalFilesDir("downloads");
        if (dir == null) dir = new File(app.getFilesDir(), "downloads");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, d.id + ".part");
    }

    // ---------- actions ----------

    static long enqueue(Context ctx, String url, String userAgent, String referer, String name, String mime) {
        DownloadItem d = new DownloadItem();
        synchronized (LOCK) {
            init(ctx);
            d.id = System.currentTimeMillis() * 1000 + (long) (Math.random() * 1000);
            d.url = url; d.userAgent = userAgent == null ? "" : userAgent; d.referer = referer == null ? "" : referer;
            d.name = name; d.mime = mime; d.time = System.currentTimeMillis();
            items.add(0, d);
            trim();
            save(true);
        }
        start(d.id, false);
        return d.id;
    }

    private static void trim() {
        while (items.size() > MAX_ROWS) {
            int idx = -1;
            for (int i = items.size() - 1; i >= 0; i--) if (!items.get(i).active()) { idx = i; break; }
            if (idx < 0) return;
            deletePart(items.remove(idx));
        }
    }

    /** Resume from the saved byte count; the server must prove the file is unchanged or the row asks for a choice. */
    static void resume(Context ctx, long id) {
        synchronized (LOCK) { init(ctx); }
        start(id, true);
    }

    /** Start again from zero. This is the only action that discards a partial file besides cancel. */
    static void restart(Context ctx, long id) {
        synchronized (LOCK) {
            init(ctx);
            DownloadItem d = find(id);
            if (d == null || d.active()) return;
            deletePart(d);
            d.done = 0; d.total = -1; d.validator = ""; d.message = ""; d.savedUri = "";
            save(true);
        }
        start(id, false);
    }

    static void pause(Context ctx, long id) {
        DownloadCore.Control c;
        synchronized (LOCK) { init(ctx); c = controls.get(id); }
        if (c != null) c.request(DownloadCore.PAUSE);
    }

    /** Stops the transfer and deletes the partial file. The row stays so it can be retried. */
    static void cancel(Context ctx, long id) {
        DownloadCore.Control c;
        synchronized (LOCK) {
            init(ctx);
            c = controls.get(id);
            DownloadItem d = find(id);
            if (d == null) return;
            if (c == null) {
                if (d.active() || DownloadItem.PAUSED.equals(d.state) || DownloadItem.CHOICE.equals(d.state)
                        || DownloadItem.FAILED.equals(d.state)) {
                    deletePart(d);
                    d.state = DownloadItem.CANCELLED; d.done = 0; d.message = "";
                    save(true);
                }
                return;
            }
        }
        c.request(DownloadCore.CANCEL);
    }

    static void remove(Context ctx, long id) {
        DownloadCore.Control c;
        synchronized (LOCK) {
            init(ctx);
            c = controls.get(id);
        }
        if (c != null) c.request(DownloadCore.CANCEL);
        synchronized (LOCK) {
            DownloadItem d = find(id);
            if (d == null) return;
            items.remove(d);
            deletePart(d);
            save(true);
        }
    }

    private static void deletePart(DownloadItem d) {
        try { File f = partFile(d); if (f.exists()) //noinspection ResultOfMethodCallIgnored
            f.delete(); } catch (Exception ignored) {}
    }

    // ---------- worker ----------

    private static void start(long id, boolean resume) {
        final DownloadCore.Control ctl = new DownloadCore.Control();
        final DownloadItem snap;
        synchronized (LOCK) {
            DownloadItem d = find(id);
            if (d == null || controls.containsKey(id)) return;
            File p = partFile(d);
            if (resume && !p.exists()) { resume = false; d.done = 0; }
            d.state = DownloadItem.QUEUED; d.message = "";
            controls.put(id, ctl);
            save(true);
            snap = d.copy();
        }
        DownloadService.sync(app);
        final boolean doResume = resume;
        pool.execute(() -> work(snap, ctl, doResume));
    }

    private static void work(DownloadItem snap, DownloadCore.Control ctl, boolean resume) {
        File part = partFile(snap);
        long offset = resume && part.exists() ? part.length() : 0;
        synchronized (LOCK) {
            DownloadItem d = find(snap.id);
            if (d == null) { controls.remove(snap.id); return; }
            if (ctl.req == DownloadCore.RUN) d.state = DownloadItem.RUNNING;
        }
        DownloadCore.Result r;
        if (ctl.req != DownloadCore.RUN) {
            r = new DownloadCore.Result(ctl.req == DownloadCore.CANCEL ? DownloadCore.Outcome.CANCELLED : DownloadCore.Outcome.PAUSED);
            r.done = part.exists() ? part.length() : 0; r.total = snap.total; r.validator = snap.validator;
        } else {
            final String ua = snap.userAgent, ref = snap.referer;
            r = DownloadCore.run(snap.url, url -> {
                Map<String, String> h = new HashMap<>();
                if (!ua.isEmpty()) h.put("User-Agent", ua);
                if (!ref.isEmpty()) h.put("Referer", ref);
                try {
                    String ck = CookieManager.getInstance().getCookie(url);
                    if (ck != null && !ck.isEmpty()) h.put("Cookie", ck);
                } catch (Exception ignored) {}
                return h;
            }, part, offset, snap.total, snap.validator, ctl, (done, total) -> {
                synchronized (LOCK) {
                    DownloadItem d = find(snap.id);
                    if (d != null) { d.done = done; d.total = total; save(false); }
                }
                DownloadService.progress(app);
            });
        }

        String savedUri = "";
        String publishError = null;
        if (r.outcome == DownloadCore.Outcome.COMPLETE) {
            try { savedUri = publish(snap, part); }
            catch (Exception e) { publishError = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : ""); }
        }
        synchronized (LOCK) {
            controls.remove(snap.id);
            DownloadItem d = find(snap.id);
            if (d != null) {
                d.done = r.done;
                if (r.total > 0) d.total = r.total;
                if (r.validator != null && !r.validator.isEmpty()) d.validator = r.validator;
                switch (r.outcome) {
                    case COMPLETE:
                        if (publishError == null) {
                            d.state = DownloadItem.DONE; d.savedUri = savedUri; d.done = d.total > 0 ? d.total : r.done;
                            deletePart(d);
                        } else {
                            d.state = DownloadItem.FAILED; d.message = app.getString(R.string.dl_save_failed) + ": " + publishError;
                        }
                        break;
                    case PAUSED: d.state = DownloadItem.PAUSED; d.message = ""; break;
                    case CANCELLED:
                        d.state = DownloadItem.CANCELLED; d.done = 0; d.message = "";
                        deletePart(d);
                        break;
                    case NEED_CHOICE: d.state = DownloadItem.CHOICE; d.message = r.message; break;
                    default: d.state = DownloadItem.FAILED; d.message = describe(r); break;
                }
            }
            save(true);
        }
        DownloadService.sync(app);
        DownloadItem fin;
        synchronized (LOCK) { fin = find(snap.id); fin = fin == null ? null : fin.copy(); }
        if (fin != null) DownloadService.notifyResult(app, fin);
    }

    private static String describe(DownloadCore.Result r) {
        int c = r.httpCode;
        if (c == 401 || c == 403) return "HTTP " + c + " - " + app.getString(R.string.dl_hint_denied);
        if (c == 404 || c == 410) return "HTTP " + c + " - " + app.getString(R.string.dl_hint_missing);
        if (r.message != null && r.message.startsWith("connection lost")) return app.getString(R.string.dl_hint_network);
        if (r.message != null && r.message.startsWith("incomplete")) return app.getString(R.string.dl_incomplete);
        return r.message;
    }

    // ---------- saving to the public Downloads folder ----------

    /** Moves the finished file into Downloads (MediaStore on Android 10+, the public dir before). Returns a uri/path. */
    private static String publish(DownloadItem d, File part) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = app.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, d.name);
            v.put(MediaStore.Downloads.MIME_TYPE, d.mime);
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            v.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new java.io.IOException("MediaStore refused the file");
            try (InputStream in = new FileInputStream(part); OutputStream out = cr.openOutputStream(uri)) {
                if (out == null) throw new java.io.IOException("cannot open destination");
                copy(in, out);
            } catch (Exception e) {
                try { cr.delete(uri, null, null); } catch (Exception ignored) {}
                throw e;
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            cr.update(uri, done, null, null);
            return uri.toString();
        }
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File dest = uniqueFile(dir, d.name);
        try (InputStream in = new FileInputStream(part); OutputStream out = new FileOutputStream(dest)) {
            copy(in, out);
        }
        return dest.getAbsolutePath();
    }

    static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + ext);
    }

    private static void copy(InputStream in, OutputStream out) throws java.io.IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.flush();
    }
}
