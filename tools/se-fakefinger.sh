#!/system/bin/sh
# 造假手指：直接往触摸屏节点写 MT-B 事件，用来在不碰真相机手指的情况下
# 复现/回归「注入 vs 真手指」类问题（比如 BTN_TOUCH 被清 0 导致真轮盘被打断）。
# 前置：先用 App 里的「④ 打开假游戏」把 FakeGameActivity 调到前台（landscape）。
# 用法：adb push tools/se-fakefinger.sh /data/local/tmp/se.sh && adb shell "su -c 'sh /data/local/tmp/se.sh'"
# 判据：logcat -s TMProbe:V 里应是
#   DOWN(轮盘) → POINTER_DOWN(注入) → POINTER_UP → MOVE(轮盘) → UP(轮盘)
D=/dev/input/event6
se() { sendevent $D $1 $2 $3; }

# 假手指按住游戏内轮盘：display (700,900) -> raw (30000,70000)
se 3 47 0; se 3 57 300; se 3 53 30000; se 3 54 70000; se 1 330 1; se 0 0 0
sleep 1
# 另一根手指落到右黑边「技能1」落指区：display (2385,945) -> raw (25500,238500)；悬浮窗会注入 (1945,945)
se 3 47 1; se 3 57 301; se 3 53 25500; se 3 54 238500; se 1 330 1; se 0 0 0
sleep 2
se 3 47 1; se 3 57 -1; se 0 0 0
sleep 1
# 轮盘那根手指继续拖、再抬起
se 3 47 0; se 3 53 32000; se 3 54 74000; se 0 0 0
sleep 1
se 3 47 0; se 3 57 -1; se 1 330 0; se 0 0 0