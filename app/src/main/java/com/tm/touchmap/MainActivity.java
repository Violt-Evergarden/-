package com.tm.touchmap;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private TextView status;
    private final Handler h = new Handler();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 调试用：adb 里 `am start -n com.tm.touchmap/.MainActivity -e cmd start|stop`
        // （服务不导出，所以从 shell 起不进来）
        String cmd = getIntent() == null ? null : getIntent().getStringExtra("cmd");
        if ("start".equals(cmd)) {
            Injector.get().start(this);
            startService(new Intent(this, OverlayService.class));
        } else if ("stop".equals(cmd)) {
            stopService(new Intent(this, OverlayService.class));
            Injector.get().stop();
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#101418"));

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setPadding(40, 40, 40, 40);
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        add(root, "① 授予悬浮窗权限", v -> startActivity(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        add(root, "② 启动映射（黑边悬浮窗）", v -> {
            Injector.get().start(this);
            startService(new Intent(this, OverlayService.class));
        });
        add(root, "停止映射", v -> {
            stopService(new Intent(this, OverlayService.class));
            Injector.get().stop();
        });
        add(root, "③ 参数设置（WebUI）", v -> startActivity(new Intent(this, WebConfigActivity.class)));
        add(root, "④ 打开假游戏（验收用）", v -> startActivity(new Intent(this, FakeGameActivity.class)));

        setContentView(root);
        h.post(tick);
    }

    private interface Click { void on(View v); }

    private void add(LinearLayout root, String text, Click c) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setOnClickListener(c::on);
        root.addView(btn);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Injector i = Injector.get();
            status.setText("root 子进程: " + (i.alive() ? "alive" : "dead")
                    + " / injector: " + (i.ready() ? "READY" : "-")
                    + "\n游戏窗口: " + Config.load(MainActivity.this).gameLeft + ".."
                    + Config.load(MainActivity.this).gameRight);
            h.postDelayed(this, 1000);
        }
    };

    @Override protected void onDestroy() {
        h.removeCallbacks(tick);
        super.onDestroy();
    }
}
