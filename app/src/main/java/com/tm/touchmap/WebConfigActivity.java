package com.tm.touchmap;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

import java.io.ByteArrayOutputStream;
import java.io.File;

/**
 * 参数页 = 本地 WebUI（file:///android_asset/web/index.html）。
 * 没有服务器、没有第三方依赖；JS ↔ Java 走一个 @JavascriptInterface 桥。
 * su 操作用 root 执行（本机 shell 没有权限，真机实测）。
 */
public class WebConfigActivity extends Activity {
    static final String TAG = "TouchMap";
    private static final String SHOT = "/data/local/tmp/tm_shot.png";

    private WebView web;
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        WebView.setWebContentsDebuggingEnabled(true);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        web.addJavascriptInterface(new Bridge(), "native");
        setContentView(web);
        web.loadUrl("file:///android_asset/web/index.html");
    }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    private final class Bridge {
        @JavascriptInterface public String state() {
            return Config.load(WebConfigActivity.this).toJson();
        }

        @JavascriptInterface public String save(String json) {
            Config c = Config.load(WebConfigActivity.this);
            c.fromJson(json);
            c.save(WebConfigActivity.this);
            apply();
            return "ok";
        }

        @JavascriptInterface public String daemon() {
            Injector i = Injector.get();
            return "{\"alive\":" + i.alive() + ",\"ready\":" + i.ready() + "}";
        }

        @JavascriptInterface public void startDaemon() {
            Injector.get().start(WebConfigActivity.this);
        }

        @JavascriptInterface public void apply() {
            startService(new Intent(WebConfigActivity.this, OverlayService.class)
                    .setAction(OverlayService.ACTION_REBUILD));
        }

        /** 截当前屏当编辑背景；只在点「截图」时跑一次，不进任何热路径 */
        @JavascriptInterface public String screenshot() {
            return captureScreenshot();
        }

        private String captureScreenshot() {
            try {
                Process p = new ProcessBuilder("su", "-c",
                        "screencap -p " + SHOT + " && chmod 666 " + SHOT).start();
                p.waitFor();
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 2;
                Bitmap bmp = BitmapFactory.decodeFile(SHOT, o);
                if (bmp == null) return "";
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 80, bo);
                String out = "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
                new File(SHOT).delete(); // app 删不动也没关系，root 下次覆盖
                return out;
            } catch (Exception e) {
                Log.w(TAG, "screenshot failed", e);
                return "";
            }
        }
    }
}
