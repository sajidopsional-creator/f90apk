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
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FloatingModService extends Service {

    public static volatile boolean isRunning = false;

    private static final String CHANNEL_ID = "f90_overlay_channel";
    private WindowManager windowManager;
    private WindowManager.LayoutParams layoutParams;
    private LinearLayout rootContainer;
    private LinearLayout bubbleView;
    private LinearLayout panelView;
    private EditText questionInput;
    private TextView answerOutput;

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
                .setContentTitle("F90 AI MOD PRO • Overlay Aktif")
                .setContentText("Ketuk bubble F90 PRO di layar untuk jawab soal di atas aplikasi lain")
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

        // 1. BUBBLE MINI PRO (TETAP MENGAPUNG SAAT KELUAR BROWSER)
        bubbleView = new LinearLayout(this);
        bubbleView.setOrientation(LinearLayout.HORIZONTAL);
        bubbleView.setGravity(Gravity.CENTER);
        bubbleView.setPadding(dp(14), dp(10), dp(14), dp(10));
        bubbleView.setBackground(roundBg(Color.parseColor("#2C54E2"), 99, Color.parseColor("#FACC15"), 2));

        TextView bubbleText = new TextView(this);
        bubbleText.setText("🤖 F90 PRO");
        bubbleText.setTextColor(Color.WHITE);
        bubbleText.setTextSize(13f);
        bubbleText.setTypeface(null, Typeface.BOLD);
        bubbleView.addView(bubbleText);

        // 2. PANEL EXPANDED PRO (JAWAB SOAL DI ATAS APLIKASI LAIN)
        panelView = new LinearLayout(this);
        panelView.setOrientation(LinearLayout.VERTICAL);
        panelView.setVisibility(View.GONE);
        panelView.setBackground(roundBg(Color.parseColor("#F4F6FC"), 18, Color.parseColor("#3B66F5"), 2));
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(dp(310), WindowManager.LayoutParams.WRAP_CONTENT);
        panelView.setLayoutParams(panelLp);

        // Header Panel
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(10));
        header.setBackground(roundBg(Color.parseColor("#2C54E2"), 16, 0, 0));

        TextView title = new TextView(this);
        title.setText("🤖 F90 AI MOD • PRO OVERLAY");
        title.setTextColor(Color.WHITE);
        title.setTextSize(12.5f);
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

        questionInput = new EditText(this);
        questionInput.setHint("Tempel / ketik soal dari browser...");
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
        pasteSolveBtn.setOnClickListener(v -> pasteFromClipboardAndSolve());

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
        answerOutput.setText("Siap (Mode PRO)! Salin soal di browser/aplikasi lain lalu tekan TEMPEL & JAWAB.");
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

    private void toggleExpanded(boolean expand) {
        if (expand) {
            bubbleView.setVisibility(View.GONE);
            panelView.setVisibility(View.VISIBLE);
            layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        } else {
            panelView.setVisibility(View.GONE);
            bubbleView.setVisibility(View.VISIBLE);
            layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        }
        windowManager.updateViewLayout(rootContainer, layoutParams);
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

    private void pasteFromClipboardAndSolve() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence txt = clip.getItemAt(0).coerceToText(this);
                if (txt != null && txt.length() > 0) {
                    String q = txt.toString().trim();
                    questionInput.setText(q);
                    solveQuestion(q);
                    return;
                }
            }
        }
        answerOutput.setText("Clipboard kosong. Blok & Salin soal terlebih dahulu di browser/aplikasi lain.");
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
        answerOutput.setText("Sedang mencari kunci jawaban...");
        executor.execute(() -> {
            try {
                URL url = new URL("https://text.pollinations.ai/openai");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(15000);
                conn.setDoOutput(true);

                JSONObject msg = new JSONObject();
                msg.put("role", "user");
                msg.put("content", "Jawab soal berikut secara ringkas & tepat dalam Bahasa Indonesia. Awali dengan 'Jawaban Utama: <jawaban>' lalu 'Pembahasan:' singkat:\n\n" + question);

                JSONArray messages = new JSONArray();
                messages.put(msg);

                JSONObject payload = new JSONObject();
                payload.put("model", "openai");
                payload.put("messages", messages);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }

                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();

                JSONObject resJson = new JSONObject(sb.toString());
                String reply = resJson.getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .getString("content")
                        .trim();

                mainHandler.post(() -> answerOutput.setText(reply));
            } catch (Exception e) {
                mainHandler.post(() -> answerOutput.setText("Gagal terhubung ke server AI. Pastikan internet aktif."));
            }
        });
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        if (rootContainer != null && windowManager != null) {
            try {
                windowManager.removeView(rootContainer);
            } catch (Exception ignored) {}
        }
        executor.shutdownNow();
        super.onDestroy();
    }
}
