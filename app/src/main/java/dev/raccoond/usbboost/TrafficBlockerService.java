package dev.raccoond.usbboost;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.widget.Toast;

import java.io.FileInputStream;
import java.util.ArrayList;

public class TrafficBlockerService extends VpnService {
    public static final String ACTION_START = "dev.raccoond.usbboost.START";
    public static final String ACTION_STOP = "dev.raccoond.usbboost.STOP";
    public static final String EXTRA_PACKAGES = "blocked_packages";
    private static final String CHANNEL_ID = "usb_boost_firewall";
    private static final int NOTIFICATION_ID = 7351;

    private ParcelFileDescriptor tunnel;
    private Thread readerThread;
    private volatile boolean stopping;
    private SharedPreferences preferences;

    @Override
    public void onCreate() {
        super.onCreate();
        preferences = getSharedPreferences("usb_boost", MODE_PRIVATE);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopFirewall();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(intent.getAction())) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        startAsForeground();
        ArrayList<String> packages = intent.getStringArrayListExtra(EXTRA_PACKAGES);
        if (packages == null || packages.isEmpty()) {
            stopFirewall();
            return START_NOT_STICKY;
        }

        stopTunnel();
        preferences.edit().putLong("blocked_bytes", 0L).apply();
        stopping = false;
        try {
            Builder builder = new Builder()
                    .setSession("USB Boost local firewall")
                    .setMtu(1500)
                    .addAddress("10.83.0.1", 32)
                    .addRoute("0.0.0.0", 0)
                    .addAddress("fd83:83::1", 128)
                    .addRoute("::", 0);
            for (String packageName : packages) {
                builder.addAllowedApplication(packageName);
            }

            tunnel = builder.establish();
            if (tunnel == null) {
                Toast.makeText(this, "Android не дозволив запустити VPN-фільтр.",
                        Toast.LENGTH_LONG).show();
                stopFirewall();
                return START_NOT_STICKY;
            }

            preferences.edit().putBoolean("filter_running", true).apply();
            startReader();
            return START_NOT_STICKY;
        } catch (Exception exception) {
            preferences.edit().putBoolean("filter_running", false).apply();
            stopTunnel();
            stopForeground(true);
            stopSelf(startId);
            Toast.makeText(this, "Не вдалося запустити фільтр.", Toast.LENGTH_LONG).show();
            return START_NOT_STICKY;
        }
    }

    private void startAsForeground() {
        PendingIntent openApp = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle("USB Boost увімкнений")
                .setContentText("Фільтрує інтернет вибраних програм телефону")
                .setContentIntent(openApp)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void startReader() {
        readerThread = new Thread(() -> {
            long bytes = 0L;
            long lastSave = System.currentTimeMillis();
            byte[] packet = new byte[32767];
            try (FileInputStream input = new FileInputStream(tunnel.getFileDescriptor())) {
                while (!stopping && !Thread.currentThread().isInterrupted()) {
                    int length = input.read(packet);
                    if (length < 0) {
                        break;
                    }
                    if (length > 0) {
                        bytes += length;
                        long now = System.currentTimeMillis();
                        if (now - lastSave >= 1000L) {
                            preferences.edit().putLong("blocked_bytes", bytes).apply();
                            lastSave = now;
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                preferences.edit().putLong("blocked_bytes", bytes).apply();
            }
        }, "USBBoostPacketDropper");
        readerThread.start();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "USB Boost firewall", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Shows when the local traffic filter is active.");
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(channel);
        }
    }

    private void stopFirewall() {
        preferences.edit().putBoolean("filter_running", false).apply();
        stopTunnel();
        stopForeground(true);
        stopSelf();
    }

    private void stopTunnel() {
        stopping = true;
        if (readerThread != null) {
            readerThread.interrupt();
            readerThread = null;
        }
        if (tunnel != null) {
            try {
                tunnel.close();
            } catch (Exception ignored) {
            }
            tunnel = null;
        }
    }

    @Override
    public void onRevoke() {
        stopFirewall();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        preferences.edit().putBoolean("filter_running", false).apply();
        stopTunnel();
        super.onDestroy();
    }
}

