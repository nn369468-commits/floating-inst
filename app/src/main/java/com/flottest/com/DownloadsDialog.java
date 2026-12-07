package com.flottest.com;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/** Vertical downloads list shown as an overlay dialog. Refreshes once a second while open. */
final class DownloadsDialog {
    private final Context ctx;
    private final LinearLayout list;
    private final Handler h = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;
    private boolean open;

    private DownloadsDialog(Context ctx) {
        this.ctx = ctx;
        list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        int p = dp(12);
        list.setPadding(p, p, p, p);
    }

    static void show(Context ctx) {
        try { new DownloadsDialog(ctx).open(); } catch (Exception ignored) {}
    }

    private void open() {
        ScrollView sv = new ScrollView(ctx);
        sv.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog = new AlertDialog.Builder(ctx)
                .setTitle(R.string.menu_downloads)
                .setView(sv)
                .setPositiveButton(R.string.close, null)
                .create();
        if (dialog.getWindow() != null) dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        dialog.setOnDismissListener(d -> open = false);
        open = true;
        refresh();
        dialog.show();
        h.postDelayed(tick, 1000);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!open) return;
            refresh();
            h.postDelayed(this, 1000);
        }
    };

    private int dp(int v) { return (int) (v * ctx.getResources().getDisplayMetrics().density); }

    static String size(long b) {
        if (b < 1024) return b + " B";
        double k = b / 1024.0;
        if (k < 1024) return String.format(Locale.US, "%.0f KB", k);
        double m = k / 1024.0;
        if (m < 1024) return String.format(Locale.US, "%.1f MB", m);
        return String.format(Locale.US, "%.2f GB", m / 1024.0);
    }

    /** Keeps numbers and English file text from reordering inside Arabic sentences. */
    private static String iso(String t) {
        return android.text.BidiFormatter.getInstance(true).unicodeWrap(t);
    }

    private String status(DownloadItem d) {
        String sz = iso(d.total > 0 ? size(d.done) + " / " + size(d.total) : size(d.done));
        switch (d.state) {
            case DownloadItem.QUEUED: return ctx.getString(R.string.dl_st_queued);
            case DownloadItem.RUNNING:
                return ctx.getString(R.string.dl_st_running) + " " + sz
                        + (d.total > 0 ? " " + iso((int) (d.done * 100 / d.total) + "%") : "");
            case DownloadItem.PAUSED:
                return ctx.getString(R.string.dl_st_paused) + " " + sz
                        + (d.message.isEmpty() ? "" : " - " + iso(d.message));
            case DownloadItem.DONE: return ctx.getString(R.string.dl_st_done) + " " + iso(size(d.total > 0 ? d.total : d.done));
            case DownloadItem.CANCELLED: return ctx.getString(R.string.dl_st_cancelled);
            case DownloadItem.CHOICE: return ctx.getString(R.string.dl_cant_resume);
            default: return ctx.getString(R.string.dl_st_failed) + ": " + iso(d.message)
                    + (d.done > 0 ? " - " + iso(size(d.done)) : "");
        }
    }

    private TextView icon(String glyph, String desc, View.OnClickListener l) {
        TextView t = new TextView(ctx);
        t.setText(glyph);
        t.setTextSize(18);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(desc);
        t.setMinWidth(dp(40));
        t.setMinHeight(dp(40));
        t.setOnClickListener(l);
        return t;
    }

    /** The list view with the given rows (used by the preview render; no live data). */
    static View previewList(Context ctx, List<DownloadItem> rows) {
        DownloadsDialog d = new DownloadsDialog(ctx);
        d.fill(rows);
        return d.list;
    }

    private void refresh() { fill(Downloads.list(ctx)); }

    private void fill(List<DownloadItem> items) {
        list.removeAllViews();
        if (items.isEmpty()) {
            TextView t = new TextView(ctx);
            t.setText(R.string.dl_empty);
            list.addView(t);
            return;
        }
        for (DownloadItem d : items) list.addView(row(d));
    }

    private View row(DownloadItem d) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(6), 0, dp(10));

        TextView name = new TextView(ctx);
        name.setText(iso(d.name));
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        row.addView(name);

        if (!DownloadItem.DONE.equals(d.state) && !DownloadItem.CANCELLED.equals(d.state)) {
            ProgressBar pb = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(1000);
            if (d.total > 0) pb.setProgress((int) (d.done * 1000 / d.total));
            else pb.setIndeterminate(d.active());
            row.addView(pb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        }

        TextView st = new TextView(ctx);
        st.setText(status(d));
        st.setTextSize(12);
        row.addView(st);
        LinearLayout line = new LinearLayout(ctx);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);

        final long id = d.id;
        switch (d.state) {
            case DownloadItem.QUEUED:
            case DownloadItem.RUNNING:
                line.addView(icon("\u23F8", ctx.getString(R.string.dl_pause), v -> Downloads.pause(ctx, id)));
                line.addView(icon("\u2715", ctx.getString(R.string.dl_cancel), v -> Downloads.cancel(ctx, id)));
                break;
            case DownloadItem.PAUSED:
                line.addView(icon("\u25B6", ctx.getString(R.string.dl_resume), v -> Downloads.resume(ctx, id)));
                line.addView(icon("\u2715", ctx.getString(R.string.dl_cancel), v -> Downloads.cancel(ctx, id)));
                break;
            case DownloadItem.CHOICE: {
                TextView b = icon(ctx.getString(R.string.dl_restart_zero), ctx.getString(R.string.dl_restart_zero),
                        v -> Downloads.restart(ctx, id));
                b.setTextSize(13);
                line.addView(b);
                line.addView(icon("\u2715", ctx.getString(R.string.dl_cancel), v -> Downloads.cancel(ctx, id)));
                break;
            }
            case DownloadItem.FAILED:
                if (d.done > 0 && !d.validator.isEmpty()) {
                    line.addView(icon("\u25B6", ctx.getString(R.string.dl_resume), v -> Downloads.resume(ctx, id)));
                }
                line.addView(icon("\u27F3", ctx.getString(R.string.dl_retry), v -> Downloads.restart(ctx, id)));
                line.addView(icon("\u2715", ctx.getString(R.string.dl_cancel), v -> Downloads.cancel(ctx, id)));
                break;
            case DownloadItem.CANCELLED:
                line.addView(icon("\u27F3", ctx.getString(R.string.dl_retry), v -> Downloads.restart(ctx, id)));
                line.addView(icon("\uD83D\uDDD1", ctx.getString(R.string.dl_remove), v -> Downloads.remove(ctx, id)));
                break;
            case DownloadItem.DONE:
                line.addView(icon("\uD83D\uDCC2", ctx.getString(R.string.dl_open), v -> openFile(d)));
                line.addView(icon("\uD83D\uDDD1", ctx.getString(R.string.dl_remove), v -> Downloads.remove(ctx, id)));
                break;
            default: break;
        }
        row.addView(line);
        return row;
    }

    private void openFile(DownloadItem d) {
        try {
            if (d.savedUri.startsWith("content:")) {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(Uri.parse(d.savedUri), d.mime);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                ctx.startActivity(i);
            } else {
                Toast.makeText(ctx, ctx.getString(R.string.dl_saved_in, d.name), Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(ctx, R.string.dl_no_app, Toast.LENGTH_LONG).show();
        }
    }
}
