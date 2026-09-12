# HANDOFF — 当前进度（精简版）

更新：2026-09-12 00:35 ｜ 已按用户要求回退到 09-11 19:10 的源码状态
本地 `assembleDebug` 通过；**真机当时已断开，未能回装旧 APK，也未移除我临时启用的 GateService**。

## 一句话
黑边触摸 → 悬浮窗 → root daemon 直接写触摸屏节点 `/dev/input/event6` → 游戏收到：
**tap / swipe / joy 三种模式 + 多指 + 与真手指共存全部实测通过**（延迟中位 ~5ms）。
**最大缺口 = M3 门控**：服务一开就吃黑边触摸，任何盖住黑边的界面都会被吃，注入进当前前台窗口。

## 本轮实测（2026-09-11 19:00–19:03）
- 启动链：`su candidate su -> uid=0(root)` → `daemon| READY node=/dev/input/event6 raw=120000x260800` → `appop self-heal` ×5
- 方向：竖屏 `overlay hidden (not landscape)`（正确）；横屏 2s 内 `overlay rebuilt game=[445,2163] keys=3`，
  `dumpsys window windows` 能看到 tm-bar。**App 全在后台、只有服务在跑时也会重建** → 「②启动映射 → 切回游戏」这条真流程是通的
- tap：`su -c input tap 2385 945` → `SND act=0 w=5 xy=1945,945` → `INJ act=0 q=11`
  → TMProbe `{"x":1945,"y":944,"lat":7,"hit":"技能1","dev":8}`（dev=8 = 与真手指同一台触摸屏）
- joy：`input swipe 2385 945 2385 645 600` → 1 DOWN + 24 MOVE + 1 UP；注入位移 = 手指位移 ×2 且夹在 r=200
  （dst 拖 -300px → 注入只走 -200px，clamp 生效），lat 1–6ms
- 多指 / 不打断真手指（用 §6 的造假手指配方）：`DOWN(轮盘) → POINTER_DOWN(注入) → POINTER_UP → MOVE(轮盘) → UP(轮盘)`，轮盘全程活着
- 复现的老坑：`am start …/.FakeGameActivity` → `IllegalStateException: Already in the pool!`（只能从 App 按钮 ④ 进）；
  `input keyevent` 不加 `su -c` → `SecurityException: INJECT_EVENTS`
- **未实装**：M2 ghost 图标（OverlayService 里没有任何 Bitmap）、M3 门控（manifest 里没有 AccessibilityService）、
  WebUI「截图」抓的是 WebUI 自己（`Bridge.screenshot()` 就是当前屏 screencap）
- 未复现（下次遇到再看）：上一轮游戏在前台横屏时窗口列表里没有 tm-bar；重启一轮后同一场景正常。
  黑边没出现时先看 logcat 有没有 `overlay rebuilt`，再 `dumpsys window windows | grep tm-bar`

## 下一步（按优先级）
0. **先连回真机**：回装当前源码生成的 APK，并把无障碍列表恢复为原 4 项（去掉 `com.tm.touchmap/.GateService`）
1. **M3 门控**：AccessibilityService 判「目标包名最上层 + 窗口矩形匹配 + 无 IME + 黑边无小窗」；
   不满足就不建窗口（现在只有「横屏就建」这一条判据）
2. **M2 ghost 图标**：在黑边 dst 上画从游戏内 src 圆裁下来的图标（alpha ≤ 0.8）
3. **WebUI 校准链路**：截图底图、canvas 不铺满要滚、保存没有确认日志
4. **手感验收（只有用户能判断）**：sens 够不够、150×150 落指区顺不顺手、技能1/2 有没有装反
   （现在按「离普攻近的 = 技能1」推的，没让用户确认过）

## 开工前先对状态
- adb 端口每次变：`adb mdns services` 扫 `_adb-tls-connect._tcp`
- 配置没落盘就跑默认值；`shared_prefs/tm.xml` 一旦存在就**只认文件**，改默认值不再生效
- `ps -A | grep -E "app_process|touchmap"` 确认只有一个 daemon；daemon 被杀**不会**自动重启

## 关键文件 / 命令
- `app/src/main/java/com/tm/touchmap/` — OverlayService / Injector / Daemon / Config / FakeGameActivity
- `app/src/main/assets/web/` — WebUI；`build.ps1` — 打包（产物在 `E:\AndroidDev\touchmap-build\`）
- 装 + 启 + 自测 + 造假手指：见 `交接文档.md` §6
