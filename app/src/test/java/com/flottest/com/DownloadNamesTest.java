package com.flottest.com;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DownloadNamesTest {
    @Test public void generic_type_name_from_url() {
        assertEquals("report.pdf", DownloadNames.fileName("https://x.com/files/report.pdf?token=1", null, "application/octet-stream"));
        assertEquals("application/pdf", DownloadNames.mimeFor("report.pdf", "application/octet-stream"));
    }
    @Test public void no_extension_uses_server_type() {
        assertEquals("get.pdf", DownloadNames.fileName("https://x.com/dl/get", null, "application/pdf"));
        assertEquals("get", DownloadNames.fileName("https://x.com/dl/get", null, "application/octet-stream"));
        assertEquals("application/octet-stream", DownloadNames.mimeFor("get", "application/octet-stream"));
    }
    @Test public void disposition_wins() {
        assertEquals("a b.zip", DownloadNames.fileName("https://x.com/x", "attachment; filename=\"a b.zip\"", "application/zip"));
        assertEquals("test.txt", DownloadNames.fileName("https://x.com/response-headers?x=1", "attachment; filename=\"test.txt\"", "application/octet-stream"));
    }
    @Test public void rfc5987_arabic_name() {
        assertEquals("\u0645\u0644\u0641.pdf", DownloadNames.fileName("https://x.com/x",
                "attachment; filename*=UTF-8''%D9%85%D9%84%D9%81.pdf", "application/pdf"));
    }
    @Test public void placeholder_bin_replaced_when_type_known() {
        assertEquals("setup.apk", DownloadNames.fileName("https://x.com/setup.bin", null, "application/vnd.android.package-archive"));
    }
    @Test public void sanitize_and_fallback() {
        assertEquals("a_b.txt", DownloadNames.fileName("https://x.com/", "attachment; filename=\"a/b.txt\"", "text/plain"));
        assertEquals("download", DownloadNames.fileName("https://x.com/", null, null));
        assertEquals("evil.txt", DownloadNames.fileName("https://x.com/", "attachment; filename=\"..\\evil.txt\"", null).replaceAll("^_+", ""));
    }
    @Test public void mime_params_stripped() {
        assertEquals("text/html", DownloadNames.mimeFor("p.bin", "text/html; charset=utf-8"));
    }
}
