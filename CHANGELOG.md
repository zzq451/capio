## v9.95.11
- Android 16（API 36）实时动态：录制通知请求 promoted ongoing，状态栏胶囊短文本「录制中」
- 意见反馈自动附带诊断信息（版本/机型/系统/ROM/cfg/引擎日志等）
- diag 增加 ROM 版本：getprop 关键词筛选（EMUI/MIUI/One UI/Flyme/RedMagic/MyOS/ZUI/ROG…）+ Build.DISPLAY
- diag 增加 liveUpdate 状态（canPost / promoted / shortCritical）
- 实时动态引导：引导页「权限准备」卡片（仅 Android 16+ 显示）、录制开始时若未开启则提示一键跳设置（只提示一次）
- 清理遗留旧命名，统一 Capio（keystore/线程名/prefs/diag 路径）

## v9.95.1
- 关于页新增意见反馈（Bug 反馈 / 功能建议 / 优化·其他），可提交 GitHub Issues 或发邮件到 1599487358@qq.com
- 2K 档位（1080P 下、4K 上）、帧率按屏幕刷新率动态追加 >120 选项
- 分辨率收口 / 帧率收口 拆成两个开关，可分别关闭
- 关闭收口时保留分辨率，仅把帧率降到编码器上限
- 高码率（>100M）自动抬高编码 Level；引导权限页加「后台弹出界面」项
- 录制中系统压回 60Hz 时每 3 秒重试强制帧率

## v9.95
- 引导页权限准备新增「后台弹出界面（部分机型）」
- 自定义码率上限 120 Mbps（200M 会花屏发糊）

## v9.94
- 文案：强制 120Hz → 强制到达设置帧率

## v9.93
- 新增各厂商「岛」适配层 Island.java：默认空实现，不改现有行为；录制开始/完成时各发一次回调，以后拿到厂商权限只需填 Adapter

## v9.90
- 强制120Hz 探测日志：列出 refresh/fps 相关键

## v9.91
- 强制120Hz 自动识别厂商刷新率键（huawei_screen_refresh 等）

## v9.92
- 动态探测系统设置里所有含 refresh 的数值键写入 120（存在才写，停止恢复），覆盖 vivo/小米/OPPO 等厂商

# 更新日志

## v7.0
- 右上角加设置入口（齿轮），内含「关于」
- 关于页：名称、版本、包名、技术说明、开源协议、更新日志、恢复默认参数

## v6.9
- 「上一条」统计、自检结果、上次文件名改为持久化，重启后仍在
- 修复自检动画指示条一直显示成白杠的问题

## v6.8
- 「上一条」下方增加说明：为什么实际帧率不等于设置值
- 修复音频码率显示 `320000 kbps`（应为 320 kbps）

## v6.7
- 无障碍拆成「授权行 + 独立开关」，授权后不再自动启用
- 状态色去掉红色：未授权改用浅灰

## v6.5
- 新增悬浮球：录制时显示，拖动移动，单击停止
- 新增 `SYSTEM_ALERT_WINDOW` 权限

## v6.3
- 新增无障碍触点（`TYPE_ACCESSIBILITY_OVERLAY`，免 root）
- 增加「部分机型会忽略系统设置」的提示

## v5.9 ~ v6.0
- 支持 `WRITE_SETTINGS`：无 root 也能开触摸点、强制 120Hz（部分机型无效）

## v5.6
- 新增显示触摸点（root / Shizuku）
- 新增自动分段（达上限用同一份授权续录）

## v5.4
- 全部参数自动记忆，改动 500ms 落盘

## v5.3
- 选择器从点击行位置放大展开，300ms 先快后慢

## v5.1
- 修复 ARGB 色值写反导致小字泛黄绿的问题

## v5.0
- 更名 Capio，包名 `app.capio`，新图标（深灰底 + 白取景框 + 红点）

## v4.2
- 分辨率/帧率/码率/编码改成「点开弹窗选择」的 Picker

## v3.3
- 三档自动调参：画质 / 平衡 / 帧率

## v3.0
- 首个完整版：编码器预检、自动收口、实时帧率、自检、参数记忆

## v9.67
- 发布到 GitHub（zzq451/capio），附首个 Release
- 关于页「开源仓库」指向真实地址
- 后续计划：应用内 OTA 检查更新（走 GitHub Releases API，无需服务器）、GL 区域录制

## v9.66
- 修复画面发灰/发黑：色彩标记改为 BT.601 + 受限范围，与编码器实际行为一致
- 码率模式改为 VBR / CBR / CQ 三档，修正与引擎枚举错位的问题
- 显式设置 Profile / Level 5.1，高码率不再被低 Level 卡住
- 分辨率下方给出「已收口」与「超出编码能力」的具体建议
- 新增视频库、视频裁剪器（流复制秒保存）、四屏启动引导
- 控制中心瓷砖改为读落盘状态，与 App 内状态同步

