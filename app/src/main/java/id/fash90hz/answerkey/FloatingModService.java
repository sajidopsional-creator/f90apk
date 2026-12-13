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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FloatingModService extends Service {

    public static volatile boolean isRunning = false;

    private static final String CHANNEL_ID = "f90_overlay_channel";
    private static final String BROWSER_UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";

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
                .setContentTitle("F90 AI MOD PRO • Deteksi Soal Aktif")
                .setContentText("Salin soal di browser atau ketuk bubble F90 PRO untuk deteksi otomatis")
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

        // 1. BUBBLE MINI PRO (TETAP MENGAPUNG SAAT KELUAR BROWSER)
        bubbleView = new LinearLayout(this);
        bubbleView.setOrientation(LinearLayout.HORIZONTAL);
        bubbleView.setGravity(Gravity.CENTER);
        bubbleView.setPadding(dp(14), dp(10), dp(14), dp(10));
        bubbleView.setBackground(roundBg(Color.parseColor("#2C54E2"), 99, Color.parseColor("#FACC15"), 2));

        bubbleText = new TextView(this);
        bubbleText.setText("🤖 F90 PRO • AUTO");
        bubbleText.setTextColor(Color.WHITE);
        bubbleText.setTextSize(12.5f);
        bubbleText.setTypeface(null, Typeface.BOLD);
        bubbleView.addView(bubbleText);

        // 2. PANEL EXPANDED PRO (DETEKSI & JAWAB SOAL DI ATAS APLIKASI LAIN)
        panelView = new LinearLayout(this);
        panelView.setOrientation(LinearLayout.VERTICAL);
        panelView.setVisibility(View.GONE);
        panelView.setBackground(roundBg(Color.parseColor("#F4F6FC"), 18, Color.parseColor("#3B66F5"), 2));
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(dp(315), WindowManager.LayoutParams.WRAP_CONTENT);
        panelView.setLayoutParams(panelLp);

        // Header Panel
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(10));
        header.setBackground(roundBg(Color.parseColor("#2C54E2"), 16, 0, 0));

        TextView title = new TextView(this);
        title.setText("🤖 F90 AI MOD • DETEKSI SOAL");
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

        // Body Panel
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(10), dp(10), dp(10), dp(10));

        // Baris Fitur Deteksi Soal Otomatis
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

        // Tombol Aksi Cepat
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
        solveBtn.setOnClickListener(v -> solveQuestion(questionInput.getText().toString().trim()));

        btnRow.addView(pasteSolveBtn);
        btnRow.addView(solveBtn);
        body.addView(btnRow);

        // Kotak Jawaban
        ScrollView scroll = new ScrollView(this);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, dp(155));
        scrollLp.topMargin = dp(8);
        scroll.setLayoutParams(scrollLp);
        scroll.setBackground(roundBg(Color.parseColor("#ECFDF5"), 12, Color.parseColor("#10B981"), 1));
        scroll.setPadding(dp(10), dp(8), dp(10), dp(8));

        answerOutput = new TextView(this);
        answerOutput.setText("👁️ Auto-Deteksi Soal AKTIF! Blok & Salin soal di browser, overlay akan otomatis mendeteksi dan menjawab.");
        answerOutput.setTextColor(Color.parseColor("#065F46"));
        answerOutput.setTextSize(12.5f);
        scroll.addView(answerOutput);
        body.addView(scroll);

        // Tombol Nonaktifkan Permanen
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
            bubbleText.setText("🤖 F90 PRO • AUTO");
            answerOutput.setText("👁️ Auto-Deteksi Soal AKTIF! Salin soal di browser untuk dijawab otomatis.");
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
                answerOutput.setText("🔍 Soal terdeteksi! Mencari jawaban terbaik...");
                solveQuestion(detected);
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
                        solveQuestion(latest);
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

    private String extractAiText(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("<!DOCTYPE") || trimmed.startsWith("<html")) {
            return "";
        }
        if (trimmed.startsWith("{")) {
            try {
                JSONObject obj = new JSONObject(trimmed);
                if (obj.has("choices")) {
                    JSONArray choices = obj.getJSONArray("choices");
                    if (choices.length() > 0) {
                        JSONObject first = choices.getJSONObject(0);
                        if (first.has("message")) {
                            return first.getJSONObject("message").optString("content", "").trim();
                        }
                        if (first.has("text")) {
                            return first.optString("text", "").trim();
                        }
                    }
                }
                if (obj.has("content")) {
                    return obj.optString("content", "").trim();
                }
                if (obj.has("response")) {
                    return obj.optString("response", "").trim();
                }
            } catch (Exception ignored) {}
        }
        return trimmed;
    }

    private String queryPollinationsGet(String prompt, String model) {
        HttpURLConnection conn = null;
        try {
            String encoded = URLEncoder.encode(prompt, "UTF-8");
            String urlStr = "https://text.pollinations.ai/" + encoded + "?model=" + model + "&seed=90";
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", BROWSER_UA);
            conn.setRequestProperty("Accept", "text/plain, application/json, */*");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(22000);

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                return extractAiText(readStream(conn.getInputStream()));
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return "";
    }

    private String queryPollinationsPost(String endpoint, String prompt, String model) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(endpoint);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", BROWSER_UA);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(22000);
            conn.setDoOutput(true);

            JSONObject sysMsg = new JSONObject();
            sysMsg.put("role", "system");
            sysMsg.put("content", "Kamu adalah asisten kunci jawaban sekolah F90 AI. Jawab soal dalam Bahasa Indonesia secara ringkas, akurat, diawali 'Jawaban Utama: <jawaban>' lalu 'Pembahasan:' singkat.");

            JSONObject userMsg = new JSONObject();
            userMsg.put("role", "user");
            userMsg.put("content", prompt);

            JSONArray messages = new JSONArray();
            messages.put(sysMsg);
            messages.put(userMsg);

            JSONObject payload = new JSONObject();
            payload.put("model", model);
            payload.put("messages", messages);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                return extractAiText(readStream(conn.getInputStream()));
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return "";
    }

    private String solveLocalMathFallback(String question) {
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
                    String xFmt = (x == Math.floor(x)) ? String.valueOf((long) x) : String.format("%.4f", x);
                    return "Jawaban Utama: x = " + xFmt + "\n\nPembahasan (Mode Cepat):\n1. " + cleaned + "\n2. x = (" + c + " - (" + b + ")) / " + a + " = " + xFmt;
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    private void solveQuestion(String question) {
        if (!isProAllowed()) {
            stopSelf();
            return;
        }
        if (question.isEmpty()) {
            answerOutput.setText("Masukkan atau tempel teks soal terlebih dahulu.");
            return;
        }
        lastDetectedQuestion = question;
        answerOutput.setText("⏳ Menghubungkan ke AI & menganalisis soal...");

        executor.execute(() -> {
            String fullPrompt = "Jawab soal berikut secara ringkas & tepat dalam Bahasa Indonesia. Awali dengan 'Jawaban Utama: <jawaban>' lalu 'Pembahasan:' singkat:\n\n" + question;

            // Jalur 1: Pollinations GET Direct
            String reply = queryPollinationsGet(fullPrompt, "openai");

            // Jalur 2: Pollinations POST Root
            if (reply.isEmpty()) {
                reply = queryPollinationsPost("https://text.pollinations.ai/", question, "openai");
            }

            // Jalur 3: Pollinations POST OpenAI Endpoint
            if (reply.isEmpty()) {
                reply = queryPollinationsPost("https://text.pollinations.ai/openai", question, "openai");
            }

            // Jalur 4: Pollinations GET Model Mistral Cadangan
            if (reply.isEmpty()) {
                reply = queryPollinationsGet(fullPrompt, "mistral");
            }

            // Jalur 5: Solver Matematika Lokal jika semua server cloud sibuk
            if (reply.isEmpty()) {
                reply = solveLocalMathFallback(question);
            }

            final String finalResult = reply;
            mainHandler.post(() -> {
                if (!finalResult.isEmpty()) {
                    answerOutput.setText(finalResult);
                } else {
                    answerOutput.setText("⚠️ Server AI sedang sibuk/limit sementara. Ketuk tombol JAWAB sekali lagi untuk mencoba jalur cadangan.");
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
