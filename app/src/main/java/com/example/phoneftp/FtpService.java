package com.example.phoneftp;

import android.app.*;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.IBinder;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

public class FtpService extends Service {
    public static final String ACTION_START = "com.example.phoneftp.START";
    public static final String ACTION_STOP = "com.example.phoneftp.STOP";
    public static final int PORT = 2221;
    private static final String CHANNEL = "phone_ftp_server";
    private static final int NOTIF_ID = 7;

    /** Read by the UI to show the current state. */
    static volatile boolean running = false;
    static volatile String lastError = null;

    private FtpServer server;

    /** Best local IPv4 address (Wi-Fi, or the hotspot address when sharing), or null. */
    static String localIp() {
        String fallback = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName().toLowerCase();
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("eth")) return a.getHostAddress();
                    if (a.isSiteLocalAddress() && !name.startsWith("rmnet") && !name.startsWith("ccmni") && fallback == null) fallback = a.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return fallback;
    }

    @Override public void onCreate() { super.onCreate(); createChannel(); }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopServer();
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTIF_ID, notification("Starting…"));
        try {
            if (server == null || !server.isRunning()) { server = new FtpServer(PORT); server.start(); }
            running = true;
            lastError = null;
            String ip = localIp();
            updateNotification(ip == null ? "Running on port " + PORT + " · connect to Wi-Fi" : "ftp://" + ip + ":" + PORT + "  ·  tap to open");
        } catch (Exception e) {
            running = false;
            lastError = e.getMessage() == null ? e.toString() : e.getMessage();
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private void stopServer() {
        running = false;
        if (server != null) { server.stop(); server = null; }
    }

    private void createChannel() {
        NotificationChannel c = new NotificationChannel(CHANNEL, "FTP server status", NotificationManager.IMPORTANCE_LOW);
        c.setDescription("Shown while the FTP server is running");
        c.setShowBadge(false);
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
    }

    private Notification notification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 8,
                new Intent(this, FtpService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Action stopAction = new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_stop), "Stop server", stop).build();
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("FTP server is running")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_stat_ftp)
                .setColor(Color.parseColor("#22C55E"))
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(stopAction)
                .build();
    }

    private void updateNotification(String text) {
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTIF_ID, notification(text));
    }

    @Override public void onDestroy() { stopServer(); super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
