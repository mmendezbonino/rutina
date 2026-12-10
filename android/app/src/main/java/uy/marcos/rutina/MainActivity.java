package uy.marcos.rutina;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.graphics.Insets;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.window.OnBackInvokedDispatcher;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** La app de rutina (la misma web publicada) dentro de Android, con avisos nativos para el fin del descanso. */
public class MainActivity extends Activity {
    static final String URL = "https://mmendezbonino.github.io/rutina/";
    static final String HOST = "mmendezbonino.github.io";
    private WebView web;
    private ValueCallback<Uri[]> fileCb;
    private Health health;
    private Music music;
    private boolean musicWanted = false;

    /** Manda una respuesta de Health Connect a la página. */
    void hcReply(final String id, final String json) {
        runOnUiThread(() -> {
            if (web == null) return;
            String js = "window.__hcCb&&window.__hcCb(" + org.json.JSONObject.quote(id) + "," + json + ")";
            web.evaluateJavascript(js, null);
        });
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Notif.channel(this);
        health = new Health(this, this::hcReply);
        music = new Music(this, json -> runOnUiThread(() -> { if (web != null) web.evaluateJavascript("window.__music&&window.__music(" + json + ")", null); }));
        web = new WebView(this);
        web.setBackgroundColor(0xFFF4F6FA);
        if (Build.VERSION.SDK_INT >= 35) {
            // Android 15+ dibuja la app detrás de las barras del sistema: arriba una franja azul (como el encabezado)
            // y abajo una blanca (como la barra de pestañas), del alto de cada barra o del teclado
            final LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            final View top = new View(this), bottom = new View(this);
            top.setBackgroundColor(0xFF0B2A6B);
            bottom.setBackgroundColor(0xFFFFFFFF);
            root.addView(top, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0));
            root.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            root.addView(bottom, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0));
            root.setOnApplyWindowInsetsListener((v, ins) -> {
                Insets bars = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime = ins.getInsets(WindowInsets.Type.ime());
                top.getLayoutParams().height = bars.top;
                bottom.getLayoutParams().height = Math.max(bars.bottom, ime.bottom);
                top.requestLayout(); bottom.requestLayout();
                return WindowInsets.CONSUMED;
            });
            setContentView(root);
            WindowInsetsController wic = getWindow().getInsetsController();
            if (wic != null) wic.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS | WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
        } else {
            setContentView(web);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            // botón/gesto "atrás" en Android 13+
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    () -> { if (web.canGoBack()) web.goBack(); else finish(); });
        }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(s.getUserAgentString() + " RutinaAndroid/1");
        web.addJavascriptInterface(new Bridge(), "RutinaNative");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { /* sin app para abrirlo */ }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try { startActivityForResult(p.createIntent(), 7); } catch (Exception e) { fileCb = null; return false; }
                return true;
            }
        });
        if (state != null) web.restoreState(state); else web.loadUrl(URL);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == 7 && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fileCb = null;
        } else {
            super.onActivityResult(req, res, data);
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == Health.REQ) hcReply("perm", health.status());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (musicWanted) music.start(); // al volver de habilitar el permiso o de la app de música
    }

    @Override
    protected void onPause() {
        super.onPause();
        music.stop();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    /** Lo que la página puede pedirle a Android. */
    class Bridge {
        @JavascriptInterface
        public void scheduleRest(double endMs) { startRest(endMs, ""); }

        /** Arranca el descanso: alarma de respaldo + cuenta regresiva en la pantalla de bloqueo. */
        @JavascriptInterface
        public void startRest(double endMs, String next) {
            Notif.schedule(MainActivity.this, (long) endMs);
            RestService.start(MainActivity.this, (long) endMs, next);
        }

        /** Hora en que termina el descanso según Android (cambia si tocaste +15 s o Saltar en la notificación); 0 si no hay. */
        @JavascriptInterface
        public double restEnd() { return RestService.end; }

        @JavascriptInterface
        public void cancelRest() { Notif.cancel(MainActivity.this); RestService.stop(MainActivity.this); }

        @JavascriptInterface
        public void keepScreenOn(final boolean on) {
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        @JavascriptInterface
        public int version() { return 9; }

        @JavascriptInterface
        public void remind(String title, String text) { Notif.remind(MainActivity.this, title, text); }

        /** Contador en la pulsera: "off", "media" o "notif". */
        @JavascriptInterface
        public void setWearMode(String m) { RestService.setWearMode(MainActivity.this, m == null ? "off" : m); }

        @JavascriptInterface
        public String wearMode() { return RestService.wearMode(MainActivity.this); }

        // ---------- música integrada (YT Music, Spotify…) ----------
        @JavascriptInterface
        public boolean musicGranted() { return music.granted(); }

        @JavascriptInterface
        public void musicGrant() { musicWanted = true; runOnUiThread(() -> music.grant(MainActivity.this)); }

        /** La página quiere ver la música (pantalla de entrenamiento abierta). */
        @JavascriptInterface
        public void musicStart() { musicWanted = true; runOnUiThread(() -> music.start()); }

        @JavascriptInterface
        public void musicStop() { musicWanted = false; runOnUiThread(() -> music.stop()); }

        /** "toggle", "next" o "prev". */
        @JavascriptInterface
        public void musicCmd(String c) { music.cmd(c == null ? "" : c); }

        @JavascriptInterface
        public void musicOpen(String pkg) { runOnUiThread(() -> music.open(MainActivity.this, pkg)); }

        /** Bajar la música mientras suena el pitido de fin de descanso. */
        @JavascriptInterface
        public void setDuck(boolean on) { getSharedPreferences("rutina", MODE_PRIVATE).edit().putBoolean("duck", on).apply(); }

        @JavascriptInterface
        public boolean duck() { return getSharedPreferences("rutina", MODE_PRIVATE).getBoolean("duck", true); }

        // ---------- Samsung Health / Health Connect ----------
        @JavascriptInterface
        public String hcStatus() { return health.status(); }

        @JavascriptInterface
        public void hcConnect() { runOnUiThread(() -> health.request()); }

        @JavascriptInterface
        public void hcRead(String id, String kind, double from, double to) { health.query(id, kind, (long) from, (long) to); }

        @JavascriptInterface
        public void hcWrite(String id, String clientId, double start, double end, String title, String notes) {
            health.writeSession(id, clientId, (long) start, (long) end, title, notes);
        }

        @JavascriptInterface
        public void hcDelete(String id, String clientId) { health.deleteSession(id, clientId); }

        @JavascriptInterface
        public String hcPkg() { return getPackageName(); }

        /** Abre los ajustes de Health Connect (para revisar permisos o qué apps comparten datos). */
        @JavascriptInterface
        public void hcSettings() {
            runOnUiThread(() -> {
                try { startActivity(new Intent("android.health.connect.action.HEALTH_HOME_SETTINGS")); }
                catch (Exception e) { try { startActivity(new Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, getPackageName())); } catch (Exception x) { /* nada */ } }
            });
        }

        /** Estado de los avisos: permiso, importancia del canal y si puede programar la alarma exacta. */
        @JavascriptInterface
        public String status() { return Notif.status(MainActivity.this); }

        /** Abre los ajustes de notificaciones de la app (o pide el permiso si nunca se pidió). */
        @JavascriptInterface
        public void openSettings() {
            runOnUiThread(() -> {
                try {
                    Intent i;
                    if (Build.VERSION.SDK_INT >= 26) {
                        i = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                    } else {
                        i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
                    }
                    startActivity(i);
                } catch (Exception e) { /* sin pantalla de ajustes */ }
            });
        }

        /** Programa un aviso de prueba dentro de unos segundos. */
        @JavascriptInterface
        public void test(int sec) { Notif.schedule(MainActivity.this, System.currentTimeMillis() + sec * 1000L); }
    }
}
