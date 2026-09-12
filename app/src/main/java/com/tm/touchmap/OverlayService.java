package com.tm.touchmap;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;


/**
 * 左/右黑边各一个悬浮窗，只在黑边矩形内吃触摸（黑边外一律不碰）。
 * 手势一旦在本窗口 DOWN，后续 MOVE/UP 会一直回到本窗口（系统窗口触摸捕获），
 * 所以「划出黑边再松手」也拿得到——swipe-release 靠这个。
 * 这里只做坐标算术，注入点由 App 算好直接发给 root 子进程（省一次 IPC）。
 */
public class OverlayService extends Service {
    static final String TAG = "TouchMap";
    static final String ACTION_REBUILD = "com.tm.touchmap.REBUILD";

    /**
     * 注入用的 pointerId 全局分配器，取值 16..31。两个原因：
     * 1) 左右黑边是**两个窗口**，各自的 framework pointerId 都从 0 开始，不能直接拿来当注入 id；
     * 2) 真机触摸的 pointerId 就是 MT slot（0..9），Unity 用 pointerId 当 fingerId 且**不分设备**，
     *    注入 id 也从 0 开始会和真手指撞成同一个 fingerId → 游戏里正在按着的轮盘被打断（真机实测）。
     */
    private static final int PID_BASE = 16;
    private static final java.util.concurrent.atomic.AtomicInteger PID_SEQ =
            new java.util.concurrent.atomic.AtomicInteger(-1);
    static int nextPid() { return PID_BASE + (PID_SEQ.incrementAndGet() & 0x0f); }

    private WindowManager wm;
    private Config cfg;
    private BarView leftBar, rightBar;
    private final Handler h = new Handler(Looper.getMainLooper());

