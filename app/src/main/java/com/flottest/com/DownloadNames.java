package com.flottest.com;

import java.net.URLDecoder;
import java.util.Locale;

/** Pure helpers: pick a sensible file name and mime type for a download. No Android dependencies. */
final class DownloadNames {
    private DownloadNames() {}

    private static final String[][] TYPES = {
            {"pdf", "application/pdf"}, {"zip", "application/zip"}, {"apk", "application/vnd.android.package-archive"},
            {"txt", "text/plain"}, {"csv", "text/csv"}, {"html", "text/html"}, {"json", "application/json"},
            {"xml", "application/xml"}, {"jpg", "image/jpeg"}, {"jpeg", "image/jpeg"}, {"png", "image/png"},
            {"gif", "image/gif"}, {"webp", "image/webp"}, {"svg", "image/svg+xml"}, {"mp3", "audio/mpeg"},
            {"m4a", "audio/mp4"}, {"wav", "audio/wav"}, {"ogg", "audio/ogg"}, {"mp4", "video/mp4"},
            {"webm", "video/webm"}, {"mkv", "video/x-matroska"}, {"3gp", "video/3gpp"},
            {"doc", "application/msword"},
            {"docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"},
            {"xls", "application/vnd.ms-excel"},
            {"xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"},
            {"ppt", "application/vnd.ms-powerpoint"},
            {"pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"},
            {"rar", "application/vnd.rar"}, {"7z", "application/x-7z-compressed"}, {"gz", "application/gzip"},
            {"tar", "application/x-tar"}, {"epub", "application/epub+zip"}, {"apks", "application/octet-stream"},
    };

    /** Mime without parameters, lower case; null when missing. */
    static String cleanMime(String mime) {
        if (mime == null) return null;
        int i = mime.indexOf(';');
        String m = (i >= 0 ? mime.substring(0, i) : mime).trim().toLowerCase(Locale.US);
        return m.isEmpty() ? null : m;
    }

    static boolean isGeneric(String mime) {
        String m = cleanMime(mime);
        return m == null || m.equals("application/octet-stream") || m.equals("binary/octet-stream")
                || m.equals("application/force-download") || m.equals("application/download")
                || m.equals("application/x-download");
    }

    static String extOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return null;
        String e = name.substring(dot + 1).toLowerCase(Locale.US);
        return e.length() <= 5 && e.matches("[a-z0-9]+") ? e : null;
    }

    static String mimeFromExt(String ext) {
        if (ext == null) return null;
        for (String[] t : TYPES) if (t[0].equals(ext)) return t[1];
        return null;
    }

    static String extFromMime(String mime) {
        String m = cleanMime(mime);
        if (m == null || isGeneric(m)) return null;
        for (String[] t : TYPES) if (t[1].equals(m) && !t[0].equals("jpeg") && !t[0].equals("apks")) return t[0];
        return null;
    }

    /** Type to give DownloadManager: the server type when specific, else from the extension, else generic. */
    static String mimeFor(String fileName, String serverMime) {
        if (!isGeneric(serverMime)) return cleanMime(serverMime);
        String byExt = mimeFromExt(extOf(fileName));
        return byExt != null ? byExt : "application/octet-stream";
    }

    static String fileName(String url, String contentDisposition, String mime) {
        String name = fromDisposition(contentDisposition);
        if (name == null) name = fromUrl(url);
        if (name == null) name = "download";
        name = sanitize(name);
        String ext = extOf(name);
        String mimeExt = extFromMime(mime);
        // No usable extension (or a placeholder one) but the server told us the type: add it.
        if (mimeExt != null && (ext == null || ext.equals("bin"))) {
            if (ext != null) name = name.substring(0, name.length() - 4);
            name = name + "." + mimeExt;
        }
        return name;
    }

    static String fromDisposition(String cd) {
        if (cd == null) return null;
        // RFC 5987: filename*=UTF-8''%D9%85...
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("filename\\*\\s*=\\s*([A-Za-z0-9_-]+)'[^']*'([^;]+)", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(cd);
        if (m.find()) {
            try {
                String v = URLDecoder.decode(m.group(2).trim().replace("+", "%2B"), m.group(1));
                if (!v.trim().isEmpty()) return v.trim();
            } catch (Exception ignored) {}
        }
        m = java.util.regex.Pattern.compile("filename\\s*=\\s*\"([^\"]+)\"", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(cd);
        if (m.find() && !m.group(1).trim().isEmpty()) return m.group(1).trim();
        m = java.util.regex.Pattern.compile("filename\\s*=\\s*([^;\"]+)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(cd);
        if (m.find() && !m.group(1).trim().isEmpty()) return m.group(1).trim();
        return null;
    }

    static String fromUrl(String url) {
        if (url == null) return null;
        String p = url;
        int q = p.indexOf('?'); if (q >= 0) p = p.substring(0, q);
        int h = p.indexOf('#'); if (h >= 0) p = p.substring(0, h);
        int s = p.lastIndexOf('/');
        String last = s >= 0 ? p.substring(s + 1) : p;
        if (last.isEmpty() || last.contains(":")) return null;
        try { last = URLDecoder.decode(last.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) {}
        return last.trim().isEmpty() ? null : last.trim();
    }

    static String sanitize(String n) {
        String s = n.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (s.startsWith(".")) s = s.substring(1);
        if (s.length() > 120) {
            String ext = extOf(s);
            s = s.substring(0, 100) + (ext != null ? "." + ext : "");
        }
        return s.isEmpty() ? "download" : s;
    }
}
