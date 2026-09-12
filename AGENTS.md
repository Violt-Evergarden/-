# AGENTS.md — 黑边触摸映射

## 必读（仅此）
先读本文件，再按需读：
- `docs/HANDOFF.md` — 当前进度与下一步（短，**状态以它为准**）
- 需要设计细节/实测结论时读 `实现方案.md`（不要默认整读）
- 需要坑清单 / 命令配方时读 `交接文档.md` §5–§6（不要默认整读）

## 禁止（会撑爆上下文）
- 不要批量读源码以外的目录；`evidence/`（截图 / atrace）**已删**，不要再找
- 不要一次读完 `交接文档.md` + `实现方案.md`
- 不要 @ 其他对话；状态以文件为准

## 项目一句话
Root 应用：把屏幕左右黑边触摸 → 注入到王者荣耀内按键；只在目标 app 前台生效（门控待做）。

## 代码位置
- `app/src/main/java/com/tm/touchmap/` — OverlayService / Injector / Daemon / Config / MainActivity / WebConfigActivity / FakeGameActivity
- `app/src/main/assets/web/` — WebUI（本地 HTML + @JavascriptInterface，无服务器）
- `tools/` — 调试脚本（`se-fakefinger.sh` = sendevent 造假手指）
- `build.ps1` — 打包（产物重定向到 `E:\AndroidDev\touchmap-build\`）

## 当前已知状态（以 HANDOFF 为准）
黑边 → 悬浮窗 → root daemon 写触摸屏节点 → 游戏收到：三种模式 + 多指 + 与真手指共存已实测通过；
缺 **M3 门控**（最大缺口）与 **M2 ghost 图标**，WebUI 校准链路待修。

## 工作方式
1. 先读 `docs/HANDOFF.md`
2. 只改必要文件
3. 重要结论写回 `docs/HANDOFF.md`（控制在 3KB 内）