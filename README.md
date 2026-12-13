# Capio

> **A no-nonsense Android screen recorder.** 120 fps, real bitrate control, honest device limits.
> 一个不糊弄人的安卓录屏：真帧率、真码率、把设备上限如实告诉你。

---

## 为什么叫 Capio

`capere`——拉丁语「抓取」。短、干净、不撞车，而且和界面里那个「取景框 + 录制红点」是同一个意象：

它干的事则是**解除上限**：

- 镜像管线默认 60Hz → 用 `Surface.setFrameRate` 报帧率意图，并如实显示 `屏 120Hz · 录入 118fps`
- 编码器有 2176 高度上限 → 不偷偷降质，直接告诉你「编码器最高 2176 高，屏幕 2340 高必然要缩」
- 别的录制器只给三档码率 → 这里 2 Mbps 到 400 Mbps 随便填，还有 CQ 画质优先模式
- 不知道参数该选什么 → 「自动·画质 / 平衡 / 帧率」按**实测吞吐**自己算

## 功能

| 分组 | 项 |
|---|---|
| 分流 | 自动·画质 / 自动·平衡 / 自动·帧率 / 手动 |
| 分辨率 | 480P / 720P / 1080P / 4K / 原始 / 自定义 `宽x高`，并**自动收进编码器能力** |
| 帧率 | 15 / 24 / 30 / 60 / 90 / 120 |
| 码率 | 4M / 8M / 16M / 30M / 60M / 100M / 自定义 ≤400 Mbps |
| 码率模式 | VBR / **CQ 画质优先** / CBR |
| 视频编码 | H.264 / H.265，**显式挑硬件编码器**（`createByCodecName`） |
| 音频 | 无 / 麦克风 / 系统内录 / 混音；64–320 kbps；44.1/48 kHz；单声道/立体声 |
| 其他 | 开始前倒计时、固定帧率（补帧）、录制时强制 120Hz（root / Shizuku） |

界面按 **Apple Human Interface Guidelines** 做：17sp 正文、44dp 控件、语义色、对比度全部 ≥4.5:1。

## 亮点：把「黑盒」打开

大多数录屏 App 不告诉你它到底录了多少帧、为什么画质差。这个 App 会：

1. **编码器预检**：开工前查 `MediaCodecInfo.VideoCapabilities`，把支持的最大尺寸/帧率显示出来
2. **参数自动收口**：吃不下就等比缩到能用的最近尺寸，并标注「已收到 W×H」
3. **实时帧率**：通知栏和界面显示 `屏 120Hz · 录入 118fps`
4. **录完自报**：`1004×2176 · 11.3 秒 · 549 帧 · 实际 48.5 fps（设置 120）`
5. **帧样自检**：一键测「镜像能吐多少帧 / 编码能出多少帧 / 哪条是瓶颈」
6. **自检文件**：`Download/Capio/diag.txt` 记录屏幕刷新率、每个编码器的真实能力、每次自动调参的依据

## 构建（不用 Gradle）

```bash
./build.sh 5.0 32          # 参数1=versionName 参数2=versionCode
# 产物 build/Capio-5.0.apk
```

流程：`aapt2 compile` → `aapt2 link`（生成 R.java）→ `javac --release 8` →
`d8 --release` → 塞 classes.dex → `apksigner sign`。

依赖（放在 `/opt`）：

- JDK 17：`/opt/jdk-17.0.2`
- android-30：`/opt/android-sdk/platforms/android-30/android.jar`
- build-tools 30.0.3：`d8`、`apksigner`（`aapt2`/`zipalign` 用系统的 arm64 版）
- Shizuku：`dev.rikka.shizuku:{api,provider,aidl,shared}:13.1.5` 四个 AAR 里的 `classes.jar`

无 Gradle、无 AndroidX、无 Kotlin，APK 86 KB。

## 源码

```
src/app/capio/
  MainActivity.java    界面、参数收集与自动调参、权限
  RecordService.java   前台服务、MediaProjection、通知、倒计时、root/Shizuku 通道
  RecorderEngine.java  编码/封装/混音（核心）
  CodecProbe.java      编码器能力查询与选码器
  AutoTuner.java       自动调参（画质/平衡/帧率）
  FrameTest.java       帧样自检
  RootHelper.java / ShizukuShell.java / ForceHz.java   强制 120Hz 的两条通道
res/                   深色界面（手写 XML + HIG 语义色）
```

## 已知上限（硬件层，不是 bug）

- 竖屏原生 1080×2340 **录不了**：本机所有编码器最大高度 2176 → 只能 1004×2176（93%）
- 横屏 2340×1080 是 1:1 原生 ✓
- 4K 竖屏不可能；横屏 3840×2160 只有 ~32 fps
- 系统内录要求 Android 10+，且被录 App 可以拒绝
- 通话音频系统禁止内录

## 逐帧时间戳的一个坑

部分机型的 surface 输入时间戳是**纳秒**，直接交给 `MediaMuxer` 会让时长 ×1000（6 秒变 1 小时 50 分）。
`RecorderEngine` 会缓冲头几帧，用 `elapsedRealtimeNanos` 对照判单位，再统一换算——不是硬写死 /1000。

## License

MIT
