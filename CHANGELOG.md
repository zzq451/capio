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
