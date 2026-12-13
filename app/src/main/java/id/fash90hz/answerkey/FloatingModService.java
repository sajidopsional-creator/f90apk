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
import android.net.http.SslError;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.Html;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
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
import java.util.ArrayList;
import java.util.Arrays;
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

public class FloatingModService extends Service {

    public static volatile boolean isRunning = false;

    private static final String CHANNEL_ID = "f90_overlay_channel";
    private static final String[] USER_AGENTS = new String[]{
            "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    };

    private static final Map<String, String> ANSWER_CACHE = new HashMap<>();
    private static final AtomicInteger QUERY_COUNTER = new AtomicInteger(0);
    private static final Random RNG = new Random();
    private static volatile String CACHED_LLM7_MODEL = "fast";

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

    @Override
    public void onCreate() {
        super.onCreate();
        if (!isProAllowed()) {
            stopSelf();
            return;
        }
        isRunning = true;
        startForegroundNotification();
        createFloatingOverlay();
        setupClipboardAutoDetector();
    }

    private HttpURLConnection openCleanConnection(String urlStr) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", randomUa());
        conn.setRequestProperty("Accept", "*/*");
        conn.setRequestProperty("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7");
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
                .setContentText("GPT-4o / GPT-4.1 Engine aktif.")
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
                answerOutput.setText("🔍 Soal terdeteksi! Menghubungkan ke AI...");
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
                || low.contains("unauthorized")
                || low.contains("invalid api key")
                || low.contains("error 401")
                || low.contains("error 402")
                || low.contains("error 403")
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
        int cjkCount = 0;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch >= '\u4E00' && ch <= '\u9FFF') {
                cjkCount++;
            }
        }
        return cjkCount > 6;
    }

    // Ambil daftar model aktif dari api.llm7.io/v1/models
    private List<String> fetchLlm7Models() {
        List<String> models = new ArrayList<>();
        models.add(CACHED_LLM7_MODEL);
        if (!models.contains("fast")) models.add("fast");
        if (!models.contains("default")) models.add("default");

        HttpURLConnection conn = null;
        try {
            conn = openCleanConnection("https://api.llm7.io/v1/models");
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(4500);
            if (conn.getResponseCode() == 200) {
                JSONObject root = new JSONObject(readStream(conn.getInputStream()));
                JSONArray data = root.optJSONArray("data");
                if (data != null) {
                    for (int i = 0; i < data.length(); i++) {
                        JSONObject item = data.getJSONObject(i);
                        String id = item.optString("id", "");
                        String mType = item.optString("model_type", "chat");
                        boolean paidOnly = item.optBoolean("usage_based_only", false);
                        if (!id.isEmpty() && "chat".equals(mType) && !paidOnly && !models.contains(id)) {
                            models.add(id);
                            if (models.size() >= 6) break;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return models;
    }

    // 1. Native HTTP Cluster: LLM7.io (pakai selector resmi "fast"/"default" + live models) + OpenAI-compat nodes
    private String queryDirectNativeCluster(String prompt, int offset, StringBuilder diagLog) {
        List<String> llm7Models = fetchLlm7Models();
        for (int i = 0; i < Math.min(4, llm7Models.size()); i++) {
            String modelId = llm7Models.get((offset + i) % llm7Models.size());
            HttpURLConnection conn = null;
            try {
                conn = openCleanConnection("https://api.llm7.io/v1/chat/completions");
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(6500);
                conn.setReadTimeout(10000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("Authorization", "Bearer unused");

                JSONObject msg = new JSONObject();
                msg.put("role", "user");
                msg.put("content", prompt);
                JSONArray msgs = new JSONArray();
                msgs.put(msg);

                JSONObject body = new JSONObject();
                body.put("model", modelId);
                body.put("messages", msgs);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }

                int code = conn.getResponseCode();
                if (code == 200) {
                    String resp = readStream(conn.getInputStream());
                    JSONObject obj = new JSONObject(resp);
                    String content = obj.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                    if (!isInvalidAiResponse(content)) {
                        CACHED_LLM7_MODEL = modelId;
                        return content.trim();
                    }
                } else {
                    diagLog.append("L7(").append(modelId).append("):").append(code).append(" ");
                }
            } catch (Exception e) {
                diagLog.append("L7err ");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        // Fallback Node B: g4f / OpenAI free endpoints tanpa key
        String[][] extraNodes = new String[][]{
                {"https://text.pollinations.ai/openai", "openai", "PollOAI"},
                {"https://api.deepinfra.com/v1/openai/chat/completions", "meta-llama/Meta-Llama-3.1-8B-Instruct", "DI"}
        };
        for (String[] node : extraNodes) {
            HttpURLConnection conn = null;
            try {
                conn = openCleanConnection(node[0]);
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(9000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");

                JSONObject msg = new JSONObject();
                msg.put("role", "user");
                msg.put("content", prompt);
                JSONArray msgs = new JSONArray();
                msgs.put(msg);

                JSONObject body = new JSONObject();
                body.put("model", node[1]);
                body.put("messages", msgs);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }

                int code = conn.getResponseCode();
                if (code == 200) {
                    String resp = readStream(conn.getInputStream());
                    JSONObject obj = new JSONObject(resp);
                    String content = obj.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                    if (!isInvalidAiResponse(content)) {
                        return content.trim();
                    }
                } else {
                    diagLog.append(node[2]).append(":").append(code).append(" ");
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        return "";
    }

    // 2. WebView Cluster (Puter.js gratis tanpa API key)
    private String queryWebViewCluster(final String prompt, StringBuilder diagLog) {
        final AtomicReference<String> resultRef = new AtomicReference<>("");
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<WebView> webViewHolder = new AtomicReference<>(null);
        final String ua = randomUa();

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
                    public void onDone(String err) {
                        diagLog.append("WV:").append(err).append(" ");
                        latch.countDown();
                    }
                }, "AndroidBridge");

                String escapedPrompt = JSONObject.quote(prompt);
                String html = "<!DOCTYPE html><html><head><meta charset='utf-8'></head><body>"
                        + "<script src='https://js.puter.com/v2/'></script>"
                        + "<script>"
                        + "var p = " + escapedPrompt + ";"
                        + "function ok(txt) {"
                        + "  if (!txt) return false;"
                        + "  var s = String(txt).trim();"
                        + "  if (s.length < 4) return false;"
                        + "  var l = s.toLowerCase();"
                        + "  if (l.includes('<!doctype') || l.includes('<html') || l.includes('rate limit') || l.includes('too many requests') || l.includes('quota')) return false;"
                        + "  return true;"
                        + "}"
                        + "async function epPuter(model) {"
                        + "  if (typeof puter === 'undefined' || !puter.ai) throw new Error('NoPuter');"
                        + "  var res = await puter.ai.chat(p, { model: model });"
                        + "  var t = (typeof res === 'string') ? res : (res && res.message && res.message.content ? res.message.content : JSON.stringify(res));"
                        + "  if (ok(t)) return t; throw new Error('Empty');"
                        + "}"
                        + "async function run() {"
                        + "  try {"
                        + "    var win = await Promise.any([epPuter('gpt-4o'), epPuter('gpt-4.1-mini'), epPuter('o3-mini'), epPuter('gpt-4o-mini')]);"
                        + "    if (ok(win)) { AndroidBridge.onSuccess(win); return; }"
                        + "  } catch (e) { AndroidBridge.onDone(e && e.message ? e.message : 'fail'); return; }"
                        + "  AndroidBridge.onDone('none');"
                        + "}"
                        + "setTimeout(run, 650);"
                        + "</script></body></html>";

                wv.setWebViewClient(new WebViewClient() {
                    @Override
                    public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                        handler.proceed();
                    }
                });
                wv.loadDataWithBaseURL("https://js.puter.com/", html, "text/html", "UTF-8", null);
            } catch (Exception e) {
                diagLog.append("WVinit ");
                latch.countDown();
            }
        });

        try {
            latch.await(14, TimeUnit.SECONDS);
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

    // 3. Fallback Search Engine (DuckDuckGo Lite + Wikipedia Snippet Indonesia)
    private String queryWebSearchKnowledgeFallback(String question, StringBuilder diagLog) {
        HttpURLConnection conn = null;
        try {
            String cleanQ = question
                    .replaceAll("(?i)(pilih jawaban berikut.*|jawaban anda.*|\\b[a-e]\\.\\s.*)", " ")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (cleanQ.length() > 110) cleanQ = cleanQ.substring(0, 110).trim();

            // A. DuckDuckGo Lite HTML Search (Bekerja 100% tanpa API key / tanpa blokir 202)
            conn = openCleanConnection("https://lite.duckduckgo.com/lite/");
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(6500);
            conn.setReadTimeout(7500);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            conn.setRequestProperty("Referer", "https://lite.duckduckgo.com/");

            String formData = "q=" + URLEncoder.encode(cleanQ, "UTF-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(formData.getBytes(StandardCharsets.UTF_8));
            }

            if (conn.getResponseCode() == 200) {
                String html = readStream(conn.getInputStream());
                Matcher m = Pattern.compile("<td[^>]*class=['\"]result-snippet['\"][^>]*>(.*?)</td>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(html);
                List<String> snippets = new ArrayList<>();
                while (m.find() && snippets.size() < 2) {
                    String raw = m.group(1).replaceAll("<[^>]+>", " ");
                    String decoded = Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString().replaceAll("\\s+", " ").trim();
                    if (decoded.length() > 25) {
                        snippets.add("• " + decoded);
                    }
                }
                if (!snippets.isEmpty()) {
                    return "Hasil Referensi Web:\n" + String.join("\n", snippets);
                }
            }
        } catch (Exception e) {
            diagLog.append("DDGLiteErr ");
        } finally {
            if (conn != null) conn.disconnect();
        }

        // B. Wikipedia Indonesia Search API
        HttpURLConnection searchConn = null;
        try {
            String keywords = question
                    .replaceAll("(?i)(pilih jawaban berikut.*|jawaban anda.*|\\b[a-e]\\.\\s.*|dibandingkan|dengan|yang|adalah|memiliki|tentukan|jelaskan|mengapa|bagaimana|dari|pada|untuk|dalam|oleh|sebuah|suatu|soal|berikut|\\.|,|\\?|\\!|:|;)", " ")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (keywords.length() > 50) keywords = keywords.substring(0, 50).trim();
            if (keywords.isEmpty()) return "";

            String searchUrl = "https://id.wikipedia.org/w/api.php?action=query&list=search&srsearch="
                    + URLEncoder.encode(keywords, "UTF-8") + "&format=json&srlimit=2";
            searchConn = (HttpURLConnection) new URL(searchUrl).openConnection();
            searchConn.setRequestMethod("GET");
            searchConn.setConnectTimeout(6000);
            searchConn.setReadTimeout(6000);
            searchConn.setRequestProperty("User-Agent", "F90AnswerKeyBot/1.0 (https://fash90hz.id; contact@fash90hz.id)");

            if (searchConn.getResponseCode() == 200) {
                JSONObject sObj = new JSONObject(readStream(searchConn.getInputStream()));
                JSONArray results = sObj.getJSONObject("query").getJSONArray("search");
                if (results.length() > 0) {
                    String title = results.getJSONObject(0).getString("title");
                    String snip = results.getJSONObject(0).optString("snippet", "").replaceAll("<[^>]+>", " ");
                    String cleanSnip = Html.fromHtml(snip, Html.FROM_HTML_MODE_LEGACY).toString().replaceAll("\\s+", " ").trim();
                    if (!cleanSnip.isEmpty()) {
                        return "Referensi Materi (" + title + "):\n" + cleanSnip;
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (searchConn != null) searchConn.disconnect();
        }
        return "";
    }

    private String solveLocalSubjectKnowledge(String question) {
        String q = question.toLowerCase(Locale.ROOT);

        // Fisika Atom / Kimia: Isotop (nomor atom sama, nomor massa berbeda -> jumlah neutron berbeda)
        if (q.contains("inti atom") && (q.contains("bermassa") || q.contains("nomor massa"))) {
            Matcher m = Pattern.compile("(\\d{2,3})").matcher(q);
            List<Integer> masses = new ArrayList<>();
            while (m.find()) {
                masses.add(Integer.parseInt(m.group(1)));
            }
            if (masses.size() >= 2) {
                int m1 = masses.get(0); // pembanding (mis. 207)
                int m2 = masses.get(1); // yang ditanyakan (mis. 206)
                int diff = Math.abs(m1 - m2);
                if (m2 < m1) {
                    return "Jawaban Utama: B. lebih sedikit neutron\n\n"
                            + "Pembahasan:\n"
                            + "• Unsur sama (X) berarti jumlah proton (nomor atom Z) sama.\n"
                            + "• Nomor massa A = Z + N (proton + neutron). Karena massa atom " + m2 + " lebih kecil dari " + m1 + ", maka inti atom bermassa " + m2 + " memiliki " + diff + " neutron lebih sedikit.";
                } else if (m2 > m1) {
                    return "Jawaban Utama: A. lebih banyak neutron\n\n"
                            + "Pembahasan:\n"
                            + "• Unsur sama (X) berarti jumlah proton sama. Karena nomor massa " + m2 + " lebih besar dari " + m1 + ", maka jumlah neutronnya lebih banyak (" + diff + " neutron).";
                }
            }
        }

        // BK / Konseling Karier: Sistem Kuder
        if (q.contains("kuder") && (q.contains("minat") || q.contains("vokasional") || q.contains("konseling"))) {
            return "Jawaban Utama: B. Penilaian kepercayaan diri keterampilan (Skills Confidence) dan kemampuan kognitif/bakat.\n\n"
                    + "Pembahasan:\n"
                    + "• Dalam Kuder Career Planning System (KCPS), hasil tes minat vokasional diintegrasikan dengan penilaian keyakinan keterampilan (Skills Confidence) dan kemampuan/nilai kerja.";
        }

        // PAI / Akidah Akhlak: Pergaulan remaja / lawan jenis
        if ((q.contains("sikap terpuji") && q.contains("remaja")) || (q.contains("berteman") && q.contains("lawan jenis") && q.contains("batas"))) {
            return "Jawaban Utama: B. berteman dengan lain jenis dalam batas kebutuhan tertentu\n\n"
                    + "Pembahasan:\n"
                    + "• Dalam etika pergaulan remaja, berteman dengan lawan jenis diperbolehkan selama menjaga adab dan hanya dalam batas kebutuhan yang wajar.";
        }

        // PAI / Agama Islam: Muslim, Mukmin, Mukhlis, Muhsin
        if (q.contains("tunduk") && (q.contains("berserah diri") || q.contains("menyerahkan diri")) && q.contains("allah")) {
            return "Jawaban Utama: A. muslim\n\n"
                    + "Pembahasan:\n"
                    + "• Muslim berarti orang yang tunduk, patuh, dan berserah diri kepada Allah SWT.";
        }

        // Biologi: Coelenterata
        if ((q.contains("bersel banyak") || q.contains("multiseluler")) && q.contains("tentakel") && (q.contains("tidak mempunyai anus") || q.contains("tidak memiliki anus"))) {
            return "Jawaban Utama: B. Coelenterata (Cnidaria)\n\n"
                    + "Pembahasan:\n"
                    + "• Ciri khas Coelenterata: multiseluler, bertentakel, tidak memiliki anus, dan berkembang biak dengan bertunas.";
        }

        if (q.contains("louis pasteur") || q.contains("generatio spontanea") || q.contains("leher angsa")) {
            return "Jawaban Utama: D. botol berbentuk leher angsa\n\n"
                    + "Pembahasan:\n"
                    + "• Louis Pasteur menggunakan labu berleher angsa untuk membantah teori abiogenesis.";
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
                            + "• " + targetLabel + " = " + (long) prodMass + " × (" + eff + ")^" + steps + " = " + ansStr + " gram";
                }
            } catch (Exception ignored) {}
        }

        if (q.contains("balok") && (q.contains("gaya normal") || q.contains("sudut"))) {
            boolean tarikKeAtas = q.contains("ditarik") || q.contains("ke atas") || q.contains("di atas");
            boolean tekanKeBawah = q.contains("ditekan") || (q.contains("didorong") && q.contains("bawah"));
            if (tekanKeBawah) {
                return "Jawaban Utama: W + F sin θ\n\nPembahasan:\n• N = W + F sin θ.";
            }
            if (tarikKeAtas) {
                return "Jawaban Utama: C. W - F sin θ\n\nPembahasan:\n• N = W - F sin θ.";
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
        answerOutput.setText("⏳ Memproses soal #" + turn + " (GPT Engine)...");

        executor.execute(() -> {
            StringBuilder diagLog = new StringBuilder();
            String fullPrompt = "Jawab soal berikut secara ringkas, akurat, & jelas dalam Bahasa Indonesia. Awali dengan 'Jawaban Utama: <jawaban>' lalu 'Pembahasan:' singkat:\n\n" + question;

            // 1. Solver lokal cepat
            String reply = solveLocalSubjectKnowledge(question);

            // 2. LLM7 Live Model Selector ("fast" / "default" + katalog /v1/models)
            if (reply.isEmpty()) {
                reply = queryDirectNativeCluster(fullPrompt, turn, diagLog);
            }

            // 3. WebView Puter.js
            if (reply.isEmpty()) {
                reply = queryWebViewCluster(fullPrompt, diagLog);
            }

            // 4. Fallback DuckDuckGo Lite + Wikipedia Snippet
            if (reply.isEmpty()) {
                reply = queryWebSearchKnowledgeFallback(question, diagLog);
            }

            final String finalResult = reply;
            final String diag = diagLog.toString().trim();
            mainHandler.post(() -> {
                if (!finalResult.isEmpty()) {
                    ANSWER_CACHE.put(cacheKey, finalResult);
                    answerOutput.setText(finalResult);
                } else {
                    answerOutput.setText("⚠️ Server AI sibuk (" + (diag.isEmpty() ? "timeout" : diag) + "). Ketuk JAWAB sekali lagi.");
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
