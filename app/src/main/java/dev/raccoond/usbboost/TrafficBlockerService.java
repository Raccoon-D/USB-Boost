package dev.raccoond.usbboost;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.net.TrafficStats;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.Settings;
import android.widget.Toast;

import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class TrafficBlockerService extends VpnService {
    public static final String ACTION_START = "dev.raccoond.usbboost.START";
    public static final String ACTION_STOP = "dev.raccoond.usbboost.STOP";
    public static final String ACTION_TEST_SPEED = "dev.raccoond.usbboost.TEST_SPEED";
    public static final String EXTRA_PACKAGES = "blocked_packages";
    private static final String CHANNEL_ID = "usb_boost_firewall";
    private static final String ALERT_CHANNEL_ID = "usb_boost_speed_alerts";
    private static final String QUIET_CHANNEL_ID = "usb_boost_quiet_reminders";
    private static final int NOTIFICATION_ID = 7351;
    private static final int SPEED_NOTIFICATION_ID = 7352;
    private static final int REMINDER_NOTIFICATION_ID = 7353;

    private ParcelFileDescriptor tunnel;
    private Thread readerThread;
    private ScheduledExecutorService statsScheduler;
    private ScheduledExecutorService speedScheduler;
    private final AtomicLong capturedBytes = new AtomicLong();
    private final AtomicBoolean speedTestRunning = new AtomicBoolean();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int notificationFrame;
    private volatile boolean stopping;
    private SharedPreferences preferences;
    private long previousDeviceRxBytes = -1L;
    private long previousDeviceTxBytes = -1L;
    private long previousDeviceSampleAt;

    private final Runnable notificationPulse = new Runnable() {
        @Override
        public void run() {
            if (stopping || !preferences.getBoolean("filter_running", false)) {
                return;
            }
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.notify(NOTIFICATION_ID, buildRunningNotification());
            }
            mainHandler.postDelayed(this, 3000L);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        preferences = getSharedPreferences("usb_boost", MODE_PRIVATE);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_TEST_SPEED.equals(intent.getAction())) {
            requestSpeedTest();
            return START_NOT_STICKY;
        }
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
        capturedBytes.set(0L);
        previousDeviceRxBytes = TrafficStats.getTotalRxBytes();
        previousDeviceTxBytes = TrafficStats.getTotalTxBytes();
        previousDeviceSampleAt = System.currentTimeMillis();
        preferences.edit()
                .putLong("blocked_bytes", 0L)
                .putLong("sample_last_bytes", 0L)
                .apply();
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
            startStatisticsSampler();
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
        Notification notification = buildRunningNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildRunningNotification() {
        String[] frames = {"[■□□□]", "[□■□□]", "[□□■□]", "[□□□■]"};
        String frame = frames[notificationFrame++ % frames.length];
        PendingIntent openApp = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle("USB BOOST // NET GUARD ONLINE")
                .setContentText("PACKET FILTER " + frame + "  ::  LIVE")
                .setProgress(0, 0, true)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build();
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
                        capturedBytes.set(bytes);
                        long now = System.currentTimeMillis();
                        if (now - lastSave >= 1000L) {
                            preferences.edit().putLong("blocked_bytes", bytes).apply();
                            lastSave = now;
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                capturedBytes.set(bytes);
                preferences.edit().putLong("blocked_bytes", bytes).apply();
                recordTrafficSample();
            }
        }, "USBBoostPacketDropper");
        readerThread.start();
    }

    private void startStatisticsSampler() {
        statsScheduler = Executors.newSingleThreadScheduledExecutor();
        statsScheduler.scheduleAtFixedRate(() -> {
            recordTrafficSample();
            recordDeviceTrafficSample(System.currentTimeMillis());
        },
                5, 5, TimeUnit.SECONDS);
        mainHandler.removeCallbacks(notificationPulse);
        mainHandler.postDelayed(notificationPulse, 1200L);
        speedScheduler = Executors.newSingleThreadScheduledExecutor();
        speedScheduler.scheduleAtFixedRate(this::runSpeedTest,
                5, 5, TimeUnit.MINUTES);
    }

    private synchronized void recordTrafficSample() {
        long now = System.currentTimeMillis();
        long total = capturedBytes.get();
        long previous = preferences.getLong("sample_last_bytes", 0L);
        long delta = total >= previous ? total - previous : total;
        JSONArray history;
        try {
            history = new JSONArray(preferences.getString("traffic_history", "[]"));
        } catch (Exception ignored) {
            history = new JSONArray();
        }

        long cutoff = now - 5 * 60 * 1000L;
        JSONArray recent = new JSONArray();
        for (int i = 0; i < history.length(); i++) {
            JSONObject old = history.optJSONObject(i);
            if (old != null && old.optLong("t", 0L) >= cutoff) {
                recent.put(old);
            }
        }
        try {
            recent.put(new JSONObject().put("t", now).put("b", delta));
        } catch (JSONException ignored) {
        }
        while (recent.length() > 60) {
            recent.remove(0);
        }
        long lifetimeTotal = preferences.getLong("lifetime_blocked_bytes", 0L) + delta;
        JSONArray dailyHistory;
        try {
            dailyHistory = new JSONArray(
                    preferences.getString("blocked_daily_history", "[]"));
        } catch (Exception ignored) {
            dailyHistory = new JSONArray();
        }
        if (delta > 0) {
            String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(now));
            JSONArray updatedDailyHistory = new JSONArray();
            boolean foundToday = false;
            for (int i = 0; i < dailyHistory.length(); i++) {
                JSONObject entry = dailyHistory.optJSONObject(i);
                if (entry == null) {
                    continue;
                }
                if (day.equals(entry.optString("d"))) {
                    try {
                        updatedDailyHistory.put(new JSONObject()
                                .put("d", day)
                                .put("b", entry.optLong("b", 0L) + delta));
                    } catch (JSONException ignored) {
                    }
                    foundToday = true;
                } else {
                    updatedDailyHistory.put(entry);
                }
            }
            if (!foundToday) {
                try {
                    updatedDailyHistory.put(new JSONObject().put("d", day).put("b", delta));
                } catch (JSONException ignored) {
                }
            }
            dailyHistory = updatedDailyHistory;
        }

        preferences.edit()
                .putLong("sample_last_bytes", total)
                .putString("traffic_history", recent.toString())
                .putLong("lifetime_blocked_bytes", lifetimeTotal)
                .putString("blocked_daily_history", dailyHistory.toString())
                .apply();
    }

    private synchronized void recordDeviceTrafficSample(long now) {
        long currentRxBytes = TrafficStats.getTotalRxBytes();
        long currentTxBytes = TrafficStats.getTotalTxBytes();
        if (currentRxBytes < 0L || currentTxBytes < 0L) {
            preferences.edit()
                    .putLong("device_rx_bytes_per_second", 0L)
                    .putLong("device_tx_bytes_per_second", 0L)
                    .apply();
            return;
        }

        long elapsedMs = Math.max(1L, now - previousDeviceSampleAt);
        long received = previousDeviceRxBytes >= 0L && currentRxBytes >= previousDeviceRxBytes
                ? currentRxBytes - previousDeviceRxBytes : 0L;
        long sent = previousDeviceTxBytes >= 0L && currentTxBytes >= previousDeviceTxBytes
                ? currentTxBytes - previousDeviceTxBytes : 0L;
        long receivedPerSecond = received * 1000L / elapsedMs;
        long sentPerSecond = sent * 1000L / elapsedMs;

        JSONArray history;
        try {
            history = new JSONArray(preferences.getString("device_traffic_history", "[]"));
        } catch (Exception ignored) {
            history = new JSONArray();
        }
        long cutoff = now - 5 * 60 * 1000L;
        JSONArray recent = new JSONArray();
        for (int i = 0; i < history.length(); i++) {
            JSONObject sample = history.optJSONObject(i);
            if (sample != null && sample.optLong("t", 0L) >= cutoff) {
                recent.put(sample);
            }
        }
        try {
            recent.put(new JSONObject().put("t", now).put("rx", received).put("tx", sent));
        } catch (JSONException ignored) {
        }
        while (recent.length() > 60) {
            recent.remove(0);
        }

        previousDeviceRxBytes = currentRxBytes;
        previousDeviceTxBytes = currentTxBytes;
        previousDeviceSampleAt = now;
        preferences.edit()
                .putString("device_traffic_history", recent.toString())
                .putLong("device_rx_bytes_per_second", receivedPerSecond)
                .putLong("device_tx_bytes_per_second", sentPerSecond)
                .apply();
    }

    private void runSpeedTest() {
        if (!speedTestRunning.compareAndSet(false, true)) {
            return;
        }
        preferences.edit().putBoolean("speed_test_running", true).apply();
        runSpeedTestClaimed();
    }

    private void requestSpeedTest() {
        ScheduledExecutorService scheduler = speedScheduler;
        if (scheduler == null || scheduler.isShutdown()) {
            Toast.makeText(this, "Увімкни фільтр, щоб запустити тест.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!speedTestRunning.compareAndSet(false, true)) {
            Toast.makeText(this, "Тест уже виконується.", Toast.LENGTH_SHORT).show();
            return;
        }
        preferences.edit().putBoolean("speed_test_running", true).apply();
        try {
            scheduler.execute(this::runSpeedTestClaimed);
            Toast.makeText(this, "Тест мережі запущено · приблизно 250 KB.",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception exception) {
            speedTestRunning.set(false);
            preferences.edit().putBoolean("speed_test_running", false).apply();
            Toast.makeText(this, "Не вдалося запустити тест.", Toast.LENGTH_SHORT).show();
        }
    }

    private void runSpeedTestClaimed() {
        HttpURLConnection connection = null;
        long received = 0L;
        long responseLatencyMs = -1L;
        try {
            URL url = new URL("https://speed.cloudflare.com/__down?bytes=250000");
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(15000);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "USB-Boost-Android");
            connection.setRequestProperty("Accept-Encoding", "identity");
            long requestStartedAt = System.nanoTime();
            int responseCode = connection.getResponseCode();
            responseLatencyMs = Math.max(0L,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestStartedAt));
            recordLatencySample(System.currentTimeMillis(), responseLatencyMs);
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("Speed test endpoint did not return 200.");
            }
            long start = System.nanoTime();
            byte[] buffer = new byte[8192];
            try (InputStream input = connection.getInputStream()) {
                int count;
                while ((count = input.read(buffer)) != -1) {
                    received += count;
                }
            }
            long elapsedNanos = Math.max(1L, System.nanoTime() - start);
            long bytesPerSecond = (long) (received * 1_000_000_000.0 / elapsedNanos);
            preferences.edit()
                    .putLong("last_speed_bytes_per_second", bytesPerSecond)
                    .putLong("last_network_latency_ms", responseLatencyMs)
                    .putLong("last_speed_test_at", System.currentTimeMillis())
                    .putLong("speed_test_bytes_total",
                            preferences.getLong("speed_test_bytes_total", 0L) + received)
                    .putBoolean("last_speed_test_ok", received > 0)
                    .apply();
            if (bytesPerSecond >= 5_000_000L && bytesPerSecond <= 10_000_000L) {
                showSpeedAlertNotification(bytesPerSecond);
                mainHandler.postDelayed(this::showAirplaneReminderNotification, 5000L);
            }
        } catch (Exception exception) {
            preferences.edit()
                    .putLong("last_network_latency_ms", responseLatencyMs)
                    .putLong("last_speed_test_at", System.currentTimeMillis())
                    .putLong("speed_test_bytes_total",
                            preferences.getLong("speed_test_bytes_total", 0L) + received)
                    .putBoolean("last_speed_test_ok", false)
                    .apply();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
            speedTestRunning.set(false);
            preferences.edit().putBoolean("speed_test_running", false).apply();
        }
    }

    private synchronized void recordLatencySample(long timestamp, long latencyMs) {
        JSONArray history;
        try {
            history = new JSONArray(preferences.getString("latency_history", "[]"));
        } catch (Exception ignored) {
            history = new JSONArray();
        }
        long cutoff = timestamp - 5 * 60 * 60 * 1000L;
        JSONArray recent = new JSONArray();
        for (int i = 0; i < history.length(); i++) {
            JSONObject sample = history.optJSONObject(i);
            if (sample != null && sample.optLong("t", 0L) >= cutoff) {
                recent.put(sample);
            }
        }
        try {
            recent.put(new JSONObject().put("t", timestamp).put("ms", latencyMs));
        } catch (JSONException ignored) {
        }
        while (recent.length() > 60) {
            recent.remove(0);
        }
        preferences.edit().putString("latency_history", recent.toString()).apply();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "USB Boost firewall", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Shows when the local traffic filter is active.");
            NotificationChannel alerts = new NotificationChannel(
                    ALERT_CHANNEL_ID, "USB Boost speed alerts", NotificationManager.IMPORTANCE_HIGH);
            alerts.setDescription("Sounds when download speed is between 5 and 10 MB/s.");
            NotificationChannel reminders = new NotificationChannel(
                    QUIET_CHANNEL_ID, "USB Boost quiet reminders", NotificationManager.IMPORTANCE_LOW);
            reminders.setDescription("Quietly reminds you to switch airplane mode back off.");
            Uri sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            AudioAttributes audio = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            alerts.setSound(sound, audio);
            reminders.setSound(null, null);
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(channel);
            manager.createNotificationChannel(alerts);
            manager.createNotificationChannel(reminders);
        }
    }

    private void showSpeedAlertNotification(long bytesPerSecond) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        Intent openAirplaneSettings = new Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS);
        PendingIntent settingsPendingIntent = PendingIntent.getActivity(
                this, 1, openAirplaneSettings,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String speed = String.format(java.util.Locale.getDefault(), "%.2f",
                bytesPerSecond / 1_000_000.0);
        Notification notification = new Notification.Builder(this, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("USB Boost: швидкість " + speed + " МБ/с")
                .setContentText("Через 5 секунд буде тихе нагадування. Перемикай вручну.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "Швидкість потрапила в діапазон 5–10 МБ/с. Якщо вмикатимеш режим "
                                + "польоту, вимкни його назад вручну через 5 секунд."))
                .setAutoCancel(true)
                .addAction(android.R.drawable.ic_menu_manage,
                        "Режим польоту", settingsPendingIntent)
                .build();
        manager.notify(SPEED_NOTIFICATION_ID, notification);
    }

    private void showAirplaneReminderNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        Intent openAirplaneSettings = new Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS);
        PendingIntent settingsPendingIntent = PendingIntent.getActivity(
                this, 3, openAirplaneSettings,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, QUIET_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("USB Boost: минуло 5 секунд")
                .setContentText("Якщо режим польоту увімкнений — вимкни його вручну.")
                .setAutoCancel(true)
                .addAction(android.R.drawable.ic_menu_manage,
                        "Налаштування", settingsPendingIntent)
                .build();
        manager.notify(REMINDER_NOTIFICATION_ID, notification);
    }

    private void stopFirewall() {
        preferences.edit().putBoolean("filter_running", false).apply();
        stopTunnel();
        stopForeground(true);
        stopSelf();
    }

    private void stopTunnel() {
        stopping = true;
        if (statsScheduler != null) {
            statsScheduler.shutdownNow();
            statsScheduler = null;
        }
        mainHandler.removeCallbacks(notificationPulse);
        if (speedScheduler != null) {
            speedScheduler.shutdownNow();
            speedScheduler = null;
        }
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

