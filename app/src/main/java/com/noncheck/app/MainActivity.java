package com.noncheck.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final String PREFS_NAME = "noncheck_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_MODEL = "model";
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_DEV_NAME = "dev_name";

    private static final String URL_WAYGROUND = "https://wayground.com/join";
    private static final String URL_QUIZIZZ = "https://quizizz.com/join";

    private WebView webView;
    private ProgressBar progressBar;
    private TextView tvTopStatus;
    private TextView tvTopDev;
    private TextView tvTaskDev;
    private TextView btnSiteWayground;
    private TextView btnSiteQuizizz;
    private LinearLayout btnTaskCenter;
    private View btnTaskBack;

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    private boolean isEnabled = true;
    private String selectedModel = "auto-free";
    private String apiKey = "";
    private String devName = "Noncheck Dev";
    private String currentUrl = URL_WAYGROUND;
    private String cachedInjectedScript = "";

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        loadSettings();
        cachedInjectedScript = loadAssetText("noncheck.js");

        webView = findViewById(R.id.webView);
        progressBar = findViewById(R.id.progressBar);
        tvTopStatus = findViewById(R.id.tvTopStatus);
        tvTopDev = findViewById(R.id.tvTopDev);
        tvTaskDev = findViewById(R.id.tvTaskDev);
        btnSiteWayground = findViewById(R.id.btnSiteWayground);
        btnSiteQuizizz = findViewById(R.id.btnSiteQuizizz);
        btnTaskCenter = findViewById(R.id.btnTaskCenter);
        btnTaskBack = findViewById(R.id.btnTaskBack);

        setupWebView();
        setupButtons();
        updateBrandUi();

        webView.loadUrl(currentUrl);
    }

    private void loadSettings() {
        isEnabled = prefs.getBoolean(KEY_ENABLED, true);
        selectedModel = prefs.getString(KEY_MODEL, "auto-free");
        apiKey = prefs.getString(KEY_API_KEY, "");
        devName = prefs.getString(KEY_DEV_NAME, getString(R.string.default_dev_name));
    }

    private void persistSettings() {
        prefs.edit()
                .putBoolean(KEY_ENABLED, isEnabled)
                .putString(KEY_MODEL, selectedModel)
                .putString(KEY_API_KEY, apiKey)
                .putString(KEY_DEV_NAME, devName)
                .apply();
    }

    private String loadAssetText(String filename) {
        try (InputStream is = getAssets().open(filename)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        String ua = ws.getUserAgentString();
        if (ua != null) {
            ws.setUserAgentString(ua.replace("; wv", ""));
        }

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new NoncheckBridge(), "NoncheckAndroid");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress < 100) {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                } else {
                    progressBar.setVisibility(View.GONE);
                }
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null) {
                    currentUrl = url;
                    updateSiteChips();
                }
                updateBackButton();
                injectNoncheckIntoPage();
            }
        });
    }

    private void setupButtons() {
        btnSiteWayground.setOnClickListener(v -> navigateTo(URL_WAYGROUND));
        btnSiteQuizizz.setOnClickListener(v -> navigateTo(URL_QUIZIZZ));

        btnTaskBack.setOnClickListener(v -> {
            if (webView.canGoBack()) webView.goBack();
        });

        findViewById(R.id.btnTaskReload).setOnClickListener(v -> webView.reload());

        btnTaskCenter.setOnClickListener(v -> {
            isEnabled = !isEnabled;
            persistSettings();
            updateBrandUi();
            syncConfigToWebView();
        });

        btnTaskCenter.setOnLongClickListener(v -> {
            showUrlDialog();
            return true;
        });

        findViewById(R.id.btnTaskRescan).setOnClickListener(v ->
                webView.evaluateJavascript("window.__noncheckForceRescan && window.__noncheckForceRescan();", null)
        );

        findViewById(R.id.btnTaskSettings).setOnClickListener(v -> showSettingsDialog());
    }

    private void navigateTo(String rawUrl) {
        String target = rawUrl == null ? "" : rawUrl.trim();
        if (target.isEmpty()) return;
        if (!target.startsWith("http://") && !target.startsWith("https://")) {
            target = "https://" + target;
        }
        currentUrl = target;
        updateSiteChips();
        webView.loadUrl(target);
    }

    private void updateBrandUi() {
        String displayDev = (devName == null || devName.trim().isEmpty()) ? "Noncheck Dev" : devName.trim();
        tvTopDev.setText("Dev: " + displayDev);
        tvTaskDev.setText(displayDev);

        if (isEnabled) {
            tvTopStatus.setText("GỢI Ý BẬT");
            tvTopStatus.setTextColor(Color.parseColor("#4ADE80"));
            tvTopStatus.setBackgroundResource(R.drawable.bg_pill_on);
            btnTaskCenter.setBackgroundResource(R.drawable.bg_pill_on);
        } else {
            tvTopStatus.setText("ĐANG TẮT");
            tvTopStatus.setTextColor(Color.parseColor("#9CA3AF"));
            tvTopStatus.setBackgroundResource(R.drawable.bg_pill_off);
            btnTaskCenter.setBackgroundResource(R.drawable.bg_pill_off);
        }
        updateSiteChips();
        updateBackButton();
    }

    private void updateSiteChips() {
        String lower = currentUrl == null ? "" : currentUrl.toLowerCase();
        boolean isWg = lower.contains("wayground");
        boolean isQz = lower.contains("quizizz");

        btnSiteWayground.setBackgroundResource(isWg ? R.drawable.bg_chip_active : R.drawable.bg_chip);
        btnSiteWayground.setTextColor(Color.parseColor(isWg ? "#86EFAC" : "#9CA3AF"));

        btnSiteQuizizz.setBackgroundResource(isQz ? R.drawable.bg_chip_active : R.drawable.bg_chip);
        btnSiteQuizizz.setTextColor(Color.parseColor(isQz ? "#86EFAC" : "#9CA3AF"));
    }

    private void updateBackButton() {
        btnTaskBack.setAlpha(webView != null && webView.canGoBack() ? 1.0f : 0.35f);
    }

    private String buildConfigJson() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("enabled", isEnabled);
            obj.put("devName", devName);
            return obj.toString();
        } catch (Exception e) {
            return "{\"enabled\":true,\"devName\":\"Noncheck Dev\"}";
        }
    }

    private void injectNoncheckIntoPage() {
        if (cachedInjectedScript == null || cachedInjectedScript.isEmpty()) return;
        String initCode = "window.__NONCHECK_INIT__ = " + buildConfigJson() + ";\n";
        webView.evaluateJavascript(initCode + cachedInjectedScript, null);
    }

    private void syncConfigToWebView() {
        String js = "window.__noncheckUpdateConfig && window.__noncheckUpdateConfig(" + buildConfigJson() + ");";
        webView.evaluateJavascript(js, null);
    }

    private void showSettingsDialog() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_settings);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        Switch swEnabled = dialog.findViewById(R.id.swEnabled);
        EditText etDevName = dialog.findViewById(R.id.etDevName);
        RadioGroup rgModel = dialog.findViewById(R.id.rgModel);
        EditText etCustomModel = dialog.findViewById(R.id.etCustomModel);
        EditText etApiKey = dialog.findViewById(R.id.etApiKey);
        TextView btnToggleKey = dialog.findViewById(R.id.btnToggleKey);

        swEnabled.setChecked(isEnabled);
        etDevName.setText(devName);
        etApiKey.setText(apiKey);

        if ("auto-free".equals(selectedModel)) {
            rgModel.check(R.id.rbAutoFree);
            etCustomModel.setVisibility(View.GONE);
        } else if ("auto-paid".equals(selectedModel)) {
            rgModel.check(R.id.rbAutoPaid);
            etCustomModel.setVisibility(View.GONE);
        } else {
            rgModel.check(R.id.rbCustom);
            etCustomModel.setText(selectedModel);
            etCustomModel.setVisibility(View.VISIBLE);
        }

        rgModel.setOnCheckedChangeListener((group, checkedId) ->
                etCustomModel.setVisibility(checkedId == R.id.rbCustom ? View.VISIBLE : View.GONE)
        );

        final boolean[] keyVisible = {false};
        btnToggleKey.setOnClickListener(v -> {
            keyVisible[0] = !keyVisible[0];
            if (keyVisible[0]) {
                etApiKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
                btnToggleKey.setText("Ẩn");
            } else {
                etApiKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                btnToggleKey.setText("Hiện");
            }
            etApiKey.setSelection(etApiKey.getText().length());
        });

        dialog.findViewById(R.id.btnCancelSettings).setOnClickListener(v -> dialog.dismiss());

        dialog.findViewById(R.id.btnSaveSettings).setOnClickListener(v -> {
            isEnabled = swEnabled.isChecked();
            String inputDev = etDevName.getText().toString().trim();
            devName = inputDev.isEmpty() ? "Noncheck Dev" : inputDev;
            apiKey = etApiKey.getText().toString().trim();

            int checked = rgModel.getCheckedRadioButtonId();
            if (checked == R.id.rbAutoPaid) {
                selectedModel = "auto-paid";
            } else if (checked == R.id.rbCustom) {
                String cm = etCustomModel.getText().toString().trim();
                selectedModel = cm.isEmpty() ? "auto-free" : cm;
            } else {
                selectedModel = "auto-free";
            }

            persistSettings();
            updateBrandUi();
            syncConfigToWebView();
            Toast.makeText(MainActivity.this, "Đã lưu cài đặt Noncheck", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });

        dialog.show();
    }

    private void showUrlDialog() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_url);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        EditText etUrl = dialog.findViewById(R.id.etUrl);
        etUrl.setText(currentUrl);
        etUrl.setSelection(etUrl.getText().length());

        dialog.findViewById(R.id.btnCancelUrl).setOnClickListener(v -> dialog.dismiss());
        dialog.findViewById(R.id.btnGoUrl).setOnClickListener(v -> {
            navigateTo(etUrl.getText().toString());
            dialog.dismiss();
        });

        dialog.show();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private class NoncheckBridge {
        @JavascriptInterface
        public void toggleEnabled(boolean enabled) {
            runOnUiThread(() -> {
                isEnabled = enabled;
                persistSettings();
                updateBrandUi();
            });
        }

        @JavascriptInterface
        public void openSettings() {
            runOnUiThread(MainActivity.this::showSettingsDialog);
        }

        @JavascriptInterface
        public void solveQuestion(String reqId, String question, String imageUrl, String optionsJson) {
            final String keySnap = apiKey;
            final String modelSnap = selectedModel;
            executor.execute(() -> {
                JSONArray opts;
                try {
                    opts = new JSONArray(optionsJson != null ? optionsJson : "[]");
                } catch (Exception e) {
                    opts = new JSONArray();
                }

                JSONObject result = OpenRouterClient.solve(question, imageUrl, opts, keySnap, modelSnap);
                String safeReqId = JSONObject.quote(reqId != null ? reqId : "");
                String resJson = result.toString();

                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(
                                "window.__noncheckReceiveResult && window.__noncheckReceiveResult(" + safeReqId + ", " + resJson + ");",
                                null
                        );
                    }
                });
            });
        }
    }
}
