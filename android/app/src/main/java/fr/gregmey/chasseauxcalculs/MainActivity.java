package fr.gregmey.chasseauxcalculs;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewAssetLoader;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Chasse aux calculs : le jeu (assets/index.html) tourne dans une WebView plein écran.
 * Les images et polices téléchargées sont gardées sur la tablette pour fonctionner hors ligne.
 */
public class MainActivity extends Activity {
    private static final String HOME = "https://appassets.androidplatform.net/assets/index.html";

    private WebView web;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private WebViewAssetLoader loader;
    private File cacheDir;
    private String userAgent;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        cacheDir = new File(getFilesDir(), "cache-images");
        //noinspection ResultOfMethodCallIgnored
        cacheDir.mkdirs();

        loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(Locale.FRANCE);
                tts.setSpeechRate(0.9f);
                ttsReady = true;
            }
        });

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setTextZoom(100);
        userAgent = ws.getUserAgentString();

        web.addJavascriptInterface(new Bridge(), "AndroidApp");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                WebResourceResponse local = loader.shouldInterceptRequest(u);
                if (local != null) return local;
                String host = u.getHost();
                if ("GET".equals(request.getMethod()) && host != null
                        && (host.equals("raw.githubusercontent.com")
                        || host.equals("fonts.googleapis.com")
                        || host.equals("fonts.gstatic.com"))) {
                    return cached(u.toString());
                }
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // L'enfant reste dans le jeu : aucun lien externe ne s'ouvre.
                return !"appassets.androidplatform.net".equals(request.getUrl().getHost());
            }
        });

        setContentView(web);
        hideBars();
        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl(HOME);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    /** Renvoie l'image ou la police depuis le stockage de la tablette, en la téléchargeant la première fois. */
    private WebResourceResponse cached(String url) {
        try {
            String key = sha1(url);
            File body = new File(cacheDir, key);
            File type = new File(cacheDir, key + ".type");
            if (!body.exists()) {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(20000);
                if (userAgent != null) c.setRequestProperty("User-Agent", userAgent);
                if (c.getResponseCode() != 200) {
                    c.disconnect();
                    return null;
                }
                String ct = c.getContentType();
                File part = new File(cacheDir, key + ".part");
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } finally {
                    c.disconnect();
                }
                try (Writer w = new FileWriter(type)) {
                    w.write(ct != null ? ct : "application/octet-stream");
                }
                if (!part.renameTo(body)) return null;
            }
            String ct = "application/octet-stream";
            if (type.exists()) {
                try (BufferedReader br = new BufferedReader(new FileReader(type))) {
                    String line = br.readLine();
                    if (line != null) ct = line;
                }
            }
            String mime = ct, enc = null;
            int semi = ct.indexOf(';');
            if (semi > 0) {
                mime = ct.substring(0, semi).trim();
                int cs = ct.toLowerCase(Locale.ROOT).indexOf("charset=");
                if (cs > 0) enc = ct.substring(cs + 8).trim();
            }
            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "*");
            headers.put("Cache-Control", "max-age=31536000");
            return new WebResourceResponse(mime, enc, 200, "OK", headers, new FileInputStream(body));
        } catch (Exception e) {
            return null;
        }
    }

    private static String sha1(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        byte[] d = md.digest(s.getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** Pont appelé par le jeu pour la lecture à voix haute. */
    private class Bridge {
        @JavascriptInterface
        public void speak(String text) {
            if (ttsReady && text != null) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "calcul");
        }

        @JavascriptInterface
        public void stop() {
            if (ttsReady) tts.stop();
        }
    }

    @SuppressWarnings("deprecation")
    private void hideBars() {
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // Le jeu décide : fermer une fenêtre, revenir à l'accueil… ou quitter depuis l'écran des joueurs.
        web.evaluateJavascript("window.__back ? window.__back() : false", value -> {
            if (!"true".equals(value)) MainActivity.super.onBackPressed();
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        hideBars();
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        web.destroy();
        super.onDestroy();
    }
}
