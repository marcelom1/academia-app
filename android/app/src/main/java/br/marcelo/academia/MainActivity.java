package br.marcelo.academia;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

/**
 * App Android do Academia, no mesmo modelo do app de finanças:
 * as telas vêm do GitHub Pages (atualizam sem reinstalar), o login com Google é pela janela nativa
 * e o próprio app baixa e instala as novas versões publicadas nas Releases do academia-app.
 */
public class MainActivity extends Activity {
    static final String BASE = "https://marcelom1.github.io/academia-app/";
    private static final int PICK_FILE = 1, SAVE_FILE = 2;
    static final int BG = 0xFF141517;

    private WebView web;
    private android.widget.FrameLayout root;
    private android.widget.LinearLayout rescue;     // tela de recuperação (quando o app não abre)
    private ValueCallback<Uri[]> fileCallback;
    private String pendingSave;                     // texto do arquivo esperando o usuário escolher onde salvar
    private boolean pageReady, jsReady;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable watchdog = () -> { if (!jsReady) showRescue(); };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().getDecorView().setBackgroundColor(BG);
        root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(BG);
        setContentView(root);
        health = new Health(this, code -> { js(code); return kotlin.Unit.INSTANCE; });
        createWeb();
        // depois de instalar um APK novo, começa com o cache das telas limpo (uma vez)
        android.content.SharedPreferences pr = getSharedPreferences("app", MODE_PRIVATE);
        if (!version().equals(pr.getString("ver", ""))) {
            try { web.clearCache(true); } catch (Exception ignored) { }
            pr.edit().putString("ver", version()).apply();
        }
        load(BASE);
    }

    private Health health;
    private long pausedAt = 0;
    @Override
    protected void onPause() { super.onPause(); pausedAt = System.currentTimeMillis(); }

    /** Carrega a página e arma o detector de travamento (12s sem a página dizer "estou pronta"). */
    private void load(String url) {
        jsReady = false; pageReady = false;
        ui.removeCallbacks(watchdog);
        ui.postDelayed(watchdog, 12_000);
        web.loadUrl(url);
    }

    private void createWeb() {
        if (web != null) { root.removeView(web); try { web.destroy(); } catch (Exception ignored) { } }
        web = new WebView(this);
        web.setBackgroundColor(BG);
        root.addView(web, 0, new android.widget.FrameLayout.LayoutParams(-1, -1));

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(s.getUserAgentString() + " AcademiaAndroid/" + version());
        web.addJavascriptInterface(new Bridge(), "Android");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                String url = req.getUrl().toString();
                if (url.startsWith(BASE) || url.contains(".firebaseapp.com/")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, req.getUrl())); } catch (Exception ignored) { }
                return true;  // links de fora abrem no navegador
            }
            @Override
            public void onPageFinished(WebView v, String url) { pageReady = true; }
            @Override  // a parte que desenha as telas morreu: recria em vez de ficar congelado
            public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                ui.post(() -> { createWeb(); load(BASE); });
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override  // "Importar backup" escolhe um arquivo
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                try { startActivityForResult(Intent.createChooser(i, "Escolha o backup"), PICK_FILE); }
                catch (Exception e) { fileCallback = null; return false; }
                return true;
            }
        });
    }

    /* ---------- recuperação ---------- */
    private void showRescue() {
        if (rescue != null) { rescue.setVisibility(android.view.View.VISIBLE); return; }
        rescue = new android.widget.LinearLayout(this);
        rescue.setOrientation(android.widget.LinearLayout.VERTICAL);
        rescue.setGravity(android.view.Gravity.CENTER);
        rescue.setBackgroundColor(BG);
        int pad = (int) (28 * getResources().getDisplayMetrics().density);
        rescue.setPadding(pad, pad, pad, pad);
        android.widget.TextView t = new android.widget.TextView(this);
        t.setText("O app está demorando para abrir");
        t.setTextColor(0xFFECECEE); t.setTextSize(20); t.setGravity(android.view.Gravity.CENTER);
        android.widget.TextView d = new android.widget.TextView(this);
        d.setText("\nConfira a internet e tente de novo. Se não resolver, toque em Reparar: limpa a cópia guardada das telas. As pesagens ficam salvas no Firebase.\n");
        d.setTextColor(0xFF9A9CA3); d.setTextSize(15); d.setGravity(android.view.Gravity.CENTER);
        rescue.addView(t); rescue.addView(d);
        rescue.addView(button("Tentar de novo", v -> { rescue.setVisibility(android.view.View.GONE); load(BASE); }));
        rescue.addView(button("Reparar app", v -> repair()));
        rescue.addView(button("Abrir no navegador", v -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BASE))); } catch (Exception ignored) { } }));
        root.addView(rescue, new android.widget.FrameLayout.LayoutParams(-1, -1));
    }

    private android.widget.Button button(String label, android.view.View.OnClickListener l) {
        android.widget.Button b = new android.widget.Button(this);
        b.setText(label); b.setAllCaps(false); b.setOnClickListener(l);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = (int) (10 * getResources().getDisplayMetrics().density);
        b.setLayoutParams(lp);
        return b;
    }

    /** Limpa o cache das telas e o service worker, e carrega de novo. */
    private void repair() {
        if (rescue != null) rescue.setVisibility(android.view.View.GONE);
        createWeb();
        try { web.clearCache(true); } catch (Exception ignored) { }
        ui.postDelayed(() -> load(BASE + "?repair=1"), 600);
    }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // mais de 30 min em segundo plano: recarrega para pegar a versão nova das telas
        if (pageReady && pausedAt > 0 && System.currentTimeMillis() - pausedAt > 30 * 60_000L) { load(BASE); return; }
        if (pageReady) web.evaluateJavascript("window.onAndroidResume && onAndroidResume()", null);
    }

    @Override
    public void onBackPressed() {
        if (pageReady) web.evaluateJavascript("window.onAndroidBack ? onAndroidBack() : false", v -> {
            if (!"true".equals(v)) { if (web.canGoBack()) web.goBack(); else finish(); }
        });
        else super.onBackPressed();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == Health.REQ) { health.onResult(); return; }
        if (req == SAVE_FILE) {
            String text = pendingSave; pendingSave = null;
            boolean ok = false;
            if (res == RESULT_OK && data != null && data.getData() != null && text != null) {
                try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                    out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)); ok = true;
                } catch (Exception e) { ok = false; }
            }
            js("window.onFileSaved && onFileSaved(" + (ok ? "true" : (res == RESULT_OK ? "false" : "null")) + ")");
            return;
        }
        if (req == PICK_FILE && fileCallback != null) {
            Uri[] result = (res == RESULT_OK && data != null && data.getData() != null) ? new Uri[]{data.getData()} : null;
            fileCallback.onReceiveValue(result);
            fileCallback = null;
        }
    }

    void js(String code) { runOnUiThread(() -> web.evaluateJavascript(code, null)); }

    /** "Salvar como" do Android (Downloads, Drive...): o WebView não salva downloads sozinho. */
    void saveFile(String name, String text) {
        runOnUiThread(() -> {
            pendingSave = text;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, name);
            try { startActivityForResult(i, SAVE_FILE); }
            catch (Exception e) { pendingSave = null; js("window.onFileSaved && onFileSaved(false)"); }
        });
    }

    /** Login com Google pela janela nativa (Credential Manager). Devolve o idToken para as telas, que entram no Firebase com ele. */
    void googleSignIn(String webClientId) {
        runOnUiThread(() -> {
            try {
                androidx.credentials.CredentialManager cm = androidx.credentials.CredentialManager.create(this);
                com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption opt =
                        new com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption.Builder(webClientId).build();
                androidx.credentials.GetCredentialRequest req = new androidx.credentials.GetCredentialRequest.Builder().addCredentialOption(opt).build();
                cm.getCredentialAsync(this, req, new CancellationSignal(), ui::post,
                        new androidx.credentials.CredentialManagerCallback<androidx.credentials.GetCredentialResponse, androidx.credentials.exceptions.GetCredentialException>() {
                    @Override public void onResult(androidx.credentials.GetCredentialResponse r) {
                        androidx.credentials.Credential c = r.getCredential();
                        if (c instanceof androidx.credentials.CustomCredential
                                && com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(c.getType())) {
                            try {
                                String token = com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
                                        .createFrom(((androidx.credentials.CustomCredential) c).getData()).getIdToken();
                                googleResult(token, null);
                            } catch (Exception e) { googleResult(null, "Login do Google inválido: " + e.getMessage()); }
                        } else googleResult(null, "O Google devolveu um tipo de login inesperado");
                    }
                    @Override public void onError(androidx.credentials.exceptions.GetCredentialException e) {
                        boolean cancel = e instanceof androidx.credentials.exceptions.GetCredentialCancellationException;
                        googleResult(null, cancel ? "cancelado" : (e.getType() + ": " + e.getMessage()));
                    }
                });
            } catch (Exception e) { googleResult(null, e.toString()); }
        });
    }
    private void googleResult(String token, String err) {
        js("window.onGoogleToken && onGoogleToken(" + (token == null ? "null" : JSONObject.quote(token)) + ", " + (err == null ? "null" : JSONObject.quote(err)) + ")");
    }

    /** Baixa o APK novo do Release (academia-app é público) e abre o instalador do Android. */
    private void doUpdate(String assetUrl) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(assetUrl).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Accept", "application/octet-stream");
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {            // o GitHub redireciona para o arquivo
                String loc = c.getHeaderField("Location");
                c.disconnect();
                c = (HttpURLConnection) new URL(loc).openConnection();
                code = c.getResponseCode();
            }
            if (code != 200) throw new Exception("HTTP " + code);
            long total = c.getContentLengthLong();

            java.io.File f = ApkProvider.apkFile(this);
            f.getParentFile().mkdirs();
            try (InputStream in = c.getInputStream(); OutputStream out = new java.io.FileOutputStream(f)) {
                byte[] buf = new byte[65536]; long done = 0; int n, last = -1;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n); done += n;
                    if (total > 0) { int p = (int) (done * 99 / total); if (p != last) { last = p; js("window.onUpdateProgress && onUpdateProgress(" + p + ")"); } }
                }
            }
            Uri uri = Uri.parse("content://" + getPackageName() + ".apk/Academia.apk");
            Intent install = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            runOnUiThread(() -> startActivity(install));
            js("window.onUpdateProgress && onUpdateProgress(100)");
        } catch (Exception e) {
            String m = e.getMessage() == null ? e.toString() : e.getMessage();
            js("window.onUpdateError && onUpdateError(" + JSONObject.quote(m) + ")");
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Funções que a página chama via window.Android */
    class Bridge {
        @JavascriptInterface public void ready() {
            ui.post(() -> { jsReady = true; ui.removeCallbacks(watchdog); if (rescue != null) rescue.setVisibility(android.view.View.GONE); });
        }
        @JavascriptInterface public String version() { return MainActivity.this.version(); }
        @JavascriptInterface public void setWidget(String json) { WidgetProvider.save(MainActivity.this, json); }
        @JavascriptInterface public String hcStatus() { return health.status(); }
        @JavascriptInterface public void hcConnect() { runOnUiThread(() -> health.connect()); }
        @JavascriptInterface public void hcGranted() { runOnUiThread(() -> health.granted()); }
        @JavascriptInterface public void hcSettings() { runOnUiThread(() -> health.openSettings()); }
        @JavascriptInterface public void bgSetup(String json) { try { BgSync.INSTANCE.setup(MainActivity.this, json); } catch (Exception ignored) { } }
        @JavascriptInterface public void bgStop() { BgSync.INSTANCE.stop(MainActivity.this); }
        @JavascriptInterface public String bgStatus() { return BgSync.INSTANCE.status(MainActivity.this); }
        @JavascriptInterface public void share(String text) {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                try { startActivity(Intent.createChooser(i, "Compartilhar o Academia")); } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface public void hcSync(String write, String delete, double since) { runOnUiThread(() -> health.sync(write, delete, (long) since)); }
        @JavascriptInterface public void saveFile(String name, String text) { MainActivity.this.saveFile(name, text); }
        @JavascriptInterface public void googleSignIn(String webClientId) { MainActivity.this.googleSignIn(webClientId); }
        @JavascriptInterface public boolean canInstall() {
            return Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
        }
        @JavascriptInterface public void openInstallPermission() {
            runOnUiThread(() -> {
                try { startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            });
        }
        @JavascriptInterface public void installUpdate(String assetUrl, String token) {
            new Thread(() -> doUpdate(assetUrl)).start();
        }
    }
}
