package com.example.phoneftp;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQ_NOTIF = 44;
    private static final int REQ_STORAGE = 45;
    private boolean pendingStart = false;

    private View ring;
    private ImageView statusIcon;
    private TextView statusTitle, statusSub, address, toggle;
    private TextView devicesValue, loginValue;
    private ObjectAnimator pulse;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() { render(); handler.postDelayed(this, 1000); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        ring = findViewById(R.id.ring);
        statusIcon = findViewById(R.id.statusIcon);
        statusTitle = findViewById(R.id.statusTitle);
        statusSub = findViewById(R.id.statusSub);
        address = findViewById(R.id.address);
        toggle = findViewById(R.id.toggle);

        row(R.id.rowLogin, "Username", "anonymous");
        row(R.id.rowPass, "Password", "Leave blank");
        row(R.id.rowPort, "Port", String.valueOf(FtpService.PORT));
        row(R.id.rowDevices, "Connected", "0 devices");
        row(R.id.rowRoot, "Folder", "Internal storage");
        devicesValue = findViewById(R.id.rowDevices).findViewById(R.id.value);

        toggle.setOnClickListener(v -> { if (FtpService.running) stopServer(); else startServer(); });
        View copy = findViewById(R.id.copy);   // not present in the TV layout
        if (copy != null) copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("FTP address", address.getText()));
            Toast.makeText(this, "Address copied", Toast.LENGTH_SHORT).show();
        });
        toggle.requestFocus();

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
    }

    @Override protected void onResume() {
        super.onResume();
        handler.post(ticker);
        if (pendingStart && hasStorageAccess()) { pendingStart = false; startServer(); }
    }
    @Override protected void onPause() { handler.removeCallbacks(ticker); stopPulse(); super.onPause(); }

    private void row(int id, String label, String value) {
        View r = findViewById(id);
        ((TextView) r.findViewById(R.id.label)).setText(label);
        ((TextView) r.findViewById(R.id.value)).setText(value);
    }

    private boolean hasStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestStorageAccess() {
        pendingStart = true;
        if (Build.VERSION.SDK_INT < 30) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:" + getPackageName())));
            Toast.makeText(this, "Allow access to all files, then come back", Toast.LENGTH_LONG).show();
        } catch (Exception e1) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                Toast.makeText(this, "Allow Phone FTP to access all files, then come back", Toast.LENGTH_LONG).show();
            } catch (Exception e2) {
                // Some Android TV firmwares have no such settings screen.
                pendingStart = false;
                new AlertDialog.Builder(this)
                        .setTitle("Storage permission needed")
                        .setMessage("This device has no settings screen for all-files access.\n\n"
                                + "From a computer on the same network run:\n\n"
                                + "adb connect <TV-IP>\n"
                                + "adb shell appops set " + getPackageName() + " MANAGE_EXTERNAL_STORAGE allow\n\n"
                                + "Then press START SERVER again.")
                        .setPositiveButton("OK", null)
                        .show();
            }
        }
    }

    private void startServer() {
        if (!hasStorageAccess()) { requestStorageAccess(); return; }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingStart = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            return;
        }
        pendingStart = false;
        FtpService.lastError = null;
        startForegroundService(new Intent(this, FtpService.class).setAction(FtpService.ACTION_START));
        // Show the new state right away; the service confirms within a moment.
        FtpService.running = true;
        render();
        handler.postDelayed(this::render, 700);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_STORAGE) {
            boolean ok = results.length > 0;
            for (int r : results) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
            if (ok) { startServer(); } else { pendingStart = false; Toast.makeText(this, "Storage permission denied", Toast.LENGTH_LONG).show(); }
        } else if (code == REQ_NOTIF && pendingStart) {
            // Notification permission is optional: start the server either way.
            pendingStart = false;
            startServerSkippingNotifCheck();
        }
    }

    private void startServerSkippingNotifCheck() {
        FtpService.lastError = null;
        startForegroundService(new Intent(this, FtpService.class).setAction(FtpService.ACTION_START));
        FtpService.running = true;
        render();
        handler.postDelayed(this::render, 700);
    }

    private void stopServer() {
        startService(new Intent(this, FtpService.class).setAction(FtpService.ACTION_STOP));
        FtpService.running = false;
        render();
    }

    private void render() {
        boolean on = FtpService.running;
        String ip = FtpService.localIp();
        String err = FtpService.lastError;

        address.setText("ftp://" + (ip == null ? "—" : ip) + ":" + FtpService.PORT);
        ring.setBackgroundResource(on ? R.drawable.ring_on : R.drawable.ring_off);
        statusIcon.setColorFilter(on ? 0xFF22C55E : 0xFF64748B);
        toggle.setBackgroundResource(on ? R.drawable.btn_stop : R.drawable.btn_start);
        toggle.setText(on ? "STOP SERVER" : "START SERVER");

        if (on) {
            statusTitle.setText("Server is running");
            statusSub.setText(ip == null ? "Connect to Wi-Fi or turn on hotspot to get an address"
                    : "Open this address in your computer's file manager or FTP client");
            startPulse();
        } else {
            statusTitle.setText("Server is stopped");
            statusSub.setText(err != null ? "Could not start: " + err : "Press START to share your files");
            stopPulse();
        }
        int n = FtpServer.clients.get();
        devicesValue.setText(n + (n == 1 ? " device" : " devices"));
    }

    private void startPulse() {
        if (pulse != null) return;
        pulse = ObjectAnimator.ofFloat(ring, "alpha", 1f, 0.4f);
        pulse.setDuration(900);
        pulse.setRepeatCount(ObjectAnimator.INFINITE);
        pulse.setRepeatMode(ObjectAnimator.REVERSE);
        pulse.start();
    }

    private void stopPulse() {
        if (pulse != null) { pulse.cancel(); pulse = null; }
        if (ring != null) ring.setAlpha(1f);
    }
}