    /** 2s 一次的看门狗：方向对不上（横屏才该有黑边）就重建。光靠 onConfigurationChanged 实测会漏。 */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            boolean land = getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE;
            if (land != (leftBar != null || rightBar != null)) rebuild();
            sendGeom();   // 屏幕尺寸/旋转可能变（横竖屏切换、180 翻转），每 2s 补一次
            h.postDelayed(this, 2000);
        }
    };

    /** MIUI 会在 App 启动/切前台时把悬浮窗权限打回 ignore，启动后多补几次 */
    private final Runnable heal = new Runnable() {
        @Override public void run() { Injector.get().fixOverlayAppOp(OverlayService.this); }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        startForeground(1, notification());
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        for (long d : new long[]{0, 1500, 4000, 8000, 15000}) h.postDelayed(heal, d);
        Injector.get().start(this);
        sendGeom();
        rebuild();
        h.postDelayed(watch, 2000);
    }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        if (i != null && ACTION_REBUILD.equals(i.getAction())) rebuild();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        h.removeCallbacks(watch);
        removeBars();
        super.onDestroy();
    }

    /** 把当前屏幕尺寸和旋转告诉 daemon：它要把显示坐标换算成触摸屏原生坐标才能写 MT 事件 */
    private void sendGeom() {
        try {
            Display d = ((WindowManager) getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay();
            Point p = new Point();
            d.getRealSize(p);
            Injector.get().geom(p.x, p.y, d.getRotation());
        } catch (Throwable t) {
            Log.w(TAG, "sendGeom failed", t);
        }
    }

    private void removeBars() {
        if (leftBar != null) { try { wm.removeView(leftBar); } catch (Exception ignored) {} leftBar = null; }
        if (rightBar != null) { try { wm.removeView(rightBar); } catch (Exception ignored) {} rightBar = null; }
    }

    private void rebuild() {
        removeBars();
        cfg = Config.load(this);
        if (getResources().getConfiguration().orientation != Configuration.ORIENTATION_LANDSCAPE) {
            Log.i(TAG, "overlay hidden (not landscape)");
            return;
        }
        if (cfg.leftBarW() > 0) {
            leftBar = new BarView(cfg, 0);
            wm.addView(leftBar, lp(cfg.leftBarW(), cfg.screenH, 0));
        }
        if (cfg.rightBarW() > 0) {
            rightBar = new BarView(cfg, cfg.rightBarX());
            wm.addView(rightBar, lp(cfg.rightBarW(), cfg.screenH, cfg.rightBarX()));
        }
        Log.i(TAG, "overlay rebuilt game=[" + cfg.gameLeft + "," + cfg.gameRight + "] keys=" + cfg.keys.length());
    }


    private WindowManager.LayoutParams lp(int w, int h, int x) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = x;
        p.y = 0;
        if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        p.setTitle("tm-bar");
        return p;
    }

    private Notification notification() {
        String ch = "tm";
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(ch) == null) {
            nm.createNotificationChannel(new NotificationChannel(ch, "触摸映射", NotificationManager.IMPORTANCE_MIN));
        }
        return new Notification.Builder(this, ch)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("触摸映射运行中")
                .setContentText("黑边悬浮窗已就位")
                .build();
    }

    static float[] floats(JSONArray a, int n) {
        if (a == null || a.length() < n) return null;
        float[] r = new float[n];
        for (int i = 0; i < n; i++) r[i] = (float) a.optDouble(i, 0);
        return r;
    }

    /** 一次映射手势的固定快照（不在注入线程里读可变状态） */
    private static final class Gesture {
        final float[] src;
        final String mode;
        final float gain, deadR;
        final float x0, y0;
        int pid;
        float lx, ly;

        Gesture(float[] src, String mode, float gain, float deadR, float x0, float y0) {
            this.src = src; this.mode = mode; this.gain = gain; this.deadR = deadR;
            this.x0 = x0; this.y0 = y0; this.lx = src[0]; this.ly = src[1];
        }
    }

    private final class BarView extends View {
        private final int originX;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        /** 本窗口当前按下的手指数（左右黑边是两个窗口，各有各的一份，id 由 nextPid() 全局分配保证不撞） */
        private final java.util.LinkedHashMap<Integer, Gesture> gs = new java.util.LinkedHashMap<>();

        BarView(Config c, int originX) {
            super(OverlayService.this);
            this.originX = originX;
        }

        @Override protected void onDraw(Canvas cv) {
            cv.translate(-originX, 0);
            p.setStrokeWidth(4);
            for (JSONObject k : keys()) {
                float[] dst = floats(k.optJSONArray("dst"), 4);
                if (dst == null || !inThisBar(dst[0], dst[2])) continue;
                RectF r = new RectF(dst[0] - dst[2] / 2, dst[1] - dst[3] / 2,
                        dst[0] + dst[2] / 2, dst[1] + dst[3] / 2);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(0xFF66CCFF);
                cv.drawRoundRect(r, 24, 24, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xCCE8F6FF);
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xE8F6FF);
                p.setTextSize(34);
                p.setTextAlign(Paint.Align.CENTER);
                cv.drawText(k.optString("name", "?"), dst[0], dst[1] + 12, p);
                p.setTextSize(24);
                p.setColor(0x99FFFFFF);
                cv.drawText(k.optString("mode", "tap"), dst[0], dst[1] + 46, p);
            }
        }

        private Iterable<JSONObject> keys() {
            java.util.List<JSONObject> out = new java.util.ArrayList<>();
            for (int i = 0; i < cfg.keys.length(); i++) {
                JSONObject o = cfg.keys.optJSONObject(i);
                if (o != null) out.add(o);
            }
            return out;
        }

        private boolean inThisBar(float cx, float w) {
            return originX == 0 ? cx - w / 2 < cfg.gameLeft : cx + w / 2 > cfg.gameRight;
        }

        private JSONObject hit(float x, float y) {
            for (JSONObject k : keys()) {
                float[] dst = floats(k.optJSONArray("dst"), 4);
                if (dst == null || !inThisBar(dst[0], dst[2])) continue;
                if (Math.abs(x - dst[0]) <= dst[2] / 2 && Math.abs(y - dst[1]) <= dst[3] / 2) return k;
            }
            return null;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int masked = e.getActionMasked();
            if (masked != MotionEvent.ACTION_MOVE) Log.i(TAG, "RAW " + (originX == 0 ? "L" : "R")
                    + " act=" + masked + " n=" + e.getPointerCount() + " gs=" + gs.size() + " fpid=" + e.getPointerId(e.getActionIndex())
                    + " xy=" + e.getRawX(e.getActionIndex()) + "," + e.getRawY(e.getActionIndex()));
            int idx = e.getActionIndex();
            int pid = e.getPointerId(idx);
            switch (masked) {
                case MotionEvent.ACTION_DOWN: {
                    // 兜底：框架正常会先给 UP/CANCEL；真有残留就逐个 cancel，别让它烂在注入端
                    for (Gesture gg : gs.values()) inject(3, gg.pid, gg.lx, gg.ly, e.getEventTime());
                    gs.clear();
                    return down(e, idx, pid, true);
                }
                case MotionEvent.ACTION_POINTER_DOWN: {
                    return down(e, idx, pid, false);
                }
                case MotionEvent.ACTION_MOVE: {
                    if (gs.isEmpty()) return false;
                    for (int i = 0; i < e.getPointerCount(); i++) {
                        Gesture gg = gs.get(e.getPointerId(i));
                        if (gg != null) move(gg, e.getRawX(i), e.getRawY(i), e.getEventTime());
                    }
                    return true;
                }
                case MotionEvent.ACTION_POINTER_UP: {
                    Gesture gg = gs.remove(pid);
                    if (gg == null) return !gs.isEmpty();
                    inject(6, gg.pid, gg.lx, gg.ly, e.getEventTime());
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (gs.isEmpty()) return false;
                    int act = masked == MotionEvent.ACTION_UP ? 2 : 3;
                    for (Gesture gg : gs.values()) inject(act, gg.pid, gg.lx, gg.ly, e.getEventTime());
                    gs.clear();
                    return true;
                }
                default:
                    return false;
            }
        }

        /**
         * 一根手指按下：命中按键才消费并注入；没命中就不管它。
         * 第一根没命中 → 返回 false 放行（保持原来的穿透行为）；后续手指没命中 → 返回 true 吞掉，
         * 因为这时整段手势已经归本窗口了，回 false 会被系统把整段手势收走（轮盘就会卡住）。
         */
        private boolean down(MotionEvent e, int idx, int pid, boolean first) {
            float x = e.getRawX(idx), y = e.getRawY(idx);
            JSONObject k = hit(x, y);
            if (k == null) return !first;
            float[] src = floats(k.optJSONArray("src"), 3);
            if (src == null) return !first;
            String mode = k.optString("mode", "tap");
            float gain = (float) k.optDouble("joy".equals(mode) ? "sens" : "mult", 1.0);
            float deadR = (float) (k.optDouble("dead", 0.05) * src[2]);
            Gesture gg = new Gesture(src, mode, gain, deadR, x, y);
            gg.pid = nextPid();
            gs.put(pid, gg);
            inject(first ? 0 : 5, gg.pid, src[0], src[1], e.getEventTime());
            return true;
        }

        private void move(Gesture g, float x, float y, long t) {
            float tx = g.src[0], ty = g.src[1];
            if (!"tap".equals(g.mode)) {
                float dx = (x - g.x0) * g.gain, dy = (y - g.y0) * g.gain;
                if ("joy".equals(g.mode)) {
                    float d = (float) Math.hypot(dx, dy);
                    if (d < g.deadR) { dx = 0; dy = 0; }
                    else if (d > g.src[2]) { dx *= g.src[2] / d; dy *= g.src[2] / d; }
                }
                tx = g.src[0] + dx;
                ty = g.src[1] + dy;
            }
            g.lx = tx;
            g.ly = ty;
            inject(1, g.pid, tx, ty, t);
        }

        private void inject(int act, int pid, float x, float y, long t) {
            Injector.get().send(act, pid, cfg.clampX(x), cfg.clampY(y), t);
        }
    }
}
