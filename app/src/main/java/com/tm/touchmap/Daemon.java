package com.tm.touchmap;

import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FileDescriptor;
import java.io.InputStreamReader;

/**
 * root 常驻进程（不是 App 的一部分，只被 app_process 调用）：
 *   CLASSPATH=/data/local/tmp/touchmap.apk app_process /system/bin com.tm.touchmap.Daemon
 *
 * 注入方式 = 直接往触摸屏节点写 MT(type B) 事件，**不用** IInputManager.injectInputEvent。
 * 原因（真机实测）：框架会把注入事件的 deviceId 强制写成 -1，我们的手指因此和真手指分属两台"设备"。
 * InputDispatcher 见到同一个窗口来了另一路手势，就把旧那路 ACTION_CANCEL 掉 —— 于是
 * 「真手指按游戏里的键会打断虚拟轮盘，虚拟键也会打断真轮盘」。改成写触摸屏节点后，
 * 我们的手指和真手指同属一台设备，框架把两路合并成同一路多指手势，谁都不打断谁。
 *
 * BTN_TOUCH 是**整台设备共享**的「有手指在按」位，谁都不能随便清零（2026-09-11 真机实测）：
 * 我们自己松开手指时写 BTN_TOUCH=0，会把**真手指**那一路也一起结束掉——框架认为整台设备都抬起来了，
 * 正在按着的轮盘直接收到 UP/CANCEL。这就是「虚拟按键打断真实轮盘」。
 * 现在：只在我们有手指按着时置 1，**永不置 0**，留给驱动去清（真手指抬完它自己会写 0）。
 * 实测「位一直留在 1」不影响下一次单指注入（EV_KEY 值没变内核本来就不上报）。
 *
 * 帧格式不变（16 字节小端）：
 *   [0]act [1]pid [2..3]pad [4..7]int t0 [8..11]float x [12..15]float y
 *   act: 0=DOWN 1=MOVE 2=UP 3=CANCEL 5=POINTER_DOWN 6=POINTER_UP 4=GEOM 9=PING
 *   GEOM 帧：x=屏宽 y=屏高，[1]=Display.getRotation()，坐标换算要用
 * pid 是 App 侧分配的逻辑手指号，本进程把它映射到一个 MT slot。
 */
public final class Daemon {
    /**
     * 我们占用的 MT slot，从 9 往下取。真实手指由驱动分配（通常从 0 往上），
     * 从高位倒着拿能最大限度避免和驱动撞 slot。
     * ponytail: 最多 5 根注入手指，够两只手用；要更多就扩这个数组，并先确认驱动 slot 上限（本机 0..9）。
     */
    private static final int[] SLOTS = {9, 8, 7, 6, 5};
    private static final int EV_SYN = 0, EV_KEY = 1, EV_ABS = 3;
    private static final int SYN_REPORT = 0;
    private static final int BTN_TOUCH = 0x14a;
    private static final int ABS_MT_SLOT = 0x2f;
    private static final int ABS_MT_POSITION_X = 0x35, ABS_MT_POSITION_Y = 0x36;
    private static final int ABS_MT_TRACKING_ID = 0x39;
    /** 64 位上是 struct input_event = 16(timeval) + 2 + 2 + 4；写事件时 time 由内核填，填 0 即可 */
    private static final int EVSZ = "aarch64".equals(System.getProperty("os.arch")) ? 24 : 16;

    private static FileDescriptor fd;
    private static int rawMaxX = 0, rawMaxY = 0;   // 触摸屏原生坐标上限（面板竖屏尺寸）
    private static int scrW = 0, scrH = 0, rot = 0;
    private static int nextTid = 1;
    private static int n = 0;                      // 我们当前按住的手指数
    private static final int[] own = new int[SLOTS.length];   // slot -> 逻辑 pid，-1 空闲
    private static final byte[] buf = new byte[EVSZ * 16];
    private static int bn = 0;

