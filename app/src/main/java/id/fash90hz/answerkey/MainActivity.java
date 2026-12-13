package id.fash90hz.answerkey;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

public class MainActivity extends Activity {

    public static final String PREFS_NAME = "f90_native_prefs";
    public static final String KEY_IS_PRO = "is_pro_active";

    private static final int REQ_OVERLAY_PERMISSION = 9001;
    private static final int REQ_FILE_CHOOSER = 9002;
    private static final int REQ_NOTIF_PERMISSION = 9003;

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF_PERMISSION);
            }
        }

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        webView.addJavascriptInterface(new AndroidModBridge(), "AndroidModBridge");
        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE_CHOOSER);
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
                return true;
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    private boolean isProUnlocked() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        return prefs.getBoolean(KEY_IS_PRO, false);
    }

    public class AndroidModBridge {
        @JavascriptInterface
        public boolean isNativeApp() {
            return true;
        }

        @JavascriptInterface
        public boolean isOverlayRunning() {
            return FloatingModService.isRunning;
        }

        @JavascriptInterface
        public void setProActive(boolean active) {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            prefs.edit().putBoolean(KEY_IS_PRO, active).commit();

            if (!active && FloatingModService.isRunning) {
                runOnUiThread(() -> {
                    stopService(new Intent(MainActivity.this, FloatingModService.class));
                    syncOverlayStateToWeb(false);
                });
            }
        }

        @JavascriptInterface
        public void startOverlay() {
            runOnUiThread(() -> {
                if (!isProUnlocked()) {
                    Toast.makeText(MainActivity.this, "Fitur Bot Mengambang khusus pengguna PRO! Silakan Upgrade / Login PRO.", Toast.LENGTH_LONG).show();
                    syncOverlayStateToWeb(false);
                    return;
                }

                if (!Settings.canDrawOverlays(MainActivity.this)) {
                    Toast.makeText(MainActivity.this, "Aktifkan izin 'Tampilkan di atas aplikasi lain' untuk F90 Answer Key", Toast.LENGTH_LONG).show();
                    Intent intent = new Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())
                    );
                    startActivityForResult(intent, REQ_OVERLAY_PERMISSION);
                    syncOverlayStateToWeb(false);
                } else {
                    launchFloatingService();
                }
            });
        }

        @JavascriptInterface
        public void stopOverlay() {
            runOnUiThread(() -> {
                stopService(new Intent(MainActivity.this, FloatingModService.class));
                syncOverlayStateToWeb(false);
                Toast.makeText(MainActivity.this, "Bot Mengambang dinonaktifkan", Toast.LENGTH_SHORT).show();
            });
        }
    }

    private void launchFloatingService() {
        if (!isProUnlocked()) {
            syncOverlayStateToWeb(false);
            return;
        }
        try {
            Intent svc = new Intent(this, FloatingModService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
            syncOverlayStateToWeb(true);
            Toast.makeText(this, "Bot Mengambang PRO Aktif! Tetap muncul walau keluar aplikasi.", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            syncOverlayStateToWeb(false);
            Toast.makeText(this, "Gagal menjalankan overlay: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void syncOverlayStateToWeb(boolean active) {
        if (webView != null) {
            webView.post(() -> webView.evaluateJavascript(
                    "if(window.onAndroidOverlayStateChanged) window.onAndroidOverlayStateChanged(" + active + ");",
                    null
            ));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncOverlayStateToWeb(FloatingModService.isRunning && isProUnlocked());
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY_PERMISSION) {
            if (Settings.canDrawOverlays(this) && isProUnlocked()) {
                launchFloatingService();
            } else {
                syncOverlayStateToWeb(false);
                Toast.makeText(this, "Izin overlay ditolak atau akun belum PRO", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_FILE_CHOOSER) {
            if (filePathCallback != null) {
                Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
