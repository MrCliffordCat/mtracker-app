package org.perchance.mtracker;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.Gravity;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;

/**
 * Минимальная онлайн-обёртка: весь трекер грузится с perchance.org,
 * данные хранятся в WebView (отдельно от браузера — перенеси их
 * экспортом/импортом JSON один раз).
 */
public class MainActivity extends Activity {

    // Адрес твоего генератора. Если переименуешь генератор в настройках
    // perchance — поправь эту строку и пересобери APK.
    private static final String APP_URL = "https://perchance.org/2mz8rxy3fj";

    private static final int FILE_CHOOSER_CODE = 1001;

    private WebView web;
    private TextView status;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);

        web = new WebView(this);

        android.widget.LinearLayout splash = new android.widget.LinearLayout(this);
        splash.setOrientation(android.widget.LinearLayout.VERTICAL);
        splash.setGravity(Gravity.CENTER);
        splash.setPadding(48, 48, 48, 48);

        TextView logo = new TextView(this);
        logo.setText("\uD83D\uDC9C");
        logo.setTextSize(64);
        logo.setGravity(Gravity.CENTER);
        splash.addView(logo);

        TextView name = new TextView(this);
        name.setText("М-трекер");
        name.setTextSize(24);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, 16, 0, 8);
        splash.addView(name);

        status = new TextView(this);
        status.setText("Загрузка…");
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        splash.addView(status);

        splash.setOnClickListener(v -> {
            status.setText("Загрузка…");
            web.loadUrl(APP_URL);
        });

        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        sp.gravity = Gravity.CENTER;
        root.addView(splash, sp);
        final android.view.View splashView = splash;

        setContentView(root);

        WebView.setWebContentsDebuggingEnabled(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);   // нужно для kv-plugin (IndexedDB/localStorage)
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE); // онлайн-приложение: всегда свежая версия с сайта
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        web.addJavascriptInterface(new Bridge(), "Android");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String host = request.getUrl().getHost();
                if (host != null && (host.equals("perchance.org") || host.endsWith(".perchance.org"))) {
                    return false; // свои страницы открываем внутри приложения
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, request.getUrl()));
                } catch (ActivityNotFoundException ignored) {}
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                splashView.setVisibility(android.view.View.GONE);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    showStatus("Не загрузилось: " + error.getDescription()
                            + "\n\nПроверь интернет и нажми сюда для повтора.");
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse err) {
                if (request.isForMainFrame()) {
                    showStatus("Сервер ответил ошибкой " + err.getStatusCode()
                            + "\n\nНажми сюда для повтора.");
                }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                try {
                    Intent i = params.createIntent();
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(Intent.createChooser(i, "Выбери файл"), FILE_CHOOSER_CODE);
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        // Обычные http(s)-загрузки — через системный DownloadManager.
        // Blob/dataURL-загрузки трекер сам отправляет в мост Android.saveFile (см. index.html).
        web.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            try {
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                ((DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE)).enqueue(r);
                Toast.makeText(this, "Скачивание началось", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Не удалось скачать файл", Toast.LENGTH_SHORT).show();
            }
        });

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState);
            splashView.setVisibility(android.view.View.GONE);
        } else {
            web.loadUrl(APP_URL);
        }
    }

    private void showStatus(String msg) {
        runOnUiThread(() -> {
            status.setText(msg);
            ((android.view.View) status.getParent()).setVisibility(TextView.VISIBLE);
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_CODE && fileCallback != null) {
            Uri[] res = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            fileCallback.onReceiveValue(res);
            fileCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    /** Мост для скачивания blob/dataURL-файлов (экспорт JSON/CSV, карточка PNG). */
    private class Bridge {
        @JavascriptInterface
        public void saveFile(String dataUrl, String filename) {
            try {
                int comma = dataUrl.indexOf(',');
                if (comma < 0) throw new Exception("bad dataUrl");
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                String mime = "application/octet-stream";
                if (dataUrl.startsWith("data:") && dataUrl.indexOf(';') > 5) {
                    mime = dataUrl.substring(5, dataUrl.indexOf(';'));
                }
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, filename);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                ContentResolver cr = getContentResolver();
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new Exception("no uri");
                try (OutputStream os = cr.openOutputStream(uri)) {
                    if (os == null) throw new Exception("no stream");
                    os.write(bytes);
                }
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Сохранено в Загрузки: " + filename, Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Не удалось сохранить файл", Toast.LENGTH_LONG).show());
            }
        }
    }
}
