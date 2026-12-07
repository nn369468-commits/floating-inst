package com.flottest.com;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Foreground service that owns every floating browser window. */
public class FloatingService extends Service {
    public static final String ACTION_NEW = "com.flottest.com.NEW_WINDOW";
    public static final String ACTION_CLOSE_ALL = "com.flottest.com.CLOSE_ALL";
    public static final String EXTRA_URL = "url";
    public static final String HOME_URL = "https://www.google.com";

    private static final int NOTIF_ID = 100;
    private static final String CHANNEL = "windows";
    private static final int MAX_WINDOWS = 8;

    public static FloatingService instance;

    public final List<FloatingWindow> windows = new CopyOnWriteArrayList<>();

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, getString(R.string.app_name),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        startForeground(NOTIF_ID, buildNotification());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CLOSE_ALL.equals(intent.getAction())) {
            closeAll();
            stopSelf();
            return START_NOT_STICKY;
        }
        String url = intent != null ? intent.getStringExtra(EXTRA_URL) : null;
        newWindow(url);
        // A sticky restart would call us with a null intent and open an uninvited window.
        return START_NOT_STICKY;
    }

    /** Opens a new floating window; loads the home page when url is null. */
    public FloatingWindow newWindow(String url) {
        if (windows.size() >= MAX_WINDOWS) {
            android.widget.Toast.makeText(this, R.string.max_windows, android.widget.Toast.LENGTH_LONG).show();
            return null;
        }
        FloatingWindow w = new FloatingWindow(this, url == null ? HOME_URL : url, true);
        windows.add(w);
        w.show();
        return w;
    }

    /** Creates a window whose WebView is driven by the page itself (target=_blank / window.open). */
    FloatingWindow newDialogWindow() {
        if (windows.size() >= MAX_WINDOWS) {
            android.widget.Toast.makeText(this, R.string.max_windows, android.widget.Toast.LENGTH_LONG).show();
            return null;
        }
        FloatingWindow w = new FloatingWindow(this, null, false);
        windows.add(w);
        w.show();
        return w;
    }

    void unregister(FloatingWindow w) {
        windows.remove(w);
    }

    private void closeAll() {
        for (FloatingWindow w : windows) w.destroy();
        windows.clear();
    }

    private Notification buildNotification() {
        PendingIntent openApp = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent newWin = PendingIntent.getService(this, 1,
                new Intent(this, FloatingService.class).setAction(ACTION_NEW),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent closeAll = PendingIntent.getService(this, 2,
                new Intent(this, FloatingService.class).setAction(ACTION_CLOSE_ALL),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setContentIntent(openApp)
                .addAction(new Notification.Action.Builder(null, getString(R.string.notif_new), newWin).build())
                .addAction(new Notification.Action.Builder(null, getString(R.string.notif_close_all), closeAll).build())
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        closeAll();
        instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
