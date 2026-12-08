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
import android.content.pm.PackageInstaller;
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
import android.view.View;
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
import java.io.File;
import java.io.FileOutputStream;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {
    private static final String PREFS = "usb_boost";
    private static final String PREF_BLOCKED = "blocked_packages";
    private static final int REQUEST_VPN = 41;
    private static final int REQUEST_INSTALL_PERMISSION = 42;
    private static final int REQUEST_INSTALL_APK = 44;
    private static final String RELEASE_API =
            "https://api.github.com/repos/Raccoon-D/USB-Boost/releases/latest";
    private static final String ACTIONS_RUNS_API =
            "https://api.github.com/repos/Raccoon-D/USB-Boost/actions/runs"
                    + "?branch=main&status=completed&per_page=10";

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
    private TrafficChartView throughputChartView;
    private TrafficChartView latencyChartView;
    private TrafficChartView dailyChartView;
    private TextView throughputRateView;
    private View systemSection;
    private View networkSection;
    private View appsSection;
    private ObjectAnimator statusPulseAnimator;
    private final ArrayList<String> availablePackages = new ArrayList<>();
    private final ArrayList<String> terminalLines = new ArrayList<>();
    private boolean terminalInitialized;
    private boolean terminalLastRunning;
    private long lastTerminalLogAt;
    private long lastChartsUpdatedAt;
    private int terminalFrame;
    private boolean checkingUpdate;
    private volatile boolean extractingUpdate;

    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            long now = System.currentTimeMillis();
            if (now - lastChartsUpdatedAt >= 5000L) {
                refreshGraph();
                    refreshThroughputGraph();
                refreshLatencyGraph();
                refreshDailyGraph();
                lastChartsUpdatedAt = now;
            }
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
            preferences.edit()
                    .putBoolean("waiting_install_permission", false)
                    .putBoolean("update_install_permission_denied", false)
                    .apply();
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

        TextView subtitle = makeText("root@usbboost:~$ status --live  //  ANDROID NET CONSOLE", 11,
                0xFF8DAE9A, true, false);
        LinearLayout.LayoutParams subtitleParams = matchWrap();
        subtitleParams.topMargin = dp(4);
        page.addView(subtitle, subtitleParams);

        LinearLayout menuBar = new LinearLayout(this);
        menuBar.setOrientation(LinearLayout.HORIZONTAL);
        menuBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        menuBar.setBackground(rounded(0xFF06100A, 0xFF245C37));
        LinearLayout.LayoutParams menuParams = matchWrap();
        menuParams.topMargin = dp(10);
        page.addView(menuBar, menuParams);
        Button systemTab = makeButton("01:SYS", false);
        Button networkTab = makeButton("02:NET", false);
        Button appsTab = makeButton("03:APPS", false);
        addMenuTab(menuBar, systemTab);
        addMenuTab(menuBar, networkTab);
        addMenuTab(menuBar, appsTab);
        systemTab.setOnClickListener(view -> scrollToSection(screenScroll, systemSection));
        networkTab.setOnClickListener(view -> scrollToSection(screenScroll, networkSection));
        appsTab.setOnClickListener(view -> scrollToSection(screenScroll, appsSection));

        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(15), dp(14), dp(15), dp(14));
        statusCard.setBackground(rounded(0xFF0B1710, 0xFF245C37));
        LinearLayout.LayoutParams cardParams = matchWrap();
        cardParams.topMargin = dp(18);
        page.addView(statusCard, cardParams);
        systemSection = statusCard;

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

        TextView graphTitle = makeText("root@usbboost:~$ netstat --blocked", 12,
                0xFF39FF88, true, true);
        LinearLayout.LayoutParams graphTitleParams = matchWrap();
        graphTitleParams.topMargin = dp(14);
        page.addView(graphTitle, graphTitleParams);
        networkSection = graphTitle;

        chartView = new TrafficChartView(this);
        chartView.setBackground(rounded(0xFF0B1710, 0xFF245C37));
        LinearLayout.LayoutParams graphParams = matchWrap();
        graphParams.height = dp(92);
        graphParams.topMargin = dp(6);
        page.addView(chartView, graphParams);

        TextView throughputTitle = makeText("root@usbboost:~$ netstat --device-io", 12,
                0xFF39FF88, true, true);
        LinearLayout.LayoutParams throughputTitleParams = matchWrap();
        throughputTitleParams.topMargin = dp(12);
        page.addView(throughputTitle, throughputTitleParams);

        throughputChartView = new TrafficChartView(this);
        throughputChartView.setLabels("5 ХВ", "ЗАРАЗ", "ЛІЧИЛЬНИКИ НЕДОСТУПНІ");
        throughputChartView.setBackground(rounded(0xFF0B1710, 0xFF245C37));
        LinearLayout.LayoutParams throughputGraphParams = matchWrap();
        throughputGraphParams.height = dp(92);
        throughputGraphParams.topMargin = dp(6);
        page.addView(throughputChartView, throughputGraphParams);

        throughputRateView = makeText("↓ RX 0 B/s     ↑ TX 0 B/s", 11,
                0xFF8DAE9A, true, true);
        LinearLayout.LayoutParams throughputRateParams = matchWrap();
        throughputRateParams.topMargin = dp(4);
        page.addView(throughputRateView, throughputRateParams);

        TextView latencyTitle = makeText("RESPONSE TRACE  //  ВІДГУК ЗА 5 ГОДИН", 12,
                0xFF39FF88, true, true);
        LinearLayout.LayoutParams latencyTitleParams = matchWrap();
        latencyTitleParams.topMargin = dp(12);
        page.addView(latencyTitle, latencyTitleParams);

        latencyChartView = new TrafficChartView(this);
        latencyChartView.setLabels("5 ГОД", "ЗАРАЗ", "ЧЕКАЮ ПЕРШОГО ТЕСТУ");
        latencyChartView.setBackground(rounded(0xFF0B1710, 0xFF245C37));
        LinearLayout.LayoutParams latencyGraphParams = matchWrap();
        latencyGraphParams.height = dp(82);
        latencyGraphParams.topMargin = dp(6);
        page.addView(latencyChartView, latencyGraphParams);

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

        Button testNowButton = makeButton("ТЕСТ МЕРЕЖІ ЗАРАЗ", false);
        LinearLayout.LayoutParams testNowParams = matchWrap();
        testNowParams.topMargin = dp(8);
        page.addView(testNowButton, testNowParams);
        testNowButton.setOnClickListener(view -> runNetworkTestNow());

        Button networkTipsButton = makeButton("ПОРАДИ ДЛЯ СТАБІЛЬНОЇ МЕРЕЖІ", false);
        LinearLayout.LayoutParams networkTipsParams = matchWrap();
        networkTipsParams.topMargin = dp(8);
        page.addView(networkTipsButton, networkTipsParams);
        networkTipsButton.setOnClickListener(view -> showNetworkTips());

        TextView section = makeText("root@usbboost:~$ ps --select-apps", 13,
                0xFF39FF88, true, true);
        LinearLayout.LayoutParams sectionParams = matchWrap();
        sectionParams.topMargin = dp(20);
        page.addView(section, sectionParams);
        appsSection = section;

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
                        + "RX/TX — загальні лічильники телефона, не лише USB-модем. "
                        + "Графік блокування рахує перехоплені пакети, це не точна економія. "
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

    private void runNetworkTestNow() {
        if (!preferences.getBoolean("filter_running", false)) {
            showUpdateMessage("Спочатку увімкни фільтр. Тест завантажить приблизно 250 KB.");
            return;
        }
        Intent test = new Intent(this, TrafficBlockerService.class);
        test.setAction(TrafficBlockerService.ACTION_TEST_SPEED);
        try {
            startService(test);
        } catch (Exception exception) {
            showUpdateMessage("Не вдалося запустити тест мережі.");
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
            if (canInstallPackages()) {
                preferences.edit()
                        .putBoolean("waiting_install_permission", false)
                        .putBoolean("update_install_permission_denied", false)
                        .apply();
                attemptInstall(preferences.getLong("update_download_id", -1L));
            } else {
                preferences.edit()
                        .putBoolean("waiting_install_permission", false)
                        .putBoolean("update_install_permission_denied", true)
                        .apply();
                Toast.makeText(this, "Дозволь встановлення для USB Boost у налаштуваннях.",
                        Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQUEST_INSTALL_APK) {
            if (resultCode == RESULT_OK) {
                Toast.makeText(this, "Встановлення оновлення завершено.",
                        Toast.LENGTH_LONG).show();
            } else {
                int status = data == null ? -1
                        : data.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
                String detail = data == null ? null
                        : data.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                String explanation;
                if (status == PackageInstaller.STATUS_FAILURE_CONFLICT) {
                    explanation = "APK конфліктує з уже встановленою версією. Часто це "
                            + "означає інший ключ підпису.";
                } else if (status == PackageInstaller.STATUS_FAILURE_INVALID) {
                    explanation = "Android вважає APK некоректним або підписаним іншим ключем.";
                } else {
                    explanation = "Android не завершив встановлення.";
                }
                if (detail != null && !detail.trim().isEmpty()) {
                    explanation += " Деталі: " + detail;
                } else {
                    explanation += " Код Android: " + resultCode + ".";
                }
                showUpdateMessage(explanation);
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
        if (throughputRateView != null) {
            long rxRate = preferences.getLong("device_rx_bytes_per_second", 0L);
            long txRate = preferences.getLong("device_tx_bytes_per_second", 0L);
            throughputRateView.setText("↓ RX " + formatBytes(rxRate) + "/s"
                    + "     ↑ TX " + formatBytes(txRate) + "/s");
        }
        if (lifetimeTotalView != null) {
            lifetimeTotalView.setText("> ALL-TIME BLOCKED :: " + formatBytes(lifetimeBytes));
        }
        long speed = preferences.getLong("last_speed_bytes_per_second", -1L);
        long responseLatency = preferences.getLong("last_network_latency_ms", -1L);
        long lastSpeedTestAt = preferences.getLong("last_speed_test_at", 0L);
        long testBytes = preferences.getLong("speed_test_bytes_total", 0L);
        if (preferences.getBoolean("speed_test_running", false)) {
            speedView.setText("ТЕСТ МЕРЕЖІ: завантажую близько 250 KB…");
        } else if (lastSpeedTestAt == 0L) {
            speedView.setText(running
                    ? "ШВИДКІСТЬ: перший тест через 5 хв"
                    : "ШВИДКІСТЬ: увімкни фільтр для тесту");
        } else if (!preferences.getBoolean("last_speed_test_ok", false)) {
            speedView.setText("ШВИДКІСТЬ: тест не вдався  ·  відгук: "
                    + (responseLatency >= 0 ? responseLatency + " ms" : "немає")
                    + "  ·  дані: " + formatBytes(testBytes));
        } else {
            speedView.setText(String.format(Locale.getDefault(),
                    "ЗАВАНТАЖЕННЯ: %.2f MB/s  ·  відгук: %d ms  ·  дані тесту: %s",
                    speed / 1_000_000.0, responseLatency, formatBytes(testBytes)));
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

    private void refreshThroughputGraph() {
        if (throughputChartView == null) {
            return;
        }
        ArrayList<Long> received = new ArrayList<>();
        ArrayList<Long> sent = new ArrayList<>();
        long cutoff = System.currentTimeMillis() - 5 * 60 * 1000L;
        try {
            JSONArray history = new JSONArray(
                    preferences.getString("device_traffic_history", "[]"));
            for (int i = 0; i < history.length(); i++) {
                JSONObject sample = history.optJSONObject(i);
                if (sample != null && sample.optLong("t", 0L) >= cutoff) {
                    received.add(sample.optLong("rx", 0L));
                    sent.add(sample.optLong("tx", 0L));
                }
            }
        } catch (Exception ignored) {
        }
        throughputChartView.setSeries(received, sent);
    }

    private void refreshLatencyGraph() {
        if (latencyChartView == null) {
            return;
        }
        ArrayList<Long> samples = new ArrayList<>();
        long cutoff = System.currentTimeMillis() - 5 * 60 * 60 * 1000L;
        try {
            JSONArray history = new JSONArray(preferences.getString("latency_history", "[]"));
            for (int i = 0; i < history.length(); i++) {
                JSONObject sample = history.optJSONObject(i);
                if (sample != null && sample.optLong("t", 0L) >= cutoff
                        && sample.optLong("ms", -1L) >= 0L) {
                    samples.add(sample.optLong("ms", 0L));
                }
            }
        } catch (Exception ignored) {
        }
        latencyChartView.setSamples(samples);
    }

    private void showNetworkTips() {
        new AlertDialog.Builder(this)
                .setTitle("Стабільність і низький відгук")
                .setMessage("• Постав телефон там, де мобільний сигнал стабільний.\n"
                        + "• Підключай його кабелем для передачі даних напряму до ноутбука.\n"
                        + "• На час гри чи дзвінка постав на паузу великі завантаження.\n"
                        + "• Для чесного порівняння запусти той самий тест на ноутбуці до й після "
                        + "зміни налаштувань.\n"
                        + "• Якщо затримка різко росте під час завантаження через маршрутизатор, "
                        + "пошукай у ньому SQM із CAKE або FQ-CoDel.\n\n"
                        + "Показаний відгук — це час HTTPS-запиту до першої відповіді, а не чистий ping.\n\n"
                        + "USB Boost не змінює налаштування оператора й ноутбука. Фільтр "
                        + "відкидає пакети вибраних програм телефона; поведінка трафіку ноутбука "
                        + "залежить від того, як USB-модем працює саме на твоєму телефоні.")
                .setPositiveButton("Зрозуміло", null)
                .show();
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
                    connection.disconnect();
                    connection = null;
                    offerLatestTestBuild();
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

    private void offerLatestTestBuild() {
        try {
            JSONArray runs = requestGithubJson(ACTIONS_RUNS_API).optJSONArray("workflow_runs");
            JSONObject latest = null;
            if (runs != null) {
                for (int i = 0; i < runs.length(); i++) {
                    JSONObject run = runs.optJSONObject(i);
                    if (run == null || !"success".equals(run.optString("conclusion"))
                            || !"main".equals(run.optString("head_branch"))) {
                        continue;
                    }
                    if (latest == null || run.optInt("run_number")
                            > latest.optInt("run_number")) {
                        latest = run;
                    }
                }
            }
            if (latest == null) {
                runOnUiThread(() -> showUpdateMessage(
                        "Поки немає успішної тестової збірки для завантаження."));
                return;
            }

            int buildNumber = latest.optInt("run_number", -1);
            if (buildNumber <= BuildConfig.VERSION_CODE) {
                runOnUiThread(() -> showUpdateMessage(
                        "У тебе вже найновіша доступна тестова збірка."));
                return;
            }

            long runId = latest.optLong("id", -1L);
            if (runId < 0L) {
                throw new IllegalStateException("GitHub returned an invalid build id.");
            }
            String artifactsUrl = "https://api.github.com/repos/Raccoon-D/USB-Boost/actions/runs/"
                    + runId + "/artifacts";
            JSONArray artifacts = requestGithubJson(artifactsUrl).optJSONArray("artifacts");
            long artifactId = -1L;
            if (artifacts != null) {
                for (int i = 0; i < artifacts.length(); i++) {
                    JSONObject artifact = artifacts.optJSONObject(i);
                    if (artifact != null
                            && "USB-Boost-debug".equals(artifact.optString("name"))
                            && !artifact.optBoolean("expired", true)) {
                        artifactId = artifact.optLong("id", -1L);
                        break;
                    }
                }
            }
            if (artifactId < 0L) {
                runOnUiThread(() -> showUpdateMessage(
                        "Знайшов збірку, але її APK уже недоступний. Запусти нову збірку."));
                return;
            }

            long finalArtifactId = artifactId;
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("Тестова збірка #" + buildNumber)
                    .setMessage("Завантажити APK цієї збірки та відкрити встановлення Android?")
                    .setNegativeButton("Пізніше", null)
                    .setPositiveButton("Завантажити", (dialog, which) ->
                            enqueueArtifactUpdate(finalArtifactId, buildNumber))
                    .show());
        } catch (Exception exception) {
            runOnUiThread(() -> showUpdateMessage(
                    "Не вдалося знайти APK. Перевір інтернет і спробуй ще раз."));
        }
    }

    private JSONObject requestGithubJson(String address) throws Exception {
        HttpURLConnection request = (HttpURLConnection) new URL(address).openConnection();
        request.setRequestMethod("GET");
        request.setConnectTimeout(8000);
        request.setReadTimeout(8000);
        request.setRequestProperty("Accept", "application/vnd.github+json");
        request.setRequestProperty("User-Agent", "USB-Boost-Android");
        try {
            int response = request.getResponseCode();
            if (response != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("GitHub responded with " + response);
            }
            StringBuilder body = new StringBuilder();
            try (InputStream stream = request.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    body.append(line);
                }
            }
            return new JSONObject(body.toString());
        } finally {
            request.disconnect();
        }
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
                    .putBoolean("update_download_is_artifact", false)
                    .putBoolean("update_artifact_ready", false)
                    .putBoolean("update_installer_opened", false)
                    .putBoolean("waiting_install_permission", false)
                    .putBoolean("update_install_permission_denied", false)
                    .apply();
            Toast.makeText(this, "Завантажую APK. Залиш USB Boost відкритим.",
                    Toast.LENGTH_LONG).show();
        } catch (Exception exception) {
            showUpdateMessage("Не вдалося почати завантаження APK.");
        }
    }

    private void enqueueArtifactUpdate(long artifactId, int buildNumber) {
        Uri uri = Uri.parse("https://api.github.com/repos/Raccoon-D/USB-Boost/actions/artifacts/"
                + artifactId + "/zip");
        if (!"https".equals(uri.getScheme()) || !"api.github.com".equals(uri.getHost())
                || !uri.getPath().startsWith("/repos/Raccoon-D/USB-Boost/actions/artifacts/")) {
            showUpdateMessage("Посилання на тестову збірку не пройшло перевірку.");
            return;
        }
        try {
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            DownloadManager.Request request = new DownloadManager.Request(uri);
            request.setTitle("USB Boost — збірка #" + buildNumber);
            request.setDescription("Завантаження APK для встановлення");
            request.setMimeType("application/zip");
            request.addRequestHeader("Accept", "application/vnd.github+json");
            request.addRequestHeader("User-Agent", "USB-Boost-Android");
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(false);
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS,
                    "usb-boost-build-" + buildNumber + ".zip");
            long id = manager.enqueue(request);
            preferences.edit()
                    .putLong("update_download_id", id)
                    .putBoolean("update_download_is_artifact", true)
                    .putBoolean("update_artifact_ready", false)
                    .putBoolean("update_installer_opened", false)
                    .putBoolean("waiting_install_permission", false)
                    .putBoolean("update_install_permission_denied", false)
                    .apply();
            Toast.makeText(this, "Завантажую збірку. Після цього відкриється встановлення.",
                    Toast.LENGTH_LONG).show();
        } catch (Exception exception) {
            showUpdateMessage("Не вдалося почати завантаження тестової збірки.");
        }
    }

    private void checkPendingDownload() {
        long id = preferences.getLong("update_download_id", -1L);
        if (id < 0 || preferences.getBoolean("update_installer_opened", false)
                || preferences.getBoolean("waiting_install_permission", false)
                || preferences.getBoolean("update_install_permission_denied", false)) {
            return;
        }
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        try (Cursor cursor = manager.query(new DownloadManager.Query().setFilterById(id))) {
            if (cursor == null || !cursor.moveToFirst()) {
                return;
            }
            int status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            if (status == DownloadManager.STATUS_SUCCESSFUL) {
                if (preferences.getBoolean("update_download_is_artifact", false)) {
                    if (preferences.getBoolean("update_artifact_ready", false)) {
                        attemptInstall(id);
                    } else {
                        extractDownloadedArtifact(id);
                    }
                } else {
                    attemptInstall(id);
                }
            } else if (status == DownloadManager.STATUS_FAILED) {
                clearPendingUpdate();
                Toast.makeText(this, "Завантаження оновлення не вдалося.",
                        Toast.LENGTH_LONG).show();
            }
        } catch (Exception ignored) {
        }
    }

    private void extractDownloadedArtifact(long id) {
        if (extractingUpdate) {
            return;
        }
        extractingUpdate = true;
        new Thread(() -> {
            File temporaryApk = new File(getFilesDir(), "usb-boost-update.apk.tmp");
            File updateApk = new File(getFilesDir(), "usb-boost-update.apk");
            boolean extracted = false;
            try {
                DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                Uri archive = manager.getUriForDownloadedFile(id);
                if (archive == null) {
                    throw new IllegalStateException("Downloaded archive is missing.");
                }
                try (InputStream source = getContentResolver().openInputStream(archive);
                     ZipInputStream zip = new ZipInputStream(source)) {
                    if (source == null) {
                        throw new IllegalStateException("Downloaded archive cannot be opened.");
                    }
                    ZipEntry entry;
                    byte[] buffer = new byte[16 * 1024];
                    while ((entry = zip.getNextEntry()) != null) {
                        String name = entry.getName();
                        if (!entry.isDirectory() && name != null
                                && name.substring(name.lastIndexOf('/') + 1)
                                        .equals("app-debug.apk")) {
                            long total = 0L;
                            try (FileOutputStream output = new FileOutputStream(temporaryApk)) {
                                int count;
                                while ((count = zip.read(buffer)) != -1) {
                                    total += count;
                                    if (total > 100L * 1024L * 1024L) {
                                        throw new IllegalStateException("APK is too large.");
                                    }
                                    output.write(buffer, 0, count);
                                }
                            }
                            if (total == 0L || (updateApk.exists() && !updateApk.delete())
                                    || !temporaryApk.renameTo(updateApk)) {
                                throw new IllegalStateException("APK extraction failed.");
                            }
                            extracted = true;
                            break;
                        }
                        zip.closeEntry();
                    }
                }
                if (!extracted) {
                    throw new IllegalStateException("APK was not found in the build archive.");
                }
                preferences.edit().putBoolean("update_artifact_ready", true).apply();
                runOnUiThread(() -> {
                    extractingUpdate = false;
                    Toast.makeText(this, "APK завантажено. Відкриваю встановлення.",
                            Toast.LENGTH_SHORT).show();
                    attemptInstall(id);
                });
            } catch (Exception exception) {
                temporaryApk.delete();
                clearPendingUpdate();
                runOnUiThread(() -> {
                    extractingUpdate = false;
                    showUpdateMessage("Не вдалося підготувати APK із завантаженої збірки.");
                });
            }
        }, "USBBoostArtifactExtractor").start();
    }

    private void clearPendingUpdate() {
        preferences.edit()
                .putLong("update_download_id", -1L)
                .putBoolean("update_download_is_artifact", false)
                .putBoolean("update_artifact_ready", false)
                .putBoolean("update_installer_opened", false)
                .putBoolean("waiting_install_permission", false)
                .putBoolean("update_install_permission_denied", false)
                .apply();
    }

    private void attemptInstall(long id) {
        if (id < 0 || preferences.getBoolean("update_installer_opened", false)) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstallPackages()) {
            if (preferences.getBoolean("waiting_install_permission", false)
                    || preferences.getBoolean("update_install_permission_denied", false)) {
                return;
            }
            preferences.edit().putBoolean("waiting_install_permission", true).apply();
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(settings, REQUEST_INSTALL_PERMISSION);
            return;
        }
        Uri apk;
        if (preferences.getBoolean("update_download_is_artifact", false)) {
            if (!preferences.getBoolean("update_artifact_ready", false)) {
                return;
            }
            apk = ApkFileProvider.getUpdateUri(this);
        } else {
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            apk = manager.getUriForDownloadedFile(id);
        }
        if (apk == null) {
            return;
        }
        Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE);
        install.setDataAndType(apk, "application/vnd.android.package-archive");
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        install.putExtra(Intent.EXTRA_RETURN_RESULT, true);
        try {
            preferences.edit().putBoolean("update_installer_opened", true).apply();
            startActivityForResult(install, REQUEST_INSTALL_APK);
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

    private void addMenuTab(LinearLayout menu, Button button) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(40), 1f);
        params.setMargins(dp(2), 0, dp(2), 0);
        menu.addView(button, params);
    }

    private void scrollToSection(ScrollView scroll, View target) {
        if (target != null) {
            scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, target.getTop() - dp(10))));
        }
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

