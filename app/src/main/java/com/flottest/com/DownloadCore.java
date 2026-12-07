package com.flottest.com;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java HTTP transfer with pause/resume. No Android dependencies, so it is unit-tested on the JVM.
 * Resume is only trusted when the server proves it is the same file: a strong ETag (or Last-Modified)
 * sent as If-Range, a 206 reply whose Content-Range starts exactly at our offset and has the saved total.
 * Anything else ends in NEED_CHOICE and the partial file is left untouched.
 */
final class DownloadCore {
    private DownloadCore() {}

    interface Headers { Map<String, String> forUrl(String url); }
    interface Progress { void onProgress(long done, long total); }

    static final int RUN = 0, PAUSE = 1, CANCEL = 2;

    /** Shared between the worker thread and the UI thread. */
    static final class Control {
        volatile int req = RUN;
        private volatile HttpURLConnection conn;

        void request(int what) {
            req = what;
            HttpURLConnection c = conn;
            if (c != null) {
                // Unblocks a read that is waiting on a slow server.
                new Thread(() -> { try { c.disconnect(); } catch (Exception ignored) {} }).start();
            }
        }
    }

    enum Outcome { COMPLETE, PAUSED, CANCELLED, NEED_CHOICE, FAILED }

    static final class Result {
        Outcome outcome;
        String message = "";
        long done;
        long total = -1;
        String validator = "";
        int httpCode;
        Result(Outcome o) { outcome = o; }
    }

    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)");

    /** Strong ETag first, else Last-Modified. A weak ETag (W/...) must not be used in If-Range. */
    static String pickValidator(String etag, String lastModified) {
        if (etag != null && !etag.isEmpty() && !etag.startsWith("W/")) return etag;
        if (lastModified != null && !lastModified.isEmpty()) return lastModified;
        return "";
    }

    static Result run(String url, Headers headers, File part, long offset, long knownTotal,
                      String validator, Control ctl, Progress progress) {
        if (offset > 0 && (validator == null || validator.isEmpty())) {
            Result r = new Result(Outcome.NEED_CHOICE);
            r.message = "no way to verify the file is unchanged";
            r.done = offset; r.total = knownTotal;
            return r;
        }
        HttpURLConnection c = null;
        try {
            String cur = url;
            int code = 0;
            for (int hop = 0; hop < 10; hop++) {
                if (ctl.req != RUN) return stopped(ctl, part, knownTotal, validator);
                c = (HttpURLConnection) new URL(cur).openConnection();
                ctl.conn = c;
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setRequestProperty("Accept-Encoding", "identity");
                Map<String, String> h = headers.forUrl(cur);
                if (h != null) for (Map.Entry<String, String> e : h.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
                if (offset > 0) {
                    c.setRequestProperty("Range", "bytes=" + offset + "-");
                    c.setRequestProperty("If-Range", validator);
                }
                code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) { Result r = new Result(Outcome.FAILED); r.message = "redirect without target"; return r; }
                    cur = new URL(new URL(cur), loc).toString();
                    if (hop == 9) { Result r = new Result(Outcome.FAILED); r.message = "too many redirects"; return r; }
                    continue;
                }
                break;
            }
            Result res = new Result(Outcome.FAILED);
            res.httpCode = code;
            String etag = c.getHeaderField("ETag");
            String lm = c.getHeaderField("Last-Modified");
            boolean append;
            long total;
            if (offset == 0) {
                if (code != 200) { res.message = "HTTP " + code; c.disconnect(); return res; }
                total = c.getContentLengthLong();
                validator = pickValidator(etag, lm);
                append = false;
            } else {
                if (code == 206) {
                    String cr = c.getHeaderField("Content-Range");
                    Matcher m = cr == null ? null : CONTENT_RANGE.matcher(cr);
                    if (m == null || !m.find() || Long.parseLong(m.group(1)) != offset) {
                        return choice("server answered with a different part of the file", offset, knownTotal, validator, c);
                    }
                    long t = "*".equals(m.group(3)) ? -1 : Long.parseLong(m.group(3));
                    if (knownTotal > 0 && t > 0 && t != knownTotal) {
                        return choice("file size changed on the server", offset, knownTotal, validator, c);
                    }
                    String newV = pickValidator(etag, lm);
                    if (!newV.isEmpty() && etag != null && !validator.startsWith("W/") && !newV.equals(validator)
                            && sameKind(validator, newV)) {
                        return choice("file changed on the server", offset, knownTotal, validator, c);
                    }
                    total = t > 0 ? t : knownTotal;
                    append = true;
                } else if (code == 200) {
                    return choice("server sent the whole file again (changed, or resume not supported)", offset, knownTotal, validator, c);
                } else if (code == 416) {
                    return choice("server can't continue from this point", offset, knownTotal, validator, c);
                } else {
                    res.message = "HTTP " + code; res.done = offset; res.total = knownTotal; res.validator = validator;
                    c.disconnect();
                    return res;
                }
            }
            long done = append ? offset : 0;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part, append)) {
                byte[] buf = new byte[16384];
                long lastTick = 0;
                int n;
                while (true) {
                    if (ctl.req != RUN) { out.flush(); break; }
                    n = in.read(buf);
                    if (n < 0) break;
                    out.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastTick > 500) { lastTick = now; progress.onProgress(done, total); }
                }
                out.flush();
            } catch (IOException io) {
                if (ctl.req == RUN) {
                    Result r = new Result(Outcome.FAILED);
                    r.message = "connection lost"; r.done = part.length(); r.total = total; r.validator = validator;
                    return r;
                }
            }
            if (ctl.req != RUN) {
                Result r = stopped(ctl, part, total, validator);
                return r;
            }
            if (total > 0 && part.length() != total) {
                Result r = new Result(Outcome.FAILED);
                r.message = "incomplete: got " + part.length() + " of " + total + " bytes";
                r.done = part.length(); r.total = total; r.validator = validator;
                return r;
            }
            Result r = new Result(Outcome.COMPLETE);
            r.done = part.length(); r.total = total > 0 ? total : part.length(); r.validator = validator;
            return r;
        } catch (IOException | RuntimeException e) {
            if (ctl.req != RUN) return stopped(ctl, part, knownTotal, validator);
            Result r = new Result(Outcome.FAILED);
            r.message = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
            r.done = part.exists() ? part.length() : 0; r.total = knownTotal; r.validator = validator == null ? "" : validator;
            return r;
        } finally {
            ctl.conn = null;
            if (c != null) { try { c.disconnect(); } catch (Exception ignored) {} }
        }
    }

    /** ETag values are quoted strings, dates are not: only compare like with like. */
    private static boolean sameKind(String a, String b) {
        return a.startsWith("\"") == b.startsWith("\"");
    }

    private static Result stopped(Control ctl, File part, long total, String validator) {
        Result r = new Result(ctl.req == CANCEL ? Outcome.CANCELLED : Outcome.PAUSED);
        r.done = part.exists() ? part.length() : 0;
        r.total = total; r.validator = validator == null ? "" : validator;
        return r;
    }

    private static Result choice(String msg, long offset, long total, String validator, HttpURLConnection c) {
        try { c.disconnect(); } catch (Exception ignored) {}
        Result r = new Result(Outcome.NEED_CHOICE);
        r.message = msg; r.done = offset; r.total = total; r.validator = validator;
        return r;
    }
}