## v9.72
- 新增区域录制：上半屏 / 下半屏 / 左半屏 / 右半屏（GL 裁剪渲染层，编码器只吃裁剪后尺寸，屏幕镜像仍是整屏）
- 全屏模式走原链路，行为与之前完全一致；裁剪渲染启动失败时自动回退全屏，不影响录制
- 修复更新日志弹窗最上面两行的换行显示成字面 `\n`

## v9.76
- **区域录制黑屏真正修好**：`CropRenderer` 的片元着色器补上
  `uniform mat4 uTx`（`SurfaceTexture.getTransformMatrix()`），纹理坐标先按裁剪矩形取区域、
  再换到 GL 的 y 向上，最后乘 `uTx` 才落到真正的采样空间。v9.75 只是算了矩阵没在着色器里用，
  所以整帧采到的是无效区域 → 全黑
- **区域录制时长（录几秒出 24 秒）**：帧时间戳不再用 `SurfaceTexture` 的绝对时间戳，
  改为「墙钟经过时间按目标帧间隔量化」（第 n 帧 PTS = round(墙钟/间隔) × 间隔）。
  原来首帧基准可能被「补帧」分支写成 0，基准一错后面整体偏移；现在无论编码器是否真的
  采用 `eglPresentationTimeANDROID`，时间轴都等于真实经过时间
- 渲染层日志不再丢失：匿名 `Reporter` 里的 `note(s)` 变成了递归调用自己 →
  `StackOverflowError` 被 `catch(Throwable)` 吞掉，v9.75 的 `crop` 日志一条都没进 diag
- 新增诊断：首帧 transform 矩阵 16 个值、前 5 帧 PTS、`eglPresentationTimeANDROID`
  返回值、编码器输出前 3 帧 PTS 与真实经过时间对照、写盘 PTS 首末值
- 新增成片自检（仅区域录制）：录完用 `MediaMetadataRetriever` 读回文件，打印时长/尺寸与
  首帧 4×4 亮度分布，全黑或区域错位在 diag 里就能一眼看出
- 心跳日志即使某轮没画出帧也会记录（原来被 `continue` 跳过）
- 全屏录制链路不变：区域未启用时不做任何额外工作

## v9.74
- 区域录制渲染层重写（`CropRenderer`）：
  - **所有 EGL / GL / SurfaceTexture 操作搬进渲染线程**，包括 `eglInitialize`、建 context、
    `eglCreateWindowSurface`、建纹理与 `SurfaceTexture`。原来在调用线程建好后跨线程
    `makeCurrent`，部分机型上会静默失败（不抛异常、零输出）
  - EGL 配置补 `EGL_RECORDABLE_ANDROID`：MediaCodec 输入面在多数机型上只认这种配置，
    缺了它 `eglSwapBuffers` 会一直失败（画面进不去编码器）；选不到时自动退回普通配置
  - `SurfaceTexture.setDefaultBufferSize` 改为 **VirtualDisplay 整屏尺寸**（原来给的是裁剪后尺寸，
    producer/consumer 尺寸不一致，既可能丢帧也损失锐度）
  - 逐步日志：初始化每一步、首帧 `getTransformMatrix`、`updateTexImage` / 画 / `swapBuffers`
    分步异常（含 EGL 错误码原文）、每 500ms 心跳（来帧 / update / 送编码器 / 异常 / gl 错误）
  - 计数器全部 `volatile`（原来 `frameCount` 非 volatile，跨线程读到的可能永远是 0）
- 零帧保护：区域录制渲染 0 帧时**不保存空文件**，直接删除并报出统计信息；
  引擎在 2.5 秒仍无画面时提前失败，不再录出一段空白
- 全屏录制链路保持原样（区域未启用时不做任何额外工作）
- 修复更新日志弹窗首行换行显示成字面 `\n`

## v9.77
- **区域录制全黑真正修好（根因：着色器用了错的采样器）**：`CropRenderer` 绑定的是
  `GL_TEXTURE_EXTERNAL_OES` 外部纹理，片元着色器却声明成普通 `uniform sampler2D uTex`。
  编译/链接/`glGetError` 全部正常，但 Adreno 驱动对这种「普通 sampler 采 OES 纹理」的
  采样结果恒为 0 → 帧一直在到、编码器一直有输入、成片整帧全黑。v9.76 的
  `uTx` 变换矩阵不是黑屏原因（真机日志里 transform 是单位矩阵、采样坐标本来就对）
- 着色器改为 `#extension GL_OES_EGL_image_external : require` +
  `uniform samplerExternalOES uTex`（扩展指令必须是 shader 第一行）
