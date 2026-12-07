package com.flottest.com;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.widget.Toast;

import java.util.List;

/** Keeps the process alive (foreground) while downloads run, and shows how many are active. */
public class DownloadService extends Service {
    private static final int NOTIF_ID = 101;
    private static final String CHANNEL = "downloads";
    private static long lastNotif = 0;

    /** Start or stop the service to match whether any download is active. */
    static void sync(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            if (Downloads.hasActive(app)) {
                app.startForegroundService(new Intent(app, DownloadService.class));
            } else {
                app.stopService(new Intent(app, DownloadService.class));
            }
        } catch (Exception ignored) {}
    }

    static void progress(Context ctx) {
        long now = System.currentTimeMillis();
        if (now - lastNotif < 1500) return;
        lastNotif = now;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, build(ctx));
        } catch (Exception ignored) {}
    }

    static void notifyResult(Context ctx, DownloadItem d) {
        final String text;
        if (DownloadItem.DONE.equals(d.state)) text = ctx.getString(R.string.download_done) + ": " + d.name;
        else if (DownloadItem.FAILED.equals(d.state)) text = ctx.getString(R.string.download_failed_reason, d.name, d.message);
        else if (DownloadItem.CHOICE.equals(d.state)) text = d.name + ": " + ctx.getString(R.string.dl_cant_resume);
        else return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try { Toast.makeText(ctx.getApplicationContext(), text, Toast.LENGTH_LONG).show(); } catch (Exception ignored) {}
        });
    }

    private static Notification build(Context ctx) {
        ensureChannel(ctx);
        int n = 0;
        long done = 0, total = 0;
        List<DownloadItem> l = Downloads.list(ctx);
        for (DownloadItem d : l) if (d.active()) { n++; done += d.done; if (d.total > 0) total += d.total; }
        Notification.Builder b = new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(ctx.getString(R.string.dl_notif_title, n))
                .setOngoing(true);
        if (total > 0) b.setProgress(1000, (int) (done * 1000 / total), false);
        else b.setProgress(0, 0, true);
        return b.build();
    }

    private static void ensureChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, ctx.getString(R.string.menu_downloads),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = build(this);
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTIF_ID, n);
        if (!Downloads.hasActive(this)) { stopSelf(); }
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
