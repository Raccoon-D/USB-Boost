package dev.raccoond.usbboost;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private static final String PREFS = "usb_boost";
    private static final String PREF_BLOCKED = "blocked_packages";
    private static final int REQUEST_VPN = 41;
    private static final int REQUEST_INSTALL_PERMISSION = 42;
    private static final String RELEASE_API =
            "https://api.github.com/repos/Raccoon-D/USB-Boost/releases/latest";
    private static final String ACTIONS_BUILDS_URL =
            "https://github.com/Raccoon-D/USB-Boost/actions/workflows/android.yml";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences preferences;
    private TextView statusView;
    private TextView counterView;
    private TextView speedView;
    private TextView selectionHint;
    private TextView terminalView;
    private TextView lifetimeTotalView;
    private Button toggleButton;
    private LinearLayout appList;
    private TrafficChartView chartView;
    private TrafficChartView dailyChartView;
    private ObjectAnimator statusPulseAnimator;
    private final ArrayList<String> availablePackages = new ArrayList<>();
    private final ArrayList<String> terminalLines = new ArrayList<>();
    private boolean terminalInitialized;
    private boolean terminalLastRunning;
    private long lastTerminalLogAt;
    private int terminalFrame;
    private boolean checkingUpdate;

    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            refreshGraph();
            refreshDailyGraph();
            checkPendingDownload();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        buildScreen();
        populateApps();
        refreshStatus();
        requestNotificationPermissionIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(refreshTask);
        handler.post(refreshTask);

        if (preferences.getBoolean("waiting_install_permission", false)
                && canInstallPackages()) {
            preferences.edit().putBoolean("waiting_install_permission", false).apply();
            attemptInstall(preferences.getLong("update_download_id", -1L));
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refreshTask);
        stopStatusPulse();
        super.onPause();
    }

    private void buildScreen() {
        ScrollView screenScroll = new ScrollView(this);
        screenScroll.setFillViewport(false);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(18), dp(20), dp(16));
        page.setBackgroundColor(Color.rgb(5, 10, 8));

        TextView logo = makeText("USB BOOST", 30, 0xFF39FF88, true, true);
        logo.setLetterSpacing(0.12f);
        page.addView(logo, matchWrap());

        TextView subtitle = makeText("NET_GUARD  //  LOCAL VPN  //  TERMINAL MODE", 11,
                0xFF8DAE9A, true, false);
        LinearLayout.LayoutParams subtitleParams = matchWrap();
        subtitleParams.topMargin = dp(4);
        page.addView(subtitle, subtitleParams);

        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(15), dp(14), dp(15), dp(14));
        statusCard.setBackground(rounded(0xFF0B1710, 0xFF245C37));
        LinearLayout.LayoutParams cardParams = matchWrap();
        cardParams.topMargin = dp(18);
        page.addView(statusCard, cardParams);

        statusView = makeText("ФІЛЬТР ВИМКНЕНО", 16, 0xFFFFD166, true, true);
        statusCard.addView(statusView, matchWrap());
        counterView = makeText("Заблоковано: 0 B", 13, 0xFFD6E7DB, true, false);
        LinearLayout.LayoutParams counterParams = matchWrap();
        counterParams.topMargin = dp(8);
        statusCard.addView(counterView, counterParams);
        speedView = makeText("ШВИДКІСТЬ: перший тест через 5 хв", 12,
                0xFF8DAE9A, true, false);
        LinearLayout.LayoutParams speedParams = matchWrap();
        speedParams.topMargin = dp(6);
        statusCard.addView(speedView, speedParams);

        terminalView = makeText("USBBOOST@ANDROID:~$ boot --wait", 10,
                0xFF39FF88, true, false);
        terminalView.setPadding(dp(9), dp(7), dp(9), dp(7));
        terminalView.setMaxLines(4);
        terminalView.setBackground(rounded(0xFF06100A, 0xFF183E27));
        LinearLayout.LayoutParams terminalParams = matchWrap();
        terminalParams.height = dp(64);
        terminalParams.topMargin = dp(10);
        statusCard.addView(terminalView, terminalParams);

        TextView graphTitle = makeText("LIVE TRACE  //  ОСТАННІ 5 ХВ", 12,
                0xFF39FF88, true, true);
        LinearLayout.LayoutParams graphTitleParams = matchWrap();
        graphTitleParams.topMargin = dp(14);
        page.addView(graphTitle, graphTitleParams);

        chartView = new TrafficChartView(this);
        chartView.setBackground(rounded(0xFF0B1710, 0xFF245C37));
        LinearLayout.LayoutParams graphParams = matchWrap();
        graphParams.height = dp(92);
        graphParams.topMargin = dp(6);
        page.addView(chartView, graphParams);

        TextView dailyGraphTitle = makeText("ARCHIVE  //  DROP ЗА ОСТАННІ 30 ДНІВ", 12,
                0xFF39FF88, true, true);
        LinearLayout.LayoutParams dailyTitleParams = matchWrap();
        dailyTitleParams.topMargin = dp(12);
        page.addView(dailyGraphTitle, dailyTitleParams);

        lifetimeTotalView = makeText("> TOTAL BLOCKED: 0 B", 11,
                0xFFD6E7DB, true, true);
        LinearLayout.LayoutParams lifetimeParams = matchWrap();
        lifetimeParams.topMargin = dp(4);
        page.addView(lifetimeTotalView, lifetimeParams);

        dailyChartView = new TrafficChartView(this);
        dailyChartView.setLabels("30 ДНІВ", "СЬОГОДНІ",
                "ІСТОРІЯ НАКОПИЧУЄТЬСЯ ПІД ЧАС ФІЛЬТРА");
        dailyChartView.setBackground(rounded(0xFF0B1710, 0xFF245C37));
        LinearLayout.LayoutParams dailyGraphParams = matchWrap();
        dailyGraphParams.height = dp(92);
        dailyGraphParams.topMargin = dp(6);
        page.addView(dailyChartView, dailyGraphParams);

        toggleButton = makeButton("УВІМКНУТИ ФІЛЬТР", true);
        LinearLayout.LayoutParams toggleParams = matchWrap();
        toggleParams.topMargin = dp(16);
        page.addView(toggleButton, toggleParams);
        toggleButton.setOnClickListener(view -> toggleFilter());

        Button tetherSettingsButton = makeButton("НАЛАШТУВАННЯ USB-МОДЕМА", false);
        LinearLayout.LayoutParams tetherSettingsParams = matchWrap();
        tetherSettingsParams.topMargin = dp(8);
        page.addView(tetherSettingsButton, tetherSettingsParams);
        tetherSettingsButton.setOnClickListener(view -> openTetherSettings());

        TextView section = makeText("PROCESS FILTER  //  ВИБЕРИ ПРОГРАМИ", 13,
                0xFF39FF88, true, true);
        LinearLayout.LayoutParams sectionParams = matchWrap();
        sectionParams.topMargin = dp(20);
        page.addView(section, sectionParams);

        selectionHint = makeText("Поки не вибрано жодної програми.", 12,
                0xFF8DAE9A, false, false);
        LinearLayout.LayoutParams hintParams = matchWrap();
        hintParams.topMargin = dp(5);
        page.addView(selectionHint, hintParams);

        Button selectAllButton = makeButton("ВИБРАТИ ВСІ ПРОГРАМИ", false);
        LinearLayout.LayoutParams selectAllParams = matchWrap();
        selectAllParams.topMargin = dp(8);
        page.addView(selectAllButton, selectAllParams);
        selectAllButton.setOnClickListener(view -> selectAllApps());

        appList = new LinearLayout(this);
        appList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams appListParams = matchWrap();
        appListParams.topMargin = dp(8);
        page.addView(appList, appListParams);

        Button updateButton = makeButton("ПЕРЕВІРИТИ ОНОВЛЕННЯ", false);
        LinearLayout.LayoutParams updateParams = matchWrap();
        updateParams.topMargin = dp(10);
        page.addView(updateButton, updateParams);
        updateButton.setOnClickListener(view -> checkForUpdate());

        TextView note = makeText(
                "Фільтр зупиняє інтернет лише у вибраних програмах телефону. "
                        + "Графік рахує перехоплені пакети — це оцінка, не точна економія. "
                        + "Швидкість мережі оператора він не збільшує. "
                        + "При 5–10 МБ/с буде звукове сповіщення; режим польоту вимикай вручну "
                        + "після 5 секунд. USB-модем також потрібно ввімкнути в налаштуваннях. "
                        + "Швидкий тест: 250 KB кожні 5 хв (~72 MB/день без перерв).",
                11, 0xFF8DAE9A, false, false);
        LinearLayout.LayoutParams noteParams = matchWrap();
        noteParams.topMargin = dp(10);
        page.addView(note, noteParams);

        screenScroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(screenScroll);
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 43);
        }
    }

    private void openTetherSettings() {
        Intent settings = new Intent(Settings.ACTION_WIRELESS_SETTINGS);
        try {
            startActivity(settings);
        } catch (Exception ignored) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void populateApps() {
        appList.removeAllViews();
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN);
        launcherIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> results = getPackageManager().queryIntentActivities(launcherIntent, 0);
        Set<String> selected = selectedPackages();
        List<AppRow> rows = new ArrayList<>();
        availablePackages.clear();

        for (ResolveInfo result : results) {
            if (result.activityInfo == null || result.activityInfo.applicationInfo == null) {
                continue;
            }
            String packageName = result.activityInfo.packageName;
            if (packageName == null || packageName.equals(getPackageName())) {
                continue;
            }
            String label = result.loadLabel(getPackageManager()).toString();
            rows.add(new AppRow(label, packageName));
        }

        Collator collator = Collator.getInstance(Locale.getDefault());
        Collections.sort(rows, Comparator.comparing(row -> row.label, collator));
        if (rows.isEmpty()) {
            TextView empty = makeText("Не вдалося знайти програми.", 13, 0xFFD6E7DB,
                    false, false);
            appList.addView(empty, matchWrap());
            return;
        }

        Set<String> added = new HashSet<>();
        for (AppRow row : rows) {
            if (!added.add(row.packageName)) {
                continue;
            }
            availablePackages.add(row.packageName);
            CheckBox checkBox = new CheckBox(this);
            checkBox.setText(row.label + "\n" + row.packageName);
            checkBox.setTextColor(0xFFE4F2E8);
            checkBox.setTextSize(13);
            checkBox.setPadding(dp(4), dp(7), dp(4), dp(7));
            checkBox.setButtonTintList(ColorStateList.valueOf(0xFF39FF88));
            checkBox.setChecked(selected.contains(row.packageName));
            checkBox.setOnCheckedChangeListener((button, checked) -> {
                Set<String> updated = selectedPackages();
                if (checked) {
                    updated.add(row.packageName);
                } else {
                    updated.remove(row.packageName);
                }
                preferences.edit().putStringSet(PREF_BLOCKED, updated).apply();
                refreshStatus();
            });
            appList.addView(checkBox, matchWrap());
        }
        refreshStatus();
    }

    private void selectAllApps() {
        if (availablePackages.isEmpty()) {
            Toast.makeText(this, "Не знайшов програм для вибору.", Toast.LENGTH_SHORT).show();
            return;
        }
        preferences.edit().putStringSet(PREF_BLOCKED,
                new HashSet<>(availablePackages)).apply();
        populateApps();
        Toast.makeText(this, "Вибрано всі показані програми: "
                + availablePackages.size(), Toast.LENGTH_SHORT).show();
    }

    private void toggleFilter() {
        if (preferences.getBoolean("filter_running", false)) {
            Intent stop = new Intent(this, TrafficBlockerService.class);
            stop.setAction(TrafficBlockerService.ACTION_STOP);
            startService(stop);
            return;
        }

        if (selectedPackages().isEmpty()) {
            Toast.makeText(this, "Спочатку вибери хоча б одну програму.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) {
            startActivityForResult(prepare, REQUEST_VPN);
        } else {
            startFiltering();
        }
    }

    private void startFiltering() {
        ArrayList<String> packages = new ArrayList<>(selectedPackages());
        if (packages.isEmpty()) {
            Toast.makeText(this, "Спочатку вибери програми для блокування.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent start = new Intent(this, TrafficBlockerService.class);
        start.setAction(TrafficBlockerService.ACTION_START);
        start.putStringArrayListExtra(TrafficBlockerService.EXTRA_PACKAGES, packages);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(start);
        } else {
            startService(start);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VPN) {
            if (resultCode == RESULT_OK) {
                startFiltering();
            } else {
                Toast.makeText(this, "Без дозволу VPN фільтр не запуститься.", Toast.LENGTH_LONG)
                        .show();
            }
        } else if (requestCode == REQUEST_INSTALL_PERMISSION) {
            preferences.edit().putBoolean("waiting_install_permission", false).apply();
            if (canInstallPackages()) {
                attemptInstall(preferences.getLong("update_download_id", -1L));
            } else {
                Toast.makeText(this, "Дозволь встановлення для USB Boost у налаштуваннях.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void refreshStatus() {
        if (statusView == null) {
            return;
        }
        boolean running = preferences.getBoolean("filter_running", false);
        statusView.setText(running ? "ФІЛЬТР АКТИВНИЙ" : "ФІЛЬТР ВИМКНЕНО");
        statusView.setTextColor(running ? 0xFF39FF88 : 0xFFFFD166);
        updateStatusPulse(running);
        toggleButton.setText(running ? "ЗУПИНИТИ ФІЛЬТР" : "УВІМКНУТИ ФІЛЬТР");
        long bytes = preferences.getLong("blocked_bytes", 0L);
        long lifetimeBytes = preferences.getLong("lifetime_blocked_bytes", bytes);
        counterView.setText("TOTAL PACKET DROP: " + formatBytes(lifetimeBytes));
        if (lifetimeTotalView != null) {
            lifetimeTotalView.setText("> ALL-TIME BLOCKED :: " + formatBytes(lifetimeBytes));
        }
        long speed = preferences.getLong("last_speed_bytes_per_second", -1L);
        long lastSpeedTestAt = preferences.getLong("last_speed_test_at", 0L);
        long testBytes = preferences.getLong("speed_test_bytes_total", 0L);
        if (lastSpeedTestAt == 0L) {
            speedView.setText(running
                    ? "ШВИДКІСТЬ: перший тест через 5 хв"
                    : "ШВИДКІСТЬ: увімкни фільтр для тесту");
        } else if (!preferences.getBoolean("last_speed_test_ok", false)) {
            speedView.setText("ШВИДКІСТЬ: останній тест не вдався  ·  дані: "
                    + formatBytes(testBytes));
        } else {
            speedView.setText(String.format(Locale.getDefault(),
                    "ЗАВАНТАЖЕННЯ: %.2f MB/s  ·  тестові дані: %s",
                    speed / 1_000_000.0, formatBytes(testBytes)));
        }
        int selected = selectedPackages().size();
        selectionHint.setText(selected == 0
                ? "Поки не вибрано жодної програми."
                : "Вибрано програм: " + selected
                        + (running ? "  ·  зміни застосуються після перезапуску фільтра." : ""));
        refreshTerminal(running, bytes, selected);
    }

    private void refreshGraph() {
        if (chartView == null) {
            return;
        }
        ArrayList<Long> samples = new ArrayList<>();
        long cutoff = System.currentTimeMillis() - 5 * 60 * 1000L;
        try {
            JSONArray history = new JSONArray(preferences.getString("traffic_history", "[]"));
            for (int i = 0; i < history.length(); i++) {
                JSONObject sample = history.optJSONObject(i);
                if (sample != null && sample.optLong("t", 0L) >= cutoff) {
                    samples.add(sample.optLong("b", 0L));
                }
            }
        } catch (Exception ignored) {
        }
        chartView.setSamples(samples);
    }

    private void refreshDailyGraph() {
        if (dailyChartView == null) {
            return;
        }
        Map<String, Long> totalsByDay = new HashMap<>();
        try {
            JSONArray history = new JSONArray(
                    preferences.getString("blocked_daily_history", "[]"));
            for (int i = 0; i < history.length(); i++) {
                JSONObject entry = history.optJSONObject(i);
                if (entry != null) {
                    totalsByDay.put(entry.optString("d"), entry.optLong("b", 0L));
                }
            }
        } catch (Exception ignored) {
        }

        SimpleDateFormat formatter = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        Calendar day = Calendar.getInstance();
        ArrayList<Long> dailySamples = new ArrayList<>();
        for (int ago = 29; ago >= 0; ago--) {
            Calendar sampleDay = (Calendar) day.clone();
            sampleDay.add(Calendar.DAY_OF_YEAR, -ago);
            String key = formatter.format(new Date(sampleDay.getTimeInMillis()));
            dailySamples.add(totalsByDay.getOrDefault(key, 0L));
        }
        dailyChartView.setSamples(dailySamples);
    }

    private void refreshTerminal(boolean running, long sessionBytes, int selectedApps) {
        if (terminalView == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!terminalInitialized) {
            terminalLines.add("> BOOT :: USBBOOST / NET_GUARD");
            terminalLines.add(running
                    ? "> VPN_TUNNEL :: ACTIVE"
                    : "> WAITING :: FILTER START");
            terminalLastRunning = running;
            terminalInitialized = true;
            lastTerminalLogAt = now;
        } else if (terminalLastRunning != running) {
            terminalLines.add(running
                    ? "> VPN_TUNNEL :: ACTIVE | APPS=" + selectedApps
                    : "> VPN_TUNNEL :: STOPPED");
            terminalLastRunning = running;
            lastTerminalLogAt = now;
        } else if (running && now - lastTerminalLogAt >= 5000L) {
            terminalLines.add("> PACKET_DROP :: " + formatBytes(sessionBytes));
            lastTerminalLogAt = now;
        }
        while (terminalLines.size() > 3) {
            terminalLines.remove(0);
        }

        String[] frames = {"[####....]", "[.####...]", "[..####..]", "[...####.]"};
        StringBuilder output = new StringBuilder();
        for (String line : terminalLines) {
            output.append(line).append('\n');
        }
        output.append("usbboost@android:~$ filter ")
                .append(running ? "--live " + frames[terminalFrame++ % frames.length] : "--idle ▌");
        terminalView.setText(output.toString());
    }

    private void updateStatusPulse(boolean running) {
        if (running && statusPulseAnimator == null) {
            statusPulseAnimator = ObjectAnimator.ofFloat(statusView, "alpha", 1f, 0.48f, 1f);
            statusPulseAnimator.setDuration(1300L);
            statusPulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
            statusPulseAnimator.start();
        } else if (!running) {
            stopStatusPulse();
        }
    }

    private void stopStatusPulse() {
        if (statusPulseAnimator != null) {
            statusPulseAnimator.cancel();
            statusPulseAnimator = null;
        }
        if (statusView != null) {
            statusView.setAlpha(1f);
        }
    }

    private Set<String> selectedPackages() {
        Set<String> saved = preferences.getStringSet(PREF_BLOCKED, Collections.emptySet());
        return new HashSet<>(saved);
    }

    private void checkForUpdate() {
        if (checkingUpdate) {
            return;
        }
        checkingUpdate = true;
        Toast.makeText(this, "Перевіряю GitHub Releases…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(RELEASE_API).openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                connection.setRequestProperty("User-Agent", "USB-Boost-Android");
                int response = connection.getResponseCode();
                if (response == 404) {
                    runOnUiThread(this::showNoReleaseAvailable);
                    return;
                }
                if (response != HttpURLConnection.HTTP_OK) {
                    throw new IllegalStateException("GitHub відповів кодом " + response);
                }
                StringBuilder body = new StringBuilder();
                try (InputStream stream = connection.getInputStream();
                     BufferedReader reader = new BufferedReader(
                             new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        body.append(line);
                    }
                }

                JSONObject release = new JSONObject(body.toString());
                String tag = release.optString("tag_name", "");
                String current = BuildConfig.VERSION_NAME;
                if (compareVersions(tag, current) <= 0) {
                    runOnUiThread(() -> showUpdateMessage("У тебе вже актуальна версія."));
                    return;
                }

                JSONArray assets = release.optJSONArray("assets");
                String apkUrl = null;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.optJSONObject(i);
                        if (asset != null && "usb-boost.apk".equals(asset.optString("name"))) {
                            apkUrl = asset.optString("browser_download_url", null);
                            break;
                        }
                    }
                }
                if (apkUrl == null || apkUrl.isEmpty()) {
                    runOnUiThread(() -> showUpdateMessage(
                            "Знайшов версію " + tag + ", але APK ще не прикріплений."));
                    return;
                }
                String finalApkUrl = apkUrl;
                runOnUiThread(() -> new AlertDialog.Builder(this)
                        .setTitle("Доступна версія " + tag)
                        .setMessage("Завантажити APK і відкрити системне встановлення?")
                        .setNegativeButton("Пізніше", null)
                        .setPositiveButton("Завантажити", (dialog, which) ->
                                enqueueUpdate(finalApkUrl, tag))
                        .show());
            } catch (Exception exception) {
                runOnUiThread(() -> showUpdateMessage(
                        "Не вдалося перевірити оновлення. Перевір інтернет і спробуй ще раз."));
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
                runOnUiThread(() -> checkingUpdate = false);
            }
        }, "USBBoostUpdater").start();
    }

    private void enqueueUpdate(String apkUrl, String tag) {
        Uri uri = Uri.parse(apkUrl);
        if (!"https".equals(uri.getScheme())
                || !"github.com".equals(uri.getHost())
                || !apkUrl.contains("/Raccoon-D/USB-Boost/releases/download/")) {
            showUpdateMessage("Посилання на APK не пройшло перевірку.");
            return;
        }
        try {
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            DownloadManager.Request request = new DownloadManager.Request(uri);
            request.setTitle("USB Boost " + tag);
            request.setDescription("Завантаження оновлення");
            request.setMimeType("application/vnd.android.package-archive");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                request.setAllowedOverMetered(true);
            }
            request.setAllowedOverRoaming(false);
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS,
                    "usb-boost-" + tag.replaceAll("[^A-Za-z0-9._-]", "") + ".apk");
            long id = manager.enqueue(request);
            preferences.edit()
                    .putLong("update_download_id", id)
                    .putBoolean("update_installer_opened", false)
                    .putBoolean("waiting_install_permission", false)
                    .apply();
            Toast.makeText(this, "Завантажую APK. Залиш USB Boost відкритим.",
                    Toast.LENGTH_LONG).show();
        } catch (Exception exception) {
            showUpdateMessage("Не вдалося почати завантаження APK.");
        }
    }

    private void checkPendingDownload() {
        long id = preferences.getLong("update_download_id", -1L);
        if (id < 0 || preferences.getBoolean("update_installer_opened", false)
                || preferences.getBoolean("waiting_install_permission", false)) {
            return;
        }
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        try (Cursor cursor = manager.query(new DownloadManager.Query().setFilterById(id))) {
            if (cursor == null || !cursor.moveToFirst()) {
                return;
            }
            int status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            if (status == DownloadManager.STATUS_SUCCESSFUL) {
                attemptInstall(id);
            } else if (status == DownloadManager.STATUS_FAILED) {
                preferences.edit().putLong("update_download_id", -1L).apply();
                Toast.makeText(this, "Завантаження APK не вдалося.", Toast.LENGTH_LONG).show();
            }
        } catch (Exception ignored) {
        }
    }

    private void attemptInstall(long id) {
        if (id < 0 || preferences.getBoolean("update_installer_opened", false)) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstallPackages()) {
            if (preferences.getBoolean("waiting_install_permission", false)) {
                return;
            }
            preferences.edit().putBoolean("waiting_install_permission", true).apply();
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(settings, REQUEST_INSTALL_PERMISSION);
            return;
        }
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        Uri apk = manager.getUriForDownloadedFile(id);
        if (apk == null) {
            return;
        }
        Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE);
        install.setData(apk);
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            preferences.edit().putBoolean("update_installer_opened", true).apply();
            startActivity(install);
        } catch (Exception exception) {
            preferences.edit().putBoolean("update_installer_opened", false).apply();
            showUpdateMessage("Android не зміг відкрити встановлення APK.");
        }
    }

    private boolean canInstallPackages() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                || getPackageManager().canRequestPackageInstalls();
    }

    private int compareVersions(String first, String second) {
        String[] left = first.replaceFirst("^[vV]", "").split("[^0-9]+");
        String[] right = second.replaceFirst("^[vV]", "").split("[^0-9]+");
        int length = Math.max(left.length, right.length);
        for (int i = 0; i < length; i++) {
            long a = i < left.length && !left[i].isEmpty() ? parseNumber(left[i]) : 0;
            long b = i < right.length && !right[i].isEmpty() ? parseNumber(right[i]) : 0;
            if (a != b) {
                return Long.compare(a, b);
            }
        }
        return 0;
    }

    private long parseNumber(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private void showUpdateMessage(String message) {
        new AlertDialog.Builder(this)
                .setTitle("USB Boost")
                .setMessage(message)
                .setPositiveButton("Гаразд", null)
                .show();
    }

    private void showNoReleaseAvailable() {
        new AlertDialog.Builder(this)
                .setTitle("Релізу поки немає")
                .setMessage("Тестовий APK можна завантажити зі сторінки збірок GitHub. "
                        + "Обери останню успішну збірку, відкрий Artifacts і завантаж "
                        + "USB-Boost-debug.zip. Після розпакування відкрий APK-файл.")
                .setNegativeButton("Закрити", null)
                .setPositiveButton("Відкрити збірки", (dialog, which) -> {
                    Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(ACTIONS_BUILDS_URL));
                    try {
                        startActivity(browser);
                    } catch (Exception exception) {
                        showUpdateMessage("Не вдалося відкрити сторінку збірок.");
                    }
                })
                .show();
    }

    private String formatBytes(long value) {
        if (value < 1024) {
            return value + " B";
        }
        if (value < 1024L * 1024L) {
            return String.format(Locale.getDefault(), "%.1f KiB", value / 1024.0);
        }
        return String.format(Locale.getDefault(), "%.1f MiB",
                value / (1024.0 * 1024.0));
    }

    private TextView makeText(String value, int size, int color, boolean mono, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(mono ? Typeface.MONOSPACE : Typeface.DEFAULT,
                bold ? Typeface.BOLD : Typeface.NORMAL);
        return text;
    }

    private Button makeButton(String value, boolean primary) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        button.setTextColor(primary ? 0xFF06110A : 0xFF39FF88);
        button.setPadding(dp(14), dp(8), dp(14), dp(8));
        button.setBackground(rounded(primary ? 0xFF39FF88 : 0xFF0B1710,
                primary ? 0xFF39FF88 : 0xFF245C37));
        return button;
    }

    private GradientDrawable rounded(int fill, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(12));
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static class AppRow {
        final String label;
        final String packageName;

        AppRow(String label, String packageName) {
            this.label = label;
            this.packageName = packageName;
        }
    }
}