- **transform 矩阵改为每帧刷新**：原来只在「第一次 `updateTexImage`」时抓一次，
  那会儿可能还没有任何帧（`getTimestamp()` 返回 0），抓到的是单位矩阵并被永久锁死
- **「来帧」计数修正**：`getTimestamp() == 0` 表示上游从没送过帧，不再算作新帧；
  统计项改名为「真新帧」，只按时间戳变化计数
- **上游无帧判定**：`getTimestamp()` 连续 1.5 秒为 0 即判定上游无帧，写入引擎日志；
  视频线程 watchdog 在 2.5 秒时以明确中文错误中止本次录制（「区域录制没有收到屏幕画面…」），
  不再产出黑片
- 新增诊断：`setDefaultBufferSize` 的实际尺寸、`updateTexImage` 前后两次 `getTimestamp`、
  首帧 transform（带 buf 尺寸）、每 500ms 心跳里的「本次真新帧 +N/update N 次」与累计统计
- 关于页更新日志里 v9.76 那行字面 `\n` 修正为真换行
- 全屏录制链路不变；未动色彩/码率/Level 设置


## v9.89
- 修复强制120Hz在 WRITE_SETTINGS 写入失败后未调用 Shizuku/root 回退
- 触摸点同样保证走 Shizuku 回退

## v9.88
- 录制完成静默通知：只在通知栏显示，无声音无横幅；新开录时自动清除

## v9.87
- 横竖屏切换自动适配选区界面
## v9.86
- 「居中」按钮；数值框填宽高自动等比居中
## v9.85
- 数值输入「左,上,宽,高」；修复录制中控制中心无法停止
## v9.84
- 选区遮罩覆盖状态栏/刘海
## v9.83
- 贴边内缩 36dp；区域瓷砖先选区再授权
## v9.82
- 控制中心状态自愈
## v9.81
- 双指捏合缩放选区
## v9.80
- 修复拖动不重绘；10% 边距；顶部预设；Capio 区域设置瓷砖

## v9.79
- 区域录制支持自定义选区：拖四角改大小、拖内部移动，确定后保存为自定义矩形
- 新增控制中心「Capio 区域」快捷开关：一键按区域设置开录，录制中点一下停止

## v9.78
- **重写区域录制 GL 管线**（不再继续打补丁）
- **根因：成片首帧恒黑**——渲染循环一启动就画 `glClear` 后的纯黑画面：
  `lastSwapAt` 初值为 0，第一轮就满足 `keepAlive`，在 SurfaceTexture 收到第一帧之前
  已经往编码器送了黑帧；同时 `uTx` 在首帧前还是零矩阵。成片的 PTS=0 关键帧（I 帧）
  因此永远是黑的，首帧亮度自检恒为 0；而「送编码器」计数照常增长，看起来一切正常
- 现在**收到第一帧真实画面（`getTimestamp()` 变化且非 0）之前，绝不往编码器送帧**；
  没有新帧时沿用上一帧重画，保证编码器不断粮
- GL 管线改为两段：VirtualDisplay → SurfaceTexture(OES) →［pass1 裁剪 + `uTx`］→
  FBO(RGBA8888，尺寸=编码器输入) →［pass2 sampler2D 贴满］→ 编码器输入面 → swap。
  编码器收到的是最普通的 2D 纹理，规避 OES 直出输入面的驱动兼容问题
- 每步检查返回值并带阶段名报错：着色器编译/链接、FBO 完整性、
  `eglCreateWindowSurface`/`eglMakeCurrent`、`glGetError`（pass1/pass2 分别标出）、
  `eglPresentationTimeANDROID`、`eglSwapBuffers`；EGL 配置必须
  `RECORDABLE + RGBA8888 + ES2`，查不到直接报中文错误，不再静默退回
- **GL 探针**：pass1 后 `glReadPixels` 读 FBO 的 4×4 亮度（首帧 + 每 240 帧），
  pass2 后读一次编码器面；FBO 有画面而成片黑 = 交换/编码器面问题，FBO 也黑 = OES 采样问题
- 心跳每 500ms：本次/累计 真新帧、update、draw、swap 成功/失败、异常、GL 错误、
  最后一次错误、FBO 探针
- Watchdog：2.5 秒内 swap 成功次数为 0 直接判失败（中文错误，不产黑片）；
  成片自检同时看首帧与中段，两处都黑则判定全黑，删除文件并报错
- 纹理坐标清理：uCrop 使用屏幕比例（y 向下），着色器内一次性换到 GL y 向上空间再乘 uTx
- 未改动 PTS 逻辑、色彩/码率/Level（BT.601 受限范围、CBR、Level 5.1）与全屏录制链路