    public static void main(String[] args) {
        // 被 App 用 su 拉起来的子进程默认调度优先级很低（实测 binder 往返会被拖到几十 ms）
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        for (int i = 0; i < own.length; i++) own[i] = -1;

        String node = resolveTouchscreen();
        if (node == null) { System.err.println("FATAL touchscreen node not found"); System.exit(1); return; }
        try {
            fd = Os.open(node, OsConstants.O_WRONLY, 0);
        } catch (Throwable t) {
            System.err.println("FATAL open " + node + ": " + t);
            System.exit(1);
            return;
        }
        releaseAll();   // 上一次跑崩了可能留着按住的手指，先全部松开
        System.err.println("READY node=" + node + " raw=" + (rawMaxX + 1) + "x" + (rawMaxY + 1));

        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in, 256));
        byte[] b = new byte[16];
        while (true) {
            try {
                in.readFully(b);
            } catch (EOFException eof) {
                break;
            } catch (Throwable t) {
                System.err.println("FATAL read: " + t);
                break;
            }
            int act = b[0] & 0xff;
            int pid = b[1] & 0xff;
            int t0 = (b[4] & 0xff) | ((b[5] & 0xff) << 8) | ((b[6] & 0xff) << 16) | ((b[7] & 0xff) << 24);
            float x = Float.intBitsToFloat((b[8] & 0xff) | ((b[9] & 0xff) << 8)
                    | ((b[10] & 0xff) << 16) | ((b[11] & 0xff) << 24));
            float y = Float.intBitsToFloat((b[12] & 0xff) | ((b[13] & 0xff) << 8)
                    | ((b[14] & 0xff) << 16) | ((b[15] & 0xff) << 24));

            if (act == 9) { System.err.println("PONG"); continue; }
            long now = SystemClock.uptimeMillis();
            long q = t0 != 0 ? now - (t0 & 0xffffffffL) : -1;   // App 写管道 -> 本进程读到
            if (act == 4) {
                scrW = (int) x; scrH = (int) y; rot = pid;
                System.err.println("GEOM " + scrW + "x" + scrH + " rot=" + rot);
                continue;
            }
            if (act == 8) {
                new Thread(Daemon::takeScreenshot, "tm-shot").start();
                continue;
            }
            switch (act) {
                case 0: case 5:                 // DOWN / POINTER_DOWN
                case 1:                         // MOVE（pid 没见过就当成新手指按下，防重/丢帧）
                    down(pid, x, y);
                    break;
                case 2: case 6: case 3:         // UP / POINTER_UP / CANCEL（只抬这一根，不动别人）
                    up(pid);
                    break;
                default:
                    continue;
            }
            if (act != 1) {
                System.err.println("INJ act=" + act + " id=" + pid + " n=" + n + " q=" + q);
            }
        }
        releaseAll();
        System.err.println("BYE");
    }

    /** /proc 里没有坐标范围，就借 getevent -pl 的文本输出拿节点和 ABS 范围（只在启动时跑一次） */
    private static String resolveTouchscreen() {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"getevent", "-pl"});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String node = null, cur = null, line;
            while ((line = r.readLine()) != null) {
                String s = line.trim();
                int d = s.indexOf("/dev/input/");
                if (s.startsWith("add device") && d >= 0) {
                    cur = s.substring(d).trim();
                } else if (s.startsWith("ABS_MT_POSITION_X")) {
                    node = cur;
                    rawMaxX = lastNum(s);
                } else if (s.startsWith("ABS_MT_POSITION_Y")) {
                    rawMaxY = lastNum(s);
                }
            }
            r.close();
            p.destroy();
            if (node != null && rawMaxX > 0 && rawMaxY > 0) return node;
        } catch (Throwable t) {
            System.err.println("getevent failed: " + t);
        }
        return null;
    }

    private static void takeScreenshot() {
        try {
            Process process = new ProcessBuilder("/system/bin/sh", "-c",
                    "rm -f /data/user/0/com.tm.touchmap/cache/tm_icon_shot.png; /system/bin/screencap -p /data/user/0/com.tm.touchmap/cache/tm_icon_shot.png")
                    .redirectErrorStream(true).start();
            int code = process.waitFor();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) output.append(line).append('\n');
            }
            System.err.println("SHOT " + (code == 0 ? "ok" : "fail") + " output=" + output.toString().trim());
        } catch (Throwable t) {
            System.err.println("SHOT fail " + t);
        }
    }

    private static int lastNum(String s) {
        int i = s.indexOf("max ");
        if (i < 0) return 0;
        int j = i + 4, k = j;
        while (k < s.length() && Character.isDigit(s.charAt(k))) k++;
        return k > j ? Integer.parseInt(s.substring(j, k)) : 0;
    }

    // ---- 逻辑 pid <-> MT slot ----
    private static int slotOf(int pid) {
        for (int i = 0; i < own.length; i++) if (own[i] == pid) return i;
        return -1;
    }

    private static int freeSlot() {
        for (int i = 0; i < own.length; i++) if (own[i] < 0) return i;
        return -1;
    }

    private static void down(int pid, float x, float y) {
        int i = slotOf(pid);
        if (i < 0) {
            i = freeSlot();
            if (i < 0) return;                 // 超过上限：忽略，不动已有手指
            own[i] = pid;
            n++;
            put(EV_ABS, ABS_MT_SLOT, SLOTS[i]);
            put(EV_ABS, ABS_MT_TRACKING_ID, nextTid++ & 0x7fff);
        } else {
            put(EV_ABS, ABS_MT_SLOT, SLOTS[i]);
        }
        int[] r = toRaw(x, y);
        put(EV_ABS, ABS_MT_POSITION_X, r[0]);
        put(EV_ABS, ABS_MT_POSITION_Y, r[1]);
        if (n > 0) put(EV_KEY, BTN_TOUCH, 1);
        put(EV_SYN, SYN_REPORT, 0);
        flush();
    }

    private static void up(int pid) {
        int i = slotOf(pid);
        if (i < 0) return;
        put(EV_ABS, ABS_MT_SLOT, SLOTS[i]);
        put(EV_ABS, ABS_MT_TRACKING_ID, -1);
        own[i] = -1;
        n--;
        put(EV_SYN, SYN_REPORT, 0);
        flush();
    }

    private static void releaseAll() {
        for (int s : SLOTS) {
            put(EV_ABS, ABS_MT_SLOT, s);
            put(EV_ABS, ABS_MT_TRACKING_ID, -1);
        }
        put(EV_SYN, SYN_REPORT, 0);
        flush();
        for (int i = 0; i < own.length; i++) own[i] = -1;
        n = 0;
    }

    /** 显示坐标 -> 触摸屏原生坐标。rawX 是面板竖屏宽、rawY 是面板竖屏高。 */
    private static final int[] R = new int[2];
    private static int[] toRaw(float x, float y) {
        if (scrW <= 0 || scrH <= 0 || rawMaxX <= 0 || rawMaxY <= 0) {
            R[0] = (int) x; R[1] = (int) y; return R;
        }
        float rx = rawMaxX + 1, ry = rawMaxY + 1;
        switch (rot) {
            case 0:   // ROT_0（竖屏）
                R[0] = (int) (x * rx / scrW);
                R[1] = (int) (y * ry / scrH);
                break;
            case 2:   // ROT_180
                R[0] = (int) ((scrW - x) * rx / scrW);
                R[1] = (int) ((scrH - y) * ry / scrH);
                break;
            case 3:   // ROT_270
                R[0] = (int) (y * rx / scrH);
                R[1] = (int) ((scrW - x) * ry / scrW);
                break;
            default:  // ROT_90（横屏常态，真机实测过）
                R[0] = (int) ((scrH - y) * rx / scrH);
                R[1] = (int) (x * ry / scrW);
                break;
        }
        return R;
    }

    private static void put(int type, int code, int value) {
        if (bn + EVSZ > buf.length) flush();   // 自愈：攒满了先落盘，别越界
        int o = bn;
        // 前 16 字节 timeval 留 0：内核写事件时自己打时间戳
        buf[o + 16] = (byte) type;
        buf[o + 17] = (byte) (type >> 8);
        buf[o + 18] = (byte) code;
        buf[o + 19] = (byte) (code >> 8);
        buf[o + 20] = (byte) value;
        buf[o + 21] = (byte) (value >> 8);
        buf[o + 22] = (byte) (value >> 16);
        buf[o + 23] = (byte) (value >> 24);
        bn = o + EVSZ;
    }

    private static void flush() {
        if (bn == 0) return;
        try {
            Os.write(fd, buf, 0, bn);
        } catch (Throwable t) {
            System.err.println("FATAL write: " + t);
        }
        bn = 0;
    }
}
