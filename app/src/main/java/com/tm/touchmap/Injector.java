package com.tm.touchmap;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.Locale;

/**
 * 常驻 root 注入进程的宿主。App → 子进程走 stdin，16 字节定长帧（小端）：
 *   [0]=action(0=DOWN 1=MOVE 2=UP 3=CANCEL 5=POINTER_DOWN 6=POINTER_UP 4=GEOM 9=PING) [1]=pointerId [2..3]=pad
 *   [4..7]=int t0(uptimeMillis 低 32 位，子进程拿它当 eventTime) [8..11]=float x [12..15]=float y
 * 子进程 stderr 是文本日志，App 读出来转到 logcat（tag TouchMap，前缀 daemon|）。
 */
final class Injector {
    static final String TAG = "TouchMap";
    private static final Injector INST = new Injector();
    static Injector get() { return INST; }

    private Process proc;
    private OutputStream out;
    private volatile boolean ready;
    private final StringBuilder tail = new StringBuilder();
    private String su;

    /** 本机 app 域直接 exec "su" 会 EACCES（shell 域可以），所以逐个候选探测一遍并缓存结果 */
    private synchronized String resolveSu() {
        if (su != null) return su;
        String[] cands = {"su", "/system/bin/su", "/system/xbin/su", "/sbin/su",
                "/debug_ramdisk/su", "/data/adb/ksu/bin/su", "/data/adb/magisk/su"};
        for (String c : cands) {
            try {
                if (c.startsWith("/") && !new File(c).canExecute()) {
                    Log.i(TAG, "su candidate " + c + ": not executable");
                    continue;
                }
                Process p = new ProcessBuilder(c, "-c", "id").redirectErrorStream(true).start();
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                String line = r.readLine();
                p.waitFor();
                Log.i(TAG, "su candidate " + c + " -> " + line);
                if (line != null && line.contains("uid=0")) {
                    su = c;
                    return su;
                }
            } catch (Exception e) {
                Log.i(TAG, "su candidate " + c + " failed: " + e);
            }
        }
        Log.e(TAG, "no working su found");
        return null;
    }

    synchronized void start(Context ctx) {
        if (proc != null && proc.isAlive()) return;
        try {
            String apk = ctx.getPackageCodePath();
            // 拷到 /data/local/tmp 再跑：避免 /data/app 的 SELinux 读写意外
            String cmd = String.format(Locale.US,
                    "cp '%s' /data/local/tmp/touchmap.apk && CLASSPATH=/data/local/tmp/touchmap.apk"
                            + " app_process /system/bin com.tm.touchmap.Daemon", apk);
            String bin = resolveSu();
            if (bin == null) return;
            proc = new ProcessBuilder(bin, "-c", cmd).redirectErrorStream(true).start();
            out = new BufferedOutputStream(proc.getOutputStream(), 256);
            ready = false;
            tail.setLength(0);
            Thread t = new Thread(this::pump, "tm-daemon-log");
            t.setDaemon(true);
            t.start();
            Log.i(TAG, "daemon start: " + cmd);
        } catch (IOException e) {
            Log.e(TAG, "daemon start failed", e);
        }
    }

    private void pump() {
        Process p = proc;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("READY")) ready = true;
                Log.i(TAG, "daemon| " + line);
                synchronized (this) {
                    tail.append(line).append('\n');
                    if (tail.length() > 4000) tail.delete(0, tail.length() - 2000);
                }
            }
        } catch (IOException ignored) {
        }
        ready = false;
        Log.w(TAG, "daemon exited");
    }

    synchronized void stop() {
        if (proc != null) proc.destroy();
        proc = null;
        out = null;
        ready = false;
    }

    /**
     * MIUI 每次启动 App 都会把 SYSTEM_ALERT_WINDOW 打回 ignore，此时悬浮窗静默不可见（mAppOpVisibility=false）。
     * App 自己改不了（没有 MANAGE_APP_OPS），但我们是 root 应用，直接 su 修回来。appop 变化后 WMS 会实时重算可见性。
     */
    void fixOverlayAppOp(Context ctx) {
        final String pkg = ctx.getPackageName();
        new Thread(() -> {
            String bin = resolveSu();
            if (bin == null) return;
            try {
                Process p = new ProcessBuilder(bin, "-c",
                        "appops set " + pkg + " SYSTEM_ALERT_WINDOW allow").start();
                p.waitFor();
                Log.i(TAG, "appop self-heal: SYSTEM_ALERT_WINDOW allow");
            } catch (Exception e) {
                Log.w(TAG, "appop self-heal failed", e);
            }
        }, "tm-appop").start();
    }

    boolean alive() { Process p = proc; return p != null && p.isAlive(); }
    boolean ready() { return ready; }
    String log() { synchronized (this) { return tail.toString(); } }

    /** GEOM 帧（act=4）：x=屏宽 y=屏高，byte[1]=Display.getRotation()。daemon 靠它把显示坐标换算成触摸屏原生坐标，旋转/尺寸变了要补发。 */
    void geom(int w, int h, int rot) { send(4, rot, w, h, 0); }

    void screenshot() { send(8, 0, 0, 0, 0); }

    void send(int act, float x, float y) { send(act, 0, x, y, 0); }

    void send(int act, float x, float y, long eventTime) { send(act, 0, x, y, eventTime); }

    /**
     * pid = 逻辑 pointerId：多指时由 OverlayService.nextPid() 分配，注入端按它维护指针快照
     * （每根手指各有各的 id；同一个 id 的 DOWN 永远不会被转成第二个 ACTION_DOWN，否则游戏里
     * 按着的手势会被打断 —— 轮盘 + 技能同时用就是这个 bug）。
     * eventTime = 触摸事件自身的时间戳（0 表示用当前 uptime），这样注入事件带的是真实手指时间，也方便量端到端。
     */
    void send(int act, int pid, float x, float y, long eventTime) {
        OutputStream o = out;
        if (o == null) return;
        long now = SystemClock.uptimeMillis();
        int t0 = (int) (eventTime != 0 ? eventTime : now);
        if (act != 1) Log.i(TAG, "SND act=" + act + " id=" + pid + " w=" + (now - t0) + " xy=" + x + "," + y);
        int xi = Float.floatToIntBits(x), yi = Float.floatToIntBits(y);
        byte[] b = new byte[16];
        b[0] = (byte) act;
        b[1] = (byte) pid;
        b[4] = (byte) t0; b[5] = (byte) (t0 >> 8); b[6] = (byte) (t0 >> 16); b[7] = (byte) (t0 >> 24);
        b[8] = (byte) xi; b[9] = (byte) (xi >> 8); b[10] = (byte) (xi >> 16); b[11] = (byte) (xi >> 24);
        b[12] = (byte) yi; b[13] = (byte) (yi >> 8); b[14] = (byte) (yi >> 16); b[15] = (byte) (yi >> 24);
        try {
            synchronized (this) { o.write(b); o.flush(); }
        } catch (IOException e) {
            Log.w(TAG, "pipe write failed: " + e);
        }
    }
}
