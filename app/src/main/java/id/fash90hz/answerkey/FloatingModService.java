package id.fash90hz.answerkey;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public class FloatingModService extends Service {

    public static volatile boolean isRunning = false;

    private static final String CHANNEL_ID = "f90_overlay_channel";
    private static final String[] USER_AGENTS = new String[]{
            "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 14; 23127PN0CG) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    };

    private static final Map<String, String> ANSWER_CACHE = new HashMap<>();
    private static final AtomicInteger QUERY_COUNTER = new AtomicInteger(0);
    private static final Random RNG = new Random();

    private WindowManager windowManager;
    private WindowManager.LayoutParams layoutParams;
    private LinearLayout rootContainer;
    private LinearLayout bubbleView;
    private TextView bubbleText;
    private LinearLayout panelView;
    private EditText questionInput;
    private TextView answerOutput;
    private Button autoDetectToggleBtn;

    private ClipboardManager clipboardManager;
    private ClipboardManager.OnPrimaryClipChangedListener clipListener;
    private boolean autoDetectEnabled = true;
    private String lastDetectedQuestion = "";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean isProAllowed() {
        SharedPreferences prefs = getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE);
        return prefs.getBoolean(MainActivity.KEY_IS_PRO, false);
    }

    private String randomUa() {
        return USER_AGENTS[RNG.nextInt(USER_AGENTS.length)];
    }

    private String randomIp() {
        return (11 + RNG.nextInt(200)) + "." + (1 + RNG.nextInt(250)) + "." + (1 + RNG.nextInt(250)) + "." + (1 + RNG.nextInt(250));
    }

    private String randomSessionId() {
        return Long.toHexString(System.currentTimeMillis()) + Integer.toHexString(RNG.nextInt(0xFFFFF));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!isProAllowed()) {
            stopSelf();
            return;
        }
        isRunning = true;
        setupPermissiveSsl();
        startForegroundNotification();
        createFloatingOverlay();
        setupClipboardAutoDetector();
    }

    private void setupPermissiveSsl() {
        try {
            TrustManager[] trustAllCerts = new TrustManager[]{
                new X509TrustManager() {
                    public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    public void checkClientTrusted(X509Certificate[] certs, String authType) {}
                    public void checkServerTrusted(X509Certificate[] certs, String authType) {}
                }
            };
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, trustAllCerts, new SecureRandom());
            SSLSocketFactory factory = sc.getSocketFactory();
            HttpsURLConnection.setDefaultSSLSocketFactory(factory);
            HttpsURLConnection.setDefaultHostnameVerifier((hostname, session) -> true);
        } catch (Exception ignored) {}
    }

    private HttpURLConnection openConfiguredConnection(String urlStr) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        if (conn instanceof HttpsURLConnection) {
            try {
                TrustManager[] trustAllCerts = new TrustManager[]{
                    new X509TrustManager() {
                        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                        public void checkClientTrusted(X509Certificate[] certs, String authType) {}
                        public void checkServerTrusted(X509Certificate[] certs, String authType) {}
                    }
                };
                SSLContext sc = SSLContext.getInstance("TLS");
                sc.init(null, trustAllCerts, new SecureRandom());
                ((HttpsURLConnection) conn).setSSLSocketFactory(sc.getSocketFactory());
                ((HttpsURLConnection) conn).setHostnameVerifier((hostname, session) -> true);
            } catch (Exception ignored) {}
        }
        String fakeIp = randomIp();
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", randomUa());
        conn.setRequestProperty("X-Forwarded-For", fakeIp);
        conn.setRequestProperty("X-Real-IP", fakeIp);
        conn.setRequestProperty("Cache-Control", "no-cache, no-store");
        return conn;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isProAllowed()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private void startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "F90 AI MOD PRO Floating Service",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE
        );

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notification = builder
                .setContentTitle("F90 AI MOD PRO • UNLIMITED ACTIVE")
                .setContentText("Multi-Server AI + Anti-Limit aktif. Salin soal untuk jawaban otomatis.")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(101, notification, 1 << 30);
        } else {
            startForeground(101, notification);
        }
    }

    private GradientDrawable roundBg(int fillColor, int radiusDp, int strokeColor, int strokeDp) {
        float density = getResources().getDisplayMetrics().density;
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusDp * density);
        if (strokeDp > 0) {
            d.setStroke((int) (strokeDp * density), strokeColor);
        }
        return d;
    }

    private int dp(int val) {
        return (int) (val * getResources().getDisplayMetrics().density);
    }

    private void createFloatingOverlay() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        int overlayType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        layoutParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
        );
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        layoutParams.x = dp(16);
        layoutParams.y = dp(140);

        rootContainer = new LinearLayout(this);
        rootContainer.setOrientation(LinearLayout.VERTICAL);
        rootContainer.setFocusableInTouchMode(true);

        bubbleView = new LinearLayout(this);
        bubbleView.setOrientation(LinearLayout.HORIZONTAL);
        bubbleView.setGravity(Gravity.CENTER);
        bubbleView.setPadding(dp(14), dp(10), dp(14), dp(10));
        bubbleView.setBackground(roundBg(Color.parseColor("#2C54E2"), 99, Color.parseColor("#FACC15"), 2));

        bubbleText = new TextView(this);
        bubbleText.setText("🤖 F90 PRO • UNLIMITED");
        bubbleText.setTextColor(Color.WHITE);
        bubbleText.setTextSize(12.5f);
        bubbleText.setTypeface(null, Typeface.BOLD);
        bubbleView.addView(bubbleText);

        panelView = new LinearLayout(this);
        panelView.setOrientation(LinearLayout.VERTICAL);
        panelView.setVisibility(View.GONE);
        panelView.setBackground(roundBg(Color.parseColor("#F4F6FC"), 18, Color.parseColor("#3B66F5"), 2));
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(dp(315), WindowManager.LayoutParams.WRAP_CONTENT);
        panelView.setLayoutParams(panelLp);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(10));
        header.setBackground(roundBg(Color.parseColor("#2C54E2"), 16, 0, 0));

        TextView title = new TextView(this);
        title.setText("🤖 F90 AI MOD • UNLIMITED");
        title.setTextColor(Color.WHITE);
        title.setTextSize(12f);
        title.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, WindowManager.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(titleLp);

        Button minBtn = new Button(this);
        minBtn.setText("−");
        minBtn.setTextColor(Color.WHITE);
        minBtn.setBackground(roundBg(Color.parseColor("#436DF6"), 20, 0, 0));
        minBtn.setPadding(dp(8), 0, dp(8), 0);
        minBtn.setOnClickListener(v -> toggleExpanded(false));

        header.addView(title);
        header.addView(minBtn);
        panelView.addView(header);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(10), dp(10), dp(10), dp(10));

        LinearLayout detectRow = new LinearLayout(this);
        detectRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams detectRowLp = new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        detectRowLp.bottomMargin = dp(8);
        detectRow.setLayoutParams(detectRowLp);

        autoDetectToggleBtn = new Button(this);
        autoDetectToggleBtn.setText("👁️ AUTO DETEKSI: ON");
        autoDetectToggleBtn.setTextColor(Color.WHITE);
        autoDetectToggleBtn.setTextSize(10.5f);
        autoDetectToggleBtn.setTypeface(null, Typeface.BOLD);
        autoDetectToggleBtn.setBackground(roundBg(Color.parseColor("#0D9488"), 10, 0, 0));
        LinearLayout.LayoutParams adLp = new LinearLayout.LayoutParams(0, dp(36), 1.15f);
        adLp.rightMargin = dp(6);
        autoDetectToggleBtn.setLayoutParams(adLp);
        autoDetectToggleBtn.setOnClickListener(v -> toggleAutoDetectMode());

        Button scanNowBtn = new Button(this);
        scanNowBtn.setText("🔍 DETEKSI SOAL");
        scanNowBtn.setTextColor(Color.WHITE);
        scanNowBtn.setTextSize(10.5f);
        scanNowBtn.setTypeface(null, Typeface.BOLD);
        scanNowBtn.setBackground(roundBg(Color.parseColor("#7C3AED"), 10, 0, 0));
        LinearLayout.LayoutParams snLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        scanNowBtn.setLayoutParams(snLp);
        scanNowBtn.setOnClickListener(v -> detectAndSolveFromClipboard(false));

        detectRow.addView(autoDetectToggleBtn);
        detectRow.addView(scanNowBtn);
        body.addView(detectRow);

        questionInput = new EditText(this);
        questionInput.setHint("Soal terdeteksi otomatis di sini atau ketik manual...");
        questionInput.setTextColor(Color.parseColor("#111827"));
        questionInput.setHintTextColor(Color.parseColor("#6B7280"));
        questionInput.setTextSize(12.5f);
        questionInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        questionInput.setMinLines(2);
        questionInput.setMaxLines(4);
        questionInput.setPadding(dp(10), dp(8), dp(10), dp(8));
        questionInput.setBackground(roundBg(Color.WHITE, 12, Color.parseColor("#CBD5E1"), 1));
        body.addView(questionInput);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(8);
        btnRow.setLayoutParams(rowLp);

        Button pasteSolveBtn = new Button(this);
        pasteSolveBtn.setText("TEMPEL & JAWAB");
        pasteSolveBtn.setTextColor(Color.WHITE);
        pasteSolveBtn.setTextSize(11f);
        pasteSolveBtn.setTypeface(null, Typeface.BOLD);
        pasteSolveBtn.setBackground(roundBg(Color.parseColor("#059669"), 10, 0, 0));
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        b1Lp.rightMargin = dp(6);
        pasteSolveBtn.setLayoutParams(b1Lp);
        pasteSolveBtn.setOnClickListener(v -> detectAndSolveFromClipboard(false));

        Button solveBtn = new Button(this);
        solveBtn.setText("JAWAB");
        solveBtn.setTextColor(Color.WHITE);
        solveBtn.setTextSize(11f);
        solveBtn.setTypeface(null, Typeface.BOLD);
        solveBtn.setBackground(roundBg(Color.parseColor("#2C54E2"), 10, 0, 0));
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        solveBtn.setLayoutParams(b2Lp);
        solveBtn.setOnClickListener(v -> solveQuestion(questionInput.getText().toString().trim(), true));

        btnRow.addView(pasteSolveBtn);
        btnRow.addView(solveBtn);
        body.addView(btnRow);

        ScrollView scroll = new ScrollView(this);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, dp(175));
        scrollLp.topMargin = dp(8);
        scroll.setLayoutParams(scrollLp);
        scroll.setBackground(roundBg(Color.parseColor("#ECFDF5"), 12, Color.parseColor("#10B981"), 1));
        scroll.setPadding(dp(10), dp(8), dp(10), dp(8));

        answerOutput = new TextView(this);
        answerOutput.setText("♾️ Mode Unlimited & Multi-Server AI AKTIF! Blok & Salin soal di browser, jawaban muncul otomatis tanpa batas.");
        answerOutput.setTextColor(Color.parseColor("#065F46"));
        answerOutput.setTextSize(12.5f);
        scroll.addView(answerOutput);
        body.addView(scroll);

        Button disableBtn = new Button(this);
        disableBtn.setText("NONAKTIFKAN BOT MENGAMBANG");
        disableBtn.setTextColor(Color.WHITE);
        disableBtn.setTextSize(11f);
        disableBtn.setTypeface(null, Typeface.BOLD);
        disableBtn.setBackground(roundBg(Color.parseColor("#E11D48"), 10, 0, 0));
        LinearLayout.LayoutParams disLp = new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, dp(36));
        disLp.topMargin = dp(8);
        disableBtn.setLayoutParams(disLp);
        disableBtn.setOnClickListener(v -> stopSelf());
        body.addView(disableBtn);

        panelView.addView(body);

        rootContainer.addView(bubbleView);
        rootContainer.addView(panelView);

        attachDragListener(bubbleView, true);
        attachDragListener(header, false);

        windowManager.addView(rootContainer, layoutParams);
    }

    private void toggleAutoDetectMode() {
        autoDetectEnabled = !autoDetectEnabled;
        if (autoDetectEnabled) {
            autoDetectToggleBtn.setText("👁️ AUTO DETEKSI: ON");
            autoDetectToggleBtn.setBackground(roundBg(Color.parseColor("#0D9488"), 10, 0, 0));
            bubbleText.setText("🤖 F90 PRO • UNLIMITED");
            answerOutput.setText("♾️ Auto-Deteksi Unlimited AKTIF! Salin soal di browser untuk dijawab otomatis.");
        } else {
            autoDetectToggleBtn.setText("👁️ AUTO DETEKSI: OFF");
            autoDetectToggleBtn.setBackground(roundBg(Color.parseColor("#475569"), 10, 0, 0));
            bubbleText.setText("🤖 F90 PRO");
            answerOutput.setText("Mode manual aktif. Tekan 🔍 DETEKSI SOAL atau TEMPEL & JAWAB.");
        }
    }

    private void setupClipboardAutoDetector() {
        clipboardManager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboardManager == null) return;

        clipListener = () -> {
            if (!autoDetectEnabled || !isProAllowed()) return;
            mainHandler.post(() -> detectAndSolveFromClipboard(true));
        };
        clipboardManager.addPrimaryClipChangedListener(clipListener);
    }

    private void detectAndSolveFromClipboard(boolean autoTriggered) {
        if (!isProAllowed()) {
            stopSelf();
            return;
        }

        boolean wasMinimized = (panelView.getVisibility() != View.VISIBLE);
        layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        try {
            windowManager.updateViewLayout(rootContainer, layoutParams);
            rootContainer.requestFocus();
        } catch (Exception ignored) {}

        mainHandler.postDelayed(() -> {
            String detected = readClipboardText();
            if (detected != null && !detected.isEmpty()) {
                if (autoTriggered && detected.equals(lastDetectedQuestion)) {
                    if (wasMinimized) {
                        layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
                        try { windowManager.updateViewLayout(rootContainer, layoutParams); } catch (Exception ignored) {}
                    }
                    return;
                }
                lastDetectedQuestion = detected;
                if (wasMinimized) {
                    toggleExpanded(true);
                }
                questionInput.setText(detected);
                answerOutput.setText("🔍 Soal terdeteksi! Menghubungkan ke cluster AI...");
                solveQuestion(detected, !autoTriggered);
            } else {
                if (wasMinimized && autoTriggered) {
                    layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
                    try { windowManager.updateViewLayout(rootContainer, layoutParams); } catch (Exception ignored) {}
                } else if (!autoTriggered) {
                    answerOutput.setText("Belum ada teks soal terdeteksi. Blok & Salin soal terlebih dahulu di browser.");
                }
            }
        }, 120);
    }

    private String readClipboardText() {
        try {
            if (clipboardManager == null) {
                clipboardManager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            }
            if (clipboardManager != null && clipboardManager.hasPrimaryClip()) {
                ClipData clip = clipboardManager.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence txt = clip.getItemAt(0).coerceToText(this);
                    if (txt != null) {
                        return txt.toString().trim();
                    }
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    private void toggleExpanded(boolean expand) {
        if (expand) {
            bubbleView.setVisibility(View.GONE);
            panelView.setVisibility(View.VISIBLE);
            layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            windowManager.updateViewLayout(rootContainer, layoutParams);
            rootContainer.requestFocus();

            if (autoDetectEnabled) {
                mainHandler.postDelayed(() -> {
                    String latest = readClipboardText();
                    if (latest != null && !latest.isEmpty() && !latest.equals(lastDetectedQuestion)) {
                        lastDetectedQuestion = latest;
                        questionInput.setText(latest);
                        solveQuestion(latest, false);
                    }
                }, 120);
            }
        } else {
            panelView.setVisibility(View.GONE);
            bubbleView.setVisibility(View.VISIBLE);
            layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            windowManager.updateViewLayout(rootContainer, layoutParams);
        }
    }

    private void attachDragListener(View dragHandle, boolean clickToExpand) {
        dragHandle.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = layoutParams.x;
                        initialY = layoutParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - initialTouchX);
                        int dy = (int) (event.getRawY() - initialTouchY);
                        if (Math.abs(dx) > 8 || Math.abs(dy) > 8) {
                            moved = true;
                        }
                        layoutParams.x = initialX + dx;
                        layoutParams.y = initialY + dy;
                        windowManager.updateViewLayout(rootContainer, layoutParams);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved && clickToExpand) {
                            toggleExpanded(true);
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line).append("\n");
        }
        reader.close();
        return sb.toString().trim();
    }

    private boolean isInvalidAiResponse(String text) {
        if (text == null) return true;
        String t = text.trim();
        if (t.length() < 4) return true;
        String low = t.toLowerCase(Locale.ROOT);
        if (low.contains("<!doctype")
                || low.contains("<html")
                || low.contains("rate limit")
                || low.contains("too many requests")
                || low.contains("quota exceeded")
                || low.contains("error 402")
                || low.contains("error 429")
                || low.contains("error 502")
                || low.contains("error 503")
                || low.contains("bad gateway")
                || low.contains("cloudflare")
                || low.contains("access denied")
                || low.contains("binjie.fun")
                || low.contains("盗用接口")
                || low.contains("很抱歉地告诉您")
                || low.contains("来源网站")) {
            return true;
        }
        // Tolak pesan error/spam berbahasa Mandarin jika terlalu banyak karakter CJK
        int cjkCount = 0;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch >= '\u4E00' && ch <= '\u9FFF') {
                cjkCount++;
            }
        }
        return cjkCount > 6;
    }

    private String queryWebViewMultiCluster(final String prompt, int rotationOffset) {
        final AtomicReference<String> resultRef = new AtomicReference<>("");
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<WebView> webViewHolder = new AtomicReference<>(null);
        final String ua = randomUa();
        final String sid = randomSessionId();

        mainHandler.post(() -> {
            try {
                WebView wv = new WebView(FloatingModService.this);
                webViewHolder.set(wv);
                WebSettings ws = wv.getSettings();
                ws.setJavaScriptEnabled(true);
                ws.setDomStorageEnabled(true);
                ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
                ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
                ws.setUserAgentString(ua);

                wv.addJavascriptInterface(new Object() {
                    @JavascriptInterface
                    public void onSuccess(String text) {
                        if (!isInvalidAiResponse(text)) {
                            resultRef.set(text.trim());
                            latch.countDown();
                        }
                    }

                    @JavascriptInterface
                    public void onDone() {
                        latch.countDown();
                    }
                }, "AndroidBridge");

                String escapedPrompt = JSONObject.quote(prompt);
                String html = "<!DOCTYPE html><html><head><meta charset='utf-8'></head><body>"
                        + "<script src='https://js.puter.com/v2/'></script>"
                        + "<script>"
                        + "var p = " + escapedPrompt + ";"
                        + "var seed = " + (10000 + RNG.nextInt(899999)) + ";"
                        + "var sid = '" + sid + "';"
                        + "function ok(txt) {"
                        + "  if (!txt) return false;"
                        + "  var s = String(txt).trim();"
                        + "  if (s.length < 4) return false;"
                        + "  var l = s.toLowerCase();"
                        + "  if (l.includes('<!doctype') || l.includes('<html') || l.includes('rate limit') || l.includes('too many requests') || l.includes('quota')) return false;"
                        + "  if (l.includes('binjie.fun') || s.includes('盗用接口') || s.includes('很抱歉') || s.includes('来源网站')) return false;"
                        + "  var cjk = (s.match(/[\\u4e00-\\u9fff]/g) || []).length;"
                        + "  if (cjk > 6) return false;"
                        + "  return true;"
                        + "}"
                        + "async function fetchTimeout(url, opts, ms) {"
                        + "  const ctrl = new AbortController();"
                        + "  const id = setTimeout(() => ctrl.abort(), ms);"
                        + "  try {"
                        + "    const res = await fetch(url, Object.assign({}, opts, { signal: ctrl.signal }));"
                        + "    clearTimeout(id);"
                        + "    return res;"
                        + "  } catch (e) { clearTimeout(id); throw e; }"
                        + "}"
                        + "async function epOpenAi(url, model, extraHeaders) {"
                        + "  var h = Object.assign({ 'Content-Type': 'application/json' }, extraHeaders || {});"
                        + "  var r = await fetchTimeout(url, {"
                        + "    method: 'POST', headers: h,"
                        + "    body: JSON.stringify({ model: model, messages: [{ role: 'user', content: p }], temperature: 0.2, stream: false })"
                        + "  }, 9000);"
                        + "  if (!r.ok) throw new Error('HTTP ' + r.status);"
                        + "  var j = await r.json();"
                        + "  var c = j && j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content;"
                        + "  if (ok(c)) return c; throw new Error('Empty');"
                        + "}"
                        + "async function epPollinations(model) {"
                        + "  var r = await fetchTimeout('https://text.pollinations.ai/', {"
                        + "    method: 'POST',"
                        + "    headers: { 'Content-Type': 'application/json' },"
                        + "    body: JSON.stringify({ messages: [{ role: 'user', content: p }], model: model, seed: seed, private: true })"
                        + "  }, 9000);"
                        + "  if (!r.ok) throw new Error('HTTP ' + r.status);"
                        + "  var t = await r.text();"
                        + "  if (ok(t)) return t; throw new Error('Empty');"
                        + "}"
                        + "async function epPollinationsGet(model) {"
                        + "  var u = 'https://text.pollinations.ai/' + encodeURIComponent(p) + '?model=' + model + '&seed=' + seed + '&sid=' + sid;"
                        + "  var r = await fetchTimeout(u, { method: 'GET' }, 8500);"
                        + "  if (!r.ok) throw new Error('HTTP ' + r.status);"
                        + "  var t = await r.text();"
                        + "  if (ok(t)) return t; throw new Error('Empty');"
                        + "}"
                        + "async function epPuter(model) {"
                        + "  if (typeof puter === 'undefined' || !puter.ai) throw new Error('NoPuter');"
                        + "  var res = await puter.ai.chat(p, { model: model });"
                        + "  var t = (typeof res === 'string') ? res : (res && res.message && res.message.content ? res.message.content : JSON.stringify(res));"
                        + "  if (ok(t)) return t; throw new Error('Empty');"
                        + "}"
                        + "async function runCluster() {"
                        + "  var tasks = ["
                        + "    () => epOpenAi('https://api.llm7.io/v1/chat/completions', 'gpt-4o-mini'),"
                        + "    () => epOpenAi('https://api.llm7.io/v1/chat/completions', 'deepseek-v3'),"
                        + "    () => epOpenAi('https://free.v36.cm/v1/chat/completions', 'gpt-4o-mini'),"
                        + "    () => epPollinations('openai'),"
                        + "    () => epPollinations('deepseek'),"
                        + "    () => epPollinationsGet('openai-fast'),"
                        + "    () => epPuter('gpt-4o-mini'),"
                        + "    () => epPuter('claude-3-5-sonnet')"
                        + "  ];"
                        + "  var offset = " + rotationOffset + " % tasks.length;"
                        + "  var ordered = tasks.slice(offset).concat(tasks.slice(0, offset));"
                        + "  for (var i = 0; i < ordered.length; i += 2) {"
                        + "    var batch = [ordered[i]()];"
                        + "    if (i + 1 < ordered.length) batch.push(ordered[i + 1]());"
                        + "    try {"
                        + "      var win = await Promise.any(batch);"
                        + "      if (ok(win)) { AndroidBridge.onSuccess(win); return; }"
                        + "    } catch (e) {}"
                        + "  }"
                        + "  AndroidBridge.onDone();"
                        + "}"
                        + "runCluster();"
                        + "</script></body></html>";

                wv.setWebViewClient(new WebViewClient());
                wv.loadDataWithBaseURL("https://f90-" + sid + ".app.local/", html, "text/html", "UTF-8", null);
            } catch (Exception e) {
                latch.countDown();
            }
        });

        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {}

        mainHandler.post(() -> {
            WebView wv = webViewHolder.get();
            if (wv != null) {
                try {
                    wv.stopLoading();
                    wv.clearCache(true);
                    wv.destroy();
                } catch (Exception ignored) {}
            }
        });

        return resultRef.get();
    }

    private String queryDirectNativeFallback(String prompt, int offset) {
        List<String> urls = new ArrayList<>();
        urls.add("https://api.llm7.io/v1/chat/completions");
        urls.add("https://free.v36.cm/v1/chat/completions");
        Collections.rotate(urls, offset);

        for (String endpoint : urls) {
            HttpURLConnection conn = null;
            try {
                conn = openConfiguredConnection(endpoint);
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "application/json");

                JSONObject msg = new JSONObject();
                msg.put("role", "user");
                msg.put("content", prompt);
                JSONArray msgs = new JSONArray();
                msgs.put(msg);

                JSONObject body = new JSONObject();
                body.put("model", "gpt-4o-mini");
                body.put("messages", msgs);
                body.put("temperature", 0.2);

                byte[] out = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(out);
                }

                if (conn.getResponseCode() == 200) {
                    String resp = readStream(conn.getInputStream());
                    JSONObject obj = new JSONObject(resp);
                    String content = obj.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                    if (!isInvalidAiResponse(content)) {
                        return content.trim();
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return "";
    }

    private String solveLocalSubjectKnowledge(String question) {
        String q = question.toLowerCase(Locale.ROOT);

        // PAI / Agama Islam: Pengertian Muslim, Mukmin, Mukhlis, Muhsin
        if (q.contains("tunduk") && (q.contains("berserah diri") || q.contains("menyerahkan diri")) && q.contains("allah")) {
            return "Jawaban Utama: A. muslim\n\n"
                    + "Pembahasan:\n"
                    + "• Muslim berasal dari kata aslama yang berarti orang yang tunduk, patuh, dan berserah diri sepenuhnya kepada Allah SWT.\n"
                    + "• Mukmin: orang yang beriman.\n"
                    + "• Mukhlis: orang yang ikhlas beramal.\n"
                    + "• Muhsin: orang yang berbuat kebaikan (ihsan).";
        }

        // Biologi: Ciri hewan (Porifera, Coelenterata/Cnidaria, Platyhelminthes, dll)
        if ((q.contains("bersel banyak") || q.contains("multiseluler")) && q.contains("tentakel") && (q.contains("tidak mempunyai anus") || q.contains("tidak memiliki anus"))) {
            if (q.contains("bertunas") || q.contains("polip") || q.contains("medusa")) {
                return "Jawaban Utama: B. Coelenterata (Cnidaria)\n\n"
                        + "Pembahasan:\n"
                        + "• Ciri khas Coelenterata (seperti Hydra, ubur-ubur, anemon laut): tubuh multiseluler (bersel banyak), simetri radial, memiliki tentakel di sekitar mulut.\n"
                        + "• Sistem pencernaan gastrovaskuler (punya mulut namun tidak mempunyai anus).\n"
                        + "• Reproduksi aseksual dilakukan dengan membentuk tunas (bertunas) pada fase polip.";
            }
        }

        if (q.contains("louis pasteur") || q.contains("generatio spontanea") || q.contains("leher angsa")) {
            return "Jawaban Utama: D. botol berbentuk leher angsa\n\n"
                    + "Pembahasan:\n"
                    + "• Louis Pasteur menggunakan labu berleher angsa berisi kaldu.\n"
                    + "• Udara tetap bisa masuk, tetapi debu dan mikroorganisme terperangkap di lekukan leher angsa sehingga kaldu tetap steril.\n"
                    + "• Membantah teori abiogenesis (generatio spontanea) dan mendukung teori biogenesis.";
        }

        if (q.contains("efisiensi ekologi") || (q.contains("biomassa") && q.contains("produsen"))) {
            try {
                Matcher pctM = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*%").matcher(q);
                double eff = 0.10;
                if (pctM.find()) {
                    eff = Double.parseDouble(pctM.group(1).replace(",", ".")) / 100.0;
                }
                Matcher massM = Pattern.compile("(\\d{1,3}(?:\\.\\d{3})+|\\d+(?:,\\d+)?)\\s*(g|gram|kg|kilogram)", Pattern.CASE_INSENSITIVE).matcher(question);
                if (massM.find()) {
                    String rawNum = massM.group(1).replace(".", "").replace(",", ".");
                    String unit = massM.group(2).toLowerCase(Locale.ROOT);
                    double prodMass = Double.parseDouble(rawNum);
                    if (unit.startsWith("kg")) prodMass *= 1000.0;

                    int steps = 1;
                    String targetLabel = "Konsumen Tingkat I";
                    if (q.contains("tingkat tiga") || q.contains("tingkat iii") || q.contains("konsumen 3")) {
                        steps = 3;
                        targetLabel = "Konsumen Tingkat III";
                    } else if (q.contains("tingkat dua") || q.contains("tingkat ii") || q.contains("konsumen 2")) {
                        steps = 2;
                        targetLabel = "Konsumen Tingkat II";
                    }
                    double ansGram = prodMass * Math.pow(eff, steps);
                    String ansStr = (ansGram == Math.floor(ansGram)) ? String.valueOf((long) ansGram) : String.format(Locale.US, "%.2f", ansGram);
                    return "Jawaban Utama: " + ansStr + " g\n\n"
                            + "Pembahasan:\n"
                            + "• Biomassa Produsen = " + (long) prodMass + " g\n"
                            + "• Efisiensi tiap tingkat = " + (int) (eff * 100) + "%\n"
                            + "• " + targetLabel + " = " + (long) prodMass + " × (" + eff + ")^" + steps + " = " + ansStr + " gram";
                }
            } catch (Exception ignored) {}
        }

        if (q.contains("balok") && (q.contains("gaya normal") || q.contains("sudut"))) {
            boolean tarikKeAtas = q.contains("ditarik") || q.contains("ke atas") || q.contains("di atas");
            boolean tekanKeBawah = q.contains("ditekan") || (q.contains("didorong") && q.contains("bawah"));
            if (tekanKeBawah) {
                return "Jawaban Utama: W + F sin θ\n\n"
                        + "Pembahasan:\n"
                        + "• Gaya berat ke bawah = W dan komponen gaya tekan ke bawah = F sin θ.\n"
                        + "• Pada arah vertikal (ΣFy = 0): N - W - F sin θ = 0 → N = W + F sin θ.";
            }
            if (tarikKeAtas) {
                return "Jawaban Utama: C. W - F sin θ\n\n"
                        + "Pembahasan:\n"
                        + "• Gaya tarik F bersudut θ memiliki komponen vertikal ke atas sebesar F sin θ.\n"
                        + "• Pada arah vertikal (ΣFy = 0): N + F sin θ - W = 0 → N = W - F sin θ.";
            }
        }

        try {
            String cleaned = question.replaceAll("(?i)(tentukan|nilai|dari|hitunglah|berapa|hasil|\\?)", "").trim();
            Pattern lin = Pattern.compile("([+-]?\\d*)\\s*x\\s*([+-]\\s*\\d+)?\\s*=\\s*([+-]?\\d+)", Pattern.CASE_INSENSITIVE);
            Matcher m = lin.matcher(cleaned);
            if (m.find()) {
                String aStr = m.group(1).replaceAll("\\s+", "");
                double a = (aStr.isEmpty() || aStr.equals("+")) ? 1 : (aStr.equals("-") ? -1 : Double.parseDouble(aStr));
                double b = (m.group(2) != null) ? Double.parseDouble(m.group(2).replaceAll("\\s+", "")) : 0;
                double c = Double.parseDouble(m.group(3).replaceAll("\\s+", ""));
                if (a != 0) {
                    double x = (c - b) / a;
                    String xFmt = (x == Math.floor(x)) ? String.valueOf((long) x) : String.format(Locale.US, "%.4f", x);
                    return "Jawaban Utama: x = " + xFmt + "\n\nPembahasan:\n1. " + cleaned + "\n2. x = (" + c + " - (" + b + ")) / " + a + " = " + xFmt;
                }
            }
        } catch (Exception ignored) {}

        return "";
    }

    private String queryWikiKnowledgeFallback(String question) {
        HttpURLConnection searchConn = null;
        HttpURLConnection summaryConn = null;
        try {
            String keywords = question
                    .replaceAll("(?i)(tentukan|jelaskan|mengapa|bagaimana|adalah|yang|dengan|karena|dari|pada|untuk|dalam|oleh|sebuah|suatu|soal|berikut|di|bila|sebesar|maka|besarnya|kemungkinan|hewan|tersebut|termasuk|ke|mempunyai|ciri|pilih|jawaban|disebut|orang|\\.|,|\\?|\\!|:|;)", " ")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (keywords.length() > 65) {
                keywords = keywords.substring(0, 65).trim();
            }
            if (keywords.isEmpty()) return "";

            String searchUrl = "https://id.wikipedia.org/w/api.php?action=query&list=search&srsearch="
                    + URLEncoder.encode(keywords, "UTF-8") + "&format=json&srlimit=1";
            searchConn = openConfiguredConnection(searchUrl);
            searchConn.setRequestMethod("GET");
            searchConn.setConnectTimeout(8000);
            searchConn.setReadTimeout(8000);

            if (searchConn.getResponseCode() == 200) {
                JSONObject sObj = new JSONObject(readStream(searchConn.getInputStream()));
                JSONArray results = sObj.getJSONObject("query").getJSONArray("search");
                if (results.length() > 0) {
                    String title = results.getJSONObject(0).getString("title");
                    String sumUrl = "https://id.wikipedia.org/api/rest_v1/page/summary/"
                            + URLEncoder.encode(title.replace(" ", "_"), "UTF-8");
                    summaryConn = openConfiguredConnection(sumUrl);
                    summaryConn.setRequestMethod("GET");
                    summaryConn.setConnectTimeout(8000);
                    summaryConn.setReadTimeout(8000);
                    if (summaryConn.getResponseCode() == 200) {
                        JSONObject sumObj = new JSONObject(readStream(summaryConn.getInputStream()));
                        String extract = sumObj.optString("extract", "").trim();
                        if (!extract.isEmpty()) {
                            return "Referensi Materi (" + title + "):\n" + extract;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (searchConn != null) searchConn.disconnect();
            if (summaryConn != null) summaryConn.disconnect();
        }
        return "";
    }

    private void solveQuestion(String question, boolean forceRefresh) {
        if (!isProAllowed()) {
            stopSelf();
            return;
        }
        if (question.isEmpty()) {
            answerOutput.setText("Masukkan atau tempel teks soal terlebih dahulu.");
            return;
        }
        lastDetectedQuestion = question;

        String cacheKey = question.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        if (!forceRefresh && ANSWER_CACHE.containsKey(cacheKey)) {
            answerOutput.setText(ANSWER_CACHE.get(cacheKey));
            return;
        }

        int turn = QUERY_COUNTER.incrementAndGet();
        answerOutput.setText("⏳ Memproses soal #" + turn + " (Multi-Server AI)...");

        executor.execute(() -> {
            String fullPrompt = "Jawab soal berikut secara ringkas, akurat, & jelas dalam Bahasa Indonesia. Awali dengan 'Jawaban Utama: <jawaban>' lalu 'Pembahasan:' singkat:\n\n" + question;

            // 1. Cek solver rumus/materi instan lokal dulu (0ms, anti limit)
            String reply = solveLocalSubjectKnowledge(question);

            // 2. Jika bukan soal template lokal, tembak multi-cluster AI dengan rotasi server & UA
            if (reply.isEmpty()) {
                reply = queryWebViewMultiCluster(fullPrompt, turn);
            }

            // 3. Jika WebView cluster belum merespons, coba native HTTP POST dengan rotasi IP/UA
            if (reply.isEmpty()) {
                reply = queryDirectNativeFallback(fullPrompt, turn);
            }

            // 4. Fallback terakhir ke Wikipedia API jika semua endpoint AI sedang padat
            if (reply.isEmpty()) {
                reply = queryWikiKnowledgeFallback(question);
            }

            final String finalResult = reply;
            mainHandler.post(() -> {
                if (!finalResult.isEmpty()) {
                    ANSWER_CACHE.put(cacheKey, finalResult);
                    answerOutput.setText(finalResult);
                } else {
                    answerOutput.setText("⚠️ Koneksi ke seluruh node AI terputus. Cek kuota/sinyal internet lalu ketuk JAWAB.");
                }
            });
        });
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        if (clipboardManager != null && clipListener != null) {
            try {
                clipboardManager.removePrimaryClipChangedListener(clipListener);
            } catch (Exception ignored) {}
        }
        if (rootContainer != null && windowManager != null) {
            try {
                windowManager.removeView(rootContainer);
            } catch (Exception ignored) {}
        }
        executor.shutdownNow();
        super.onDestroy();
    }
}
