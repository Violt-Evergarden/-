package com.tm.touchmap;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * 验收用「假游戏」：自己画一个和王者实测几何一致的 letterbox（游戏区 1718x1200 居中，
 * 左右各 445px 黑边），放 2 个技能圆 + 1 个轮盘。收到的每个 MotionEvent 打成 JSON 进
 * logcat（tag TMProbe），命中 / 角度 / 力度 / 延迟直接显示在屏幕上。
 * 有了它，三种映射模式可以完全不碰王者、不碰反作弊地回归。
 */
public class FakeGameActivity extends Activity {
    static final String TAG = "TMProbe";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        setContentView(new GameView(this));
    }

    static final class GameView extends View {
        // 与 Config 的样例按键一一对应
        static final float[][] BTN = { {1945, 945, 130}, {1855, 1095, 130} };
        static final float JX = 700, JY = 900, JR = 200;
        static final float ASPECT = 1718f / 1200f;

        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF content = new RectF();
        final int[] hits = new int[BTN.length];
        float lastX = -1, lastY = -1, joyX = JX, joyY = JY;
        String last = "-";
        long lastLat = -1;
        int events = 0;

        GameView(Context c) { super(c); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float cw = h * ASPECT;
            if (cw > w) cw = w;
            float ch = cw / ASPECT;
            content.set((w - cw) / 2f, (h - ch) / 2f, (w + cw) / 2f, (h + ch) / 2f);
        }

        @Override protected void onDraw(Canvas cv) {
            cv.drawColor(Color.BLACK); // 黑边
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF16202B);
            cv.drawRect(content, p);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1);
            p.setColor(0x30FFFFFF);
            for (float x = content.left; x < content.right; x += 100) cv.drawLine(x, content.top, x, content.bottom, p);
            for (float y = content.top; y < content.bottom; y += 100) cv.drawLine(content.left, y, content.right, y, p);
            p.setStrokeWidth(6);
            p.setColor(0xFF66CCFF);
            cv.drawRect(content, p);

            p.setStyle(Paint.Style.FILL);
            for (int i = 0; i < BTN.length; i++) {
                boolean on = hits[i] > 0;
                p.setColor(on ? 0xFF3DDC84 : 0x553DDC84);
                cv.drawCircle(BTN[i][0], BTN[i][1], BTN[i][2], p);
                p.setColor(Color.WHITE);
                p.setTextSize(48);
                p.setTextAlign(Paint.Align.CENTER);
                cv.drawText("技能" + (i + 1) + "  x" + hits[i], BTN[i][0], BTN[i][1] + 16, p);
            }

            p.setColor(0x55FFC857);
            cv.drawCircle(JX, JY, JR, p);
            p.setColor(0xFFFFC857);
            cv.drawCircle(joyX, joyY, 40, p);

            if (lastX >= 0) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(4);
                p.setColor(0xFFFF4040);
                cv.drawCircle(lastX, lastY, 40, p);
                cv.drawLine(lastX - 60, lastY, lastX + 60, lastY, p);
                cv.drawLine(lastX, lastY - 60, lastX, lastY + 60, p);
                p.setStyle(Paint.Style.FILL);
            }

            p.setColor(Color.WHITE);
            p.setTextSize(40);
            p.setTextAlign(Paint.Align.LEFT);
            cv.drawText("events=" + events + "  last=" + last + "  lat=" + lastLat + "ms", content.left + 30, content.top + 60, p);
            cv.drawText("x=" + (int) lastX + " y=" + (int) lastY, content.left + 30, content.top + 110, p);
            postInvalidateOnAnimation();   // 持续重绘：真实游戏每帧都在画，空闲的替身量不准输入延迟
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getRawX(), y = e.getRawY();
            lastX = x;
            lastY = y;
            last = actionName(e.getActionMasked());
            lastLat = SystemClock.uptimeMillis() - e.getEventTime();
            events++;
            String hit = "";
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                for (int i = 0; i < BTN.length; i++) {
                    if (Math.hypot(x - BTN[i][0], y - BTN[i][1]) <= BTN[i][2]) { hits[i]++; hit = "技能" + (i + 1); }
                }
                if (Math.hypot(x - JX, y - JY) <= JR) hit = "轮盘";
            }
            if (hit.startsWith("轮盘")) {
                float dx = x - JX, dy = y - JY, d = (float) Math.hypot(dx, dy);
                if (d > JR) { dx *= JR / d; dy *= JR / d; }
                joyX = JX + dx;
                joyY = JY + dy;
            }
            Log.i(TAG, "{\"a\":\"" + last + "\",\"p\":" + e.getPointerId(0) + ",\"dev\":" + e.getDeviceId() + ",\"pc\":" + e.getPointerCount()
                    + ",\"x\":" + (int) x + ",\"y\":" + (int) y
                    + ",\"t\":" + e.getEventTime() + ",\"lat\":" + lastLat
                    + ",\"hit\":\"" + hit + "\"}");
            invalidate();
            return true;
        }

        private static String actionName(int a) {
            switch (a) {
                case MotionEvent.ACTION_DOWN: return "DOWN";
                case MotionEvent.ACTION_MOVE: return "MOVE";
                case MotionEvent.ACTION_UP: return "UP";
                case MotionEvent.ACTION_CANCEL: return "CANCEL";
                default: return "?" + a;
            }
        }
    }
}
