package com.flottest.com;

import static org.junit.Assert.*;


import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class DownloadCoreTest {
    private MiniServer server;
    private String base;
    private byte[] data;
    private volatile String etag = "\"v1\"";
    private volatile boolean supportRange = true;
    private volatile boolean sendEtag = true;
    private volatile String lastModified = null;
    private volatile boolean slow = false;
    private volatile boolean truncate = false;
    private volatile int forceCode = 0;
    private volatile long badRangeStart = -1;
    private volatile String seenRange, seenIfRange, seenReferer;
    private File dir;

    @Before public void up() throws Exception {
        data = new byte[300_000];
        new Random(7).nextBytes(data);
        dir = Files.createTempDirectory("dl").toFile();
        server = new MiniServer();
        server.createContext("/file", this::file);
        server.createContext("/old", ex -> {
            ex.getResponseHeaders().add("Location", "/file");
            ex.sendResponseHeaders(302, -1); ex.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.port();
    }

    @After public void down() { server.stop(); }

    private void file(Ex ex) throws java.io.IOException {
        seenRange = ex.getRequestHeaders().getFirst("Range");
        seenIfRange = ex.getRequestHeaders().getFirst("If-Range");
        seenReferer = ex.getRequestHeaders().getFirst("Referer");
        if (forceCode != 0) { ex.sendResponseHeaders(forceCode, -1); ex.close(); return; }
        if (sendEtag) ex.getResponseHeaders().add("ETag", etag);
        if (lastModified != null) ex.getResponseHeaders().add("Last-Modified", lastModified);
        long start = 0;
        boolean partial = false;
        if (seenRange != null && supportRange) {
            if (seenIfRange == null || seenIfRange.equals(etag) || seenIfRange.equals(lastModified)) {
                start = Long.parseLong(seenRange.replace("bytes=", "").replace("-", ""));
                if (start >= data.length) { ex.sendResponseHeaders(416, -1); ex.close(); return; }
                partial = true;
            }
        }
        long len = data.length - start;
        if (partial) {
            long shown = badRangeStart >= 0 ? badRangeStart : start;
            ex.getResponseHeaders().add("Content-Range", "bytes " + shown + "-" + (data.length - 1) + "/" + data.length);
            ex.sendResponseHeaders(206, len);
        } else {
            ex.sendResponseHeaders(200, truncate ? data.length : len);
        }
        try (OutputStream o = ex.getResponseBody()) {
            int pos = (int) start;
            int limit = truncate ? pos + 100_000 : data.length;
            while (pos < limit) {
                int n = Math.min(10_000, limit - pos);
                o.write(data, pos, n);
                o.flush();
                pos += n;
                if (slow) try { Thread.sleep(40); } catch (InterruptedException ignored) {}
            }
        } catch (java.io.IOException ignored) {}
    }

    private DownloadCore.Headers hdr() {
        return u -> Collections.singletonMap("Referer", "http://page.example/");
    }

    private DownloadCore.Result run(File part, long off, long total, String val, DownloadCore.Control c) {
        return DownloadCore.run(base + "/file", hdr(), part, off, total, val, c, (d, t) -> {});
    }

    private byte[] read(File f) throws Exception { return Files.readAllBytes(f.toPath()); }

    @Test public void fullDownload() throws Exception {
        File part = new File(dir, "a.part");
        DownloadCore.Result r = run(part, 0, -1, "", new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.COMPLETE, r.outcome);
        assertArrayEquals(data, read(part));
        assertEquals("\"v1\"", r.validator);
        assertEquals(data.length, r.total);
        assertEquals("http://page.example/", seenReferer);
    }

    @Test public void redirectIsFollowed() throws Exception {
        File part = new File(dir, "r.part");
        DownloadCore.Result r = DownloadCore.run(base + "/old", hdr(), part, 0, -1, "", new DownloadCore.Control(), (d, t) -> {});
        assertEquals(DownloadCore.Outcome.COMPLETE, r.outcome);
        assertArrayEquals(data, read(part));
    }

    @Test public void pauseThenResumeGivesIdenticalFile() throws Exception {
        slow = true;
        File part = new File(dir, "p.part");
        DownloadCore.Control c = new DownloadCore.Control();
        AtomicReference<DownloadCore.Result> first = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Thread t = new Thread(() -> { first.set(run(part, 0, -1, "", c)); done.countDown(); });
        t.start();
        Thread.sleep(400);
        c.request(DownloadCore.PAUSE);
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(DownloadCore.Outcome.PAUSED, first.get().outcome);
        long got = part.length();
        assertTrue("partial expected, got " + got, got > 0 && got < data.length);
        slow = false;
        DownloadCore.Result r = run(part, got, first.get().total, first.get().validator, new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.COMPLETE, r.outcome);
        assertEquals("bytes=" + got + "-", seenRange);
        assertEquals("\"v1\"", seenIfRange);
        assertArrayEquals(data, read(part));
    }

    @Test public void changedFileAsksForChoiceAndKeepsPartial() throws Exception {
        File part = new File(dir, "c.part");
        Files.write(part.toPath(), Arrays.copyOf(data, 1000));
        etag = "\"v2\""; // file changed on the server: If-Range no longer matches, server sends 200
        DownloadCore.Result r = run(part, 1000, data.length, "\"v1\"", new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.NEED_CHOICE, r.outcome);
        assertEquals(1000, part.length());
        assertArrayEquals(Arrays.copyOf(data, 1000), read(part));
    }

    @Test public void serverWithoutRangeAsksForChoice() throws Exception {
        supportRange = false;
        File part = new File(dir, "n.part");
        Files.write(part.toPath(), Arrays.copyOf(data, 500));
        DownloadCore.Result r = run(part, 500, data.length, "\"v1\"", new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.NEED_CHOICE, r.outcome);
        assertEquals(500, part.length());
    }

    @Test public void noValidatorAsksBeforeAnyRequest() throws Exception {
        File part = new File(dir, "v.part");
        Files.write(part.toPath(), Arrays.copyOf(data, 500));
        seenRange = null;
        DownloadCore.Result r = run(part, 500, data.length, "", new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.NEED_CHOICE, r.outcome);
        assertNull(seenRange);
        assertEquals(500, part.length());
    }

    @Test public void weakEtagIsNotUsedAsValidator() {
        assertEquals("", DownloadCore.pickValidator("W/\"x\"", null));
        assertEquals("Mon, 01 Jan 2024 00:00:00 GMT", DownloadCore.pickValidator("W/\"x\"", "Mon, 01 Jan 2024 00:00:00 GMT"));
        assertEquals("\"s\"", DownloadCore.pickValidator("\"s\"", "Mon"));
    }

    @Test public void lastModifiedWorksWhenNoEtag() throws Exception {
        sendEtag = false;
        lastModified = "Mon, 01 Jan 2024 00:00:00 GMT";
        File part = new File(dir, "l.part");
        Files.write(part.toPath(), Arrays.copyOf(data, 2000));
        DownloadCore.Result r = run(part, 2000, data.length, lastModified, new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.COMPLETE, r.outcome);
        assertEquals(lastModified, seenIfRange);
        assertArrayEquals(data, read(part));
    }

    @Test public void wrongContentRangeStartAsksForChoice() throws Exception {
        badRangeStart = 0;
        File part = new File(dir, "w.part");
        Files.write(part.toPath(), Arrays.copyOf(data, 700));
        DownloadCore.Result r = run(part, 700, data.length, "\"v1\"", new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.NEED_CHOICE, r.outcome);
        assertEquals(700, part.length());
    }

    @Test public void sizeChangeAsksForChoice() throws Exception {
        File part = new File(dir, "s.part");
        Files.write(part.toPath(), Arrays.copyOf(data, 700));
        DownloadCore.Result r = run(part, 700, data.length + 5, "\"v1\"", new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.NEED_CHOICE, r.outcome);
    }

    @Test public void offsetPastEndGets416AndAsksForChoice() throws Exception {
        File part = new File(dir, "e.part");
        Files.write(part.toPath(), data);
        DownloadCore.Result r = run(part, data.length, data.length, "\"v1\"", new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.NEED_CHOICE, r.outcome);
    }

    @Test public void truncatedTransferIsFailedNotComplete() throws Exception {
        truncate = true;
        File part = new File(dir, "t.part");
        DownloadCore.Result r = run(part, 0, -1, "", new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.FAILED, r.outcome);
        assertTrue(part.length() < data.length);
        assertEquals(part.length(), r.done);
    }

    @Test public void httpErrorIsFailedWithCode() throws Exception {
        forceCode = 403;
        File part = new File(dir, "h.part");
        DownloadCore.Result r = run(part, 0, -1, "", new DownloadCore.Control());
        assertEquals(DownloadCore.Outcome.FAILED, r.outcome);
        assertEquals(403, r.httpCode);
    }

    @Test public void cancelStopsTransfer() throws Exception {
        slow = true;
        File part = new File(dir, "x.part");
        DownloadCore.Control c = new DownloadCore.Control();
        AtomicReference<DownloadCore.Result> res = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        new Thread(() -> { res.set(run(part, 0, -1, "", c)); done.countDown(); }).start();
        Thread.sleep(300);
        c.request(DownloadCore.CANCEL);
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(DownloadCore.Outcome.CANCELLED, res.get().outcome);
    }

    // Minimal HTTP/1.1 server on a plain socket (the JDK httpserver module is not visible to Android unit tests).
    interface Handler { void handle(Ex ex) throws java.io.IOException; }

    static final class Hdrs {
        final java.util.LinkedHashMap<String, String> m = new java.util.LinkedHashMap<>();
        void add(String k, String v) { m.put(k.toLowerCase(), v); }
        String getFirst(String k) { return m.get(k.toLowerCase()); }
    }

    static final class Ex {
        final Hdrs req = new Hdrs(), resp = new Hdrs();
        final java.net.Socket sock;
        final OutputStream out;
        Ex(java.net.Socket s) throws java.io.IOException { sock = s; out = s.getOutputStream(); }
        Hdrs getRequestHeaders() { return req; }
        Hdrs getResponseHeaders() { return resp; }
        void sendResponseHeaders(int code, long len) throws java.io.IOException {
            StringBuilder b = new StringBuilder("HTTP/1.1 " + code + " X\r\n");
            for (java.util.Map.Entry<String, String> e : resp.m.entrySet()) b.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            if (len >= 0) b.append("Content-Length: ").append(len).append("\r\n");
            else b.append("Content-Length: 0\r\n");
            b.append("Connection: close\r\n\r\n");
            out.write(b.toString().getBytes("ISO-8859-1"));
            out.flush();
        }
        OutputStream getResponseBody() { return out; }
        void close() { try { out.flush(); sock.close(); } catch (Exception ignored) {} }
    }

    static final class MiniServer {
        final java.net.ServerSocket ss;
        final java.util.Map<String, Handler> ctx = new java.util.HashMap<>();
        volatile boolean stop;
        MiniServer() throws java.io.IOException { ss = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")); }
        int port() { return ss.getLocalPort(); }
        void createContext(String p, Handler h) { ctx.put(p, h); }
        void start() {
            Thread t = new Thread(() -> {
                while (!stop) {
                    try {
                        java.net.Socket s = ss.accept();
                        new Thread(() -> serve(s)).start();
                    } catch (Exception e) { return; }
                }
            });
            t.setDaemon(true);
            t.start();
        }
        void stop() { stop = true; try { ss.close(); } catch (Exception ignored) {} }
        void serve(java.net.Socket s) {
            try {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream(), "ISO-8859-1"));
                String line = r.readLine();
                if (line == null) { s.close(); return; }
                String path = line.split(" ")[1];
                Ex ex = new Ex(s);
                String l;
                while ((l = r.readLine()) != null && !l.isEmpty()) {
                    int i = l.indexOf(':');
                    if (i > 0) ex.req.add(l.substring(0, i).trim(), l.substring(i + 1).trim());
                }
                Handler h = ctx.get(path);
                if (h == null) { ex.sendResponseHeaders(404, -1); ex.close(); return; }
                h.handle(ex);
                ex.close();
            } catch (Exception e) { try { s.close(); } catch (Exception ignored) {} }
        }
    }
}
