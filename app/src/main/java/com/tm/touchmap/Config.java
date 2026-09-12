package com.tm.touchmap;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 全局配置。所有坐标都是「横屏全屏显示坐标」：(0,0)-(screenW,screenH)。
 * 按键字段：name / src=[cx,cy,r]（游戏内选区）/ dst=[cx,cy,w,h]（黑边里的落指区）
 *          mode=tap|swipe|joy / sens / dead / mult / alpha
 */
final class Config {
    private static final String PREF = "tm", K_GEOM = "geom", K_KEYS = "keys";

    int screenW = 2608, screenH = 1200;
    int gameLeft = 445, gameRight = 2163;
    JSONArray keys = new JSONArray();

    static Config load(Context c) {
        Config cfg = new Config();
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        try {
            String g = sp.getString(K_GEOM, null);
            if (g != null) {
                JSONObject o = new JSONObject(g);
                cfg.screenW = o.optInt("screenW", cfg.screenW);
                cfg.screenH = o.optInt("screenH", cfg.screenH);
                cfg.gameLeft = o.optInt("gameLeft", cfg.gameLeft);
                cfg.gameRight = o.optInt("gameRight", cfg.gameRight);
            }
            String k = sp.getString(K_KEYS, null);
            if (k != null) cfg.keys = new JSONArray(k);
        } catch (Exception ignored) {
        }
        if (cfg.keys.length() == 0) cfg.keys = sampleKeys();
        return cfg;
    }

    /**
     * 第一次跑起来的样例（坐标 2026-09-11 从王者荣耀真机截图量的，见交接文档 §6.7）：
     * 右黑边两个技能都用 joy —— 按下就是点击，按住拖出去就是瞄准，joy 是 tap 的超集；
     * 左黑边轮盘用 joy。sens=2.0：黑边落指区只有 150px，翻倍才能把游戏内的技能轮盘推到边。
     */
    private static JSONArray sampleKeys() {
        JSONArray a = new JSONArray();
        a.put(key("技能1", 1945, 945, 200, 2385, 945, 150, 150, "joy", 2.0));
        a.put(key("技能2", 1855, 1095, 200, 2385, 1095, 150, 150, "joy", 2.0));
        a.put(key("轮盘", 700, 900, 200, 222, 900, 200, 200, "joy", 1.0));
        return a;
    }

    private static JSONObject key(String n, float sx, float sy, float sr,
                                  float dx, float dy, float dw, float dh, String mode, double sens) {
        JSONObject o = new JSONObject();
        try {
            o.put("name", n);
            o.put("src", new JSONArray().put(sx).put(sy).put(sr));
            o.put("dst", new JSONArray().put(dx).put(dy).put(dw).put(dh));
            o.put("mode", mode);
            o.put("sens", sens).put("dead", 0.05).put("mult", 1.0).put("alpha", 0.7);
        } catch (Exception ignored) {
        }
        return o;
    }

    void save(Context c) {
        try {
            JSONObject g = new JSONObject().put("screenW", screenW).put("screenH", screenH)
                    .put("gameLeft", gameLeft).put("gameRight", gameRight);
            // commit() 同步落盘：apply() 是异步的，WebUI 改完紧接着 force-stop（调试常态）会把配置丢掉
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString(K_GEOM, g.toString()).putString(K_KEYS, keys.toString()).commit();
        } catch (Exception ignored) {
        }
    }

    String toJson() {
        try {
            return new JSONObject().put("screenW", screenW).put("screenH", screenH)
                    .put("gameLeft", gameLeft).put("gameRight", gameRight)
                    .put("keys", keys).toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    void fromJson(String s) {
        try {
            JSONObject o = new JSONObject(s);
            screenW = o.optInt("screenW", screenW);
            screenH = o.optInt("screenH", screenH);
            gameLeft = o.optInt("gameLeft", gameLeft);
            gameRight = o.optInt("gameRight", gameRight);
            JSONArray k = o.optJSONArray("keys");
            if (k != null) keys = k;
        } catch (Exception ignored) {
        }
    }

    int leftBarW() { return Math.max(0, gameLeft); }
    int rightBarX() { return gameRight; }
    int rightBarW() { return Math.max(0, screenW - gameRight); }

    /** 注入点必须落在游戏窗口矩形里，否则没有任何窗口接收（真机实测） */
    float clampX(float x) { return Math.max(gameLeft, Math.min(gameRight, x)); }
    float clampY(float y) { return Math.max(0, Math.min(screenH, y)); }
}
