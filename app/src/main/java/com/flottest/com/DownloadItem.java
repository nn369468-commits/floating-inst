package com.flottest.com;

import org.json.JSONException;
import org.json.JSONObject;

/** One row in the downloads list. Cookies are never stored here (read fresh from the browser per request). */
final class DownloadItem {
    static final String QUEUED = "queued", RUNNING = "running", PAUSED = "paused", FAILED = "failed",
            CANCELLED = "cancelled", DONE = "done", CHOICE = "choice";

    long id;
    String url = "";
    String referer = "";
    String userAgent = "";
    String name = "download";
    String mime = "application/octet-stream";
    String state = QUEUED;
    String message = "";
    String validator = "";
    long done;
    long total = -1;
    long time;
    String savedUri = "";

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id).put("url", url).put("referer", referer).put("ua", userAgent).put("name", name)
                .put("mime", mime).put("state", state).put("msg", message).put("val", validator)
                .put("done", done).put("total", total).put("time", time).put("uri", savedUri);
        return o;
    }

    static DownloadItem fromJson(JSONObject o) {
        DownloadItem d = new DownloadItem();
        d.id = o.optLong("id");
        d.url = o.optString("url");
        d.referer = o.optString("referer");
        d.userAgent = o.optString("ua");
        d.name = o.optString("name", "download");
        d.mime = o.optString("mime", "application/octet-stream");
        d.state = o.optString("state", FAILED);
        d.message = o.optString("msg");
        d.validator = o.optString("val");
        d.done = o.optLong("done");
        d.total = o.optLong("total", -1);
        d.time = o.optLong("time");
        d.savedUri = o.optString("uri");
        return d;
    }

    DownloadItem copy() {
        try { return fromJson(toJson()); } catch (JSONException e) { return this; }
    }

    boolean active() { return QUEUED.equals(state) || RUNNING.equals(state); }
}
