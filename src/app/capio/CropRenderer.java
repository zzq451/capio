package app.capio;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 区域录制：屏幕画面经 SurfaceTexture 进来，用着色器裁出指定矩形，再送进编码器。
 *
 * <p>设计要点（v9.74 重写）：
 * <ul>
 *   <li><b>所有 EGL / GL / SurfaceTexture 操作都在同一个线程（渲染线程）完成</b>。
 *       EGL 的 display / context / surface 都是线程绑定的，跨线程 makeCurrent 在部分机型上
 *       会静默失败（不抛异常、直接无输出），所以初始化也不在调用线程做。</li>
 *   <li>SurfaceTexture 的缓冲区尺寸用 <b>VirtualDisplay 的整屏尺寸</b>（bufW×bufH），
 *       不是裁剪后的尺寸；用裁剪尺寸会让 producer 与 consumer 尺寸不一致，既可能丢帧，
 *       也会牺牲锐度。</li>
 *   <li>EGL 配置带上 EGL_RECORDABLE_ANDROID：MediaCodec 的输入面在不少机型上只认这种配置，
 *       缺了它 eglSwapBuffers 会一直失败（画面进不去编码器）。</li>
 *   <li>每一步都单独计数并写日志：上游真新帧（时间戳变化）、updateTexImage、回调次数、
 *       真正送进编码器的帧、异常次数与最后一次错误原文。
 *       零帧时用户看 diag 就能判断卡在哪一层。</li>
 *   <li><b>OES 纹理必须用 samplerExternalOES</b>（v9.77 修的就是这条）：写成普通
 *       sampler2D 时驱动不报错、采样恒为黑。</li>
 * </ul>
 */
public class CropRenderer {

    private static final String TAG = "CropRenderer";
    private static final int FLOAT_SIZE = 4;
    /** 部分机型的编码器输入面只接受带这个属性的 EGL 配置 */
    private static final int EGL_RECORDABLE_ANDROID = 0x3142;

    /** 把关键步骤写进引擎日志（RecorderEngine.note） */
    public interface Reporter {
        void note(String s);
    }

    private static final String VS =
            "attribute vec2 aPos;\n"
          + "attribute vec2 aTex;\n"
          + "varying vec2 vTex;\n"
          + "void main() {\n"
          + "  gl_Position = vec4(aPos, 0.0, 1.0);\n"
          + "  vTex = aTex;\n"
          + "}\n";

    /**
     * 片元着色器：先按 uCrop 在「屏幕坐标（y 向下）」里取区域，再换成 GL 的 y 向上，
     * 最后乘 SurfaceTexture.getTransformMatrix() 的 uTx 才能落到真正的采样坐标。
     *
     * <p><b>v9.77 黑屏根因</b>：这里绑的是 <code>GL_TEXTURE_EXTERNAL_OES</code>，
     * 必须用 <code>samplerExternalOES</code> 采样，并且着色器第一行要有
     * <code>#extension GL_OES_EGL_image_external : require</code>。
     * 之前写成普通的 <code>sampler2D</code>：编译能过、链接能过、glGetError 也是 0，
     * 但 Adreno 驱动对「普通 sampler 采 OES 纹理」的采样结果是 <b>恒等于 0（纯黑）</b>，
     * 于是帧一直在到、编码器一直有输入、成片却整帧全黑（v9.76 真机日志就是这样：
     * 回调=73 / update=736 / 送编码器=88，首帧亮度却全是 0）。
     */
    private static final String FS =
            "#extension GL_OES_EGL_image_external : require\n"
          + "precision mediump float;\n"
          + "varying vec2 vTex;\n"
          + "uniform samplerExternalOES uTex;\n"
          + "uniform vec4 uCrop;\n"     // x, y, w, h（0..1，y 从屏幕顶部算）
          + "uniform mat4 uTx;\n"       // SurfaceTexture.getTransformMatrix()
          + "void main() {\n"
          + "  vec2 p = uCrop.xy + vTex * uCrop.zw;\n"
          + "  p.y = 1.0 - p.y;\n"
          + "  gl_FragColor = texture2D(uTex, (uTx * vec4(p, 0.0, 1.0)).xy);\n"
          + "}\n";

    /** 编码器吃下的尺寸（偶数） */
    private final int outW, outH;
    /** SurfaceTexture 的缓冲区尺寸 = VirtualDisplay 的整屏尺寸 */
    private final int bufW, bufH;
    private final float cx, cy, cw, ch;
    private final long intervalMs;
    /** 目标帧间隔（纳秒）：时间戳一律按它量化，保证 CFR 对齐 */
    private final long intervalNs;
    private final int fps;
    private final Reporter rep;

    private final Object lock = new Object();
    private final CountDownLatch ready = new CountDownLatch(1);

    private Surface encoderSurface;
    private volatile Surface inputSurface;
    /** 只在渲染线程里访问 */
    private SurfaceTexture surfaceTexture;
    private Thread renderThread;

    private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;

    private int program, texId, aPos, aTex, uTex, uCrop, uTx;
    private final float[] txMatrix = new float[16];
    private boolean txReady;
    private FloatBuffer vertexBuf, texBuf;
    private long startWall;
    private long lastPtsNs;
    /** 时间戳基准（第一帧绘制时的墙钟纳秒）：PTS 一律按墙钟算，不再信 SurfaceTexture 时间戳 */
    private long baseWallNs = -1;
    private int frameNo;
    private int ptsLogged;
    private int ptCallLogged;
    private boolean firstFrameLogged;
    private boolean transformLogged;
    private boolean uTxWarned;

    private volatile boolean running;
    private volatile boolean framePending;
    private volatile Throwable initError;

    /** 渲染线程写、别的线程读的计数：一律 volatile，否则读到的可能永远是最初的 0 */
    private volatile long cbCount;      // onFrameAvailable 回调次数（仅作诊断，渲染不依赖它）
    private volatile long arriveCount;  // 真的收到新帧的次数（timestamp 变化且非 0）
    private volatile long updCalls;     // updateTexImage 调用次数
    private volatile long frameCount;   // 真正画完并 swap 进编码器的帧
    private volatile long errCount;     // 渲染异常次数
    private volatile long glErrCount;   // GL 错误码次数
    private volatile String lastError = "";
    /** 上游（VirtualDisplay → SurfaceTexture）长期没有真帧：由 RecorderEngine 据此报明确错误 */
    private volatile boolean upstreamSilent;
    /** 第一次调用 updateTexImage 的墙钟时间，用于「多久没真帧」的判定 */
    private long firstUpdMs = -1;
    private int tsLogged;
    private long lastSeenTs = Long.MIN_VALUE;

    public CropRenderer(float x, float y, float w, float h,
                        int outW, int outH, int bufW, int bufH, int fps, Reporter rep) {
        this.cx = x; this.cy = y; this.cw = w; this.ch = h;
        this.outW = Math.max(2, outW & ~1);
        this.outH = Math.max(2, outH & ~1);
        this.bufW = Math.max(2, bufW & ~1);
        this.bufH = Math.max(2, bufH & ~1);
        // 送帧节奏跟着目标帧率走（25fps 以上按 33ms）
        int f = (fps < 5 || fps > 120) ? 30 : fps;
        this.fps = f;
        this.intervalMs = Math.max(4, 1000 / f - 1);
        this.intervalNs = Math.max(1000000L, 1000000000L / f);
        this.rep = rep;
    }

    // ------------------------------------------------------------ 对外接口

    public long frames() {
        return frameCount;
    }

    public boolean alive() {
        Thread t = renderThread;
        return t != null && t.isAlive();
    }

    /** 屏幕镜像是否真的在往 SurfaceTexture 送帧（0 = 上游就没画面） */
    public long incoming() {
        return arriveCount;
    }

    /**
     * 上游是否已被判定「完全没有画面」。
     *
     * <p>判据是 {@link SurfaceTexture#getTimestamp()}：它表示「最近一次成功 updateTexImage
     * 的那块缓冲被生产出来的时间」，<b>没有帧时恒为 0</b>。onFrameAvailable 回调次数不算数
     * （回调可能重复、也可能只是排队信号），只有时间戳变化才是真的新帧。
     */
    public boolean upstreamSilent() {
        return upstreamSilent;
    }

    /** 一行统计，用于引擎日志与失败文案 */
    public String stats() {
        String s = "真新帧=" + arriveCount + " 回调=" + cbCount + " update=" + updCalls
                + " 送编码器=" + frameCount + " 异常=" + errCount + " gl=" + glErrCount;
        if (upstreamSilent && arriveCount == 0) s += "（getTimestamp 一直 0：上游无帧）";
        if (lastError != null && lastError.length() > 0) s += " 最后错误：" + lastError;
        return s;
    }

    /**
     * 启动渲染线程并等它把 EGL + SurfaceTexture 建好再返回，
     * 这样调用方拿到 inputSurface 之后才能交给 VirtualDisplay。
     */
    public void start(Surface encoderSurfaceIn) throws Exception {
        if (encoderSurfaceIn == null || !encoderSurfaceIn.isValid()) {
            throw new IOException("编码器输入面无效，无法建立区域渲染");
        }
        encoderSurface = encoderSurfaceIn;
        running = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { renderLoop(); }
        }, "capio-crop-render");
        renderThread = t;
        t.start();

        boolean done;
        try {
            done = ready.await(4000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
            throw new IOException("等待裁剪渲染线程初始化被中断");
        }
        if (!done) {
            running = false;
            throw new IOException("裁剪渲染线程 4 秒内没有初始化完成（EGL 卡住）");
        }
        if (initError != null) {
            throw new IOException("裁剪渲染初始化失败：" + describe(initError), initError);
        }
        Surface in = inputSurface;
        if (in == null || !in.isValid()) {
            throw new IOException("裁剪渲染没有产出输入面");
        }
    }

    public void stop() {
        running = false;
        synchronized (lock) { lock.notifyAll(); }
        Thread t = renderThread;
        if (t != null) {
            try { t.join(1500); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (t.isAlive()) Log.w(TAG, "crop render thread still alive after join");
            renderThread = null;
        }
        // 正常情况下渲染线程已经在 finally 里释放过；这里只兜底，重复释放是安全的
        Surface s = inputSurface;
        inputSurface = null;
        try { if (s != null) s.release(); } catch (Throwable ignore) { }
        SurfaceTexture st = surfaceTexture;
        surfaceTexture = null;
        try { if (st != null) st.release(); } catch (Throwable ignore) { }
    }

    public Surface getInputSurface() {
        return inputSurface;
    }

    // --------------------------------------------------------- 渲染线程主体

    private void renderLoop() {
        try {
            initAll();          // 全部 EGL/GL 初始化都在本线程
        } catch (Throwable t) {
            initError = t;
            lastError = "初始化失败：" + describe(t);
            note("crop 初始化失败：" + describe(t));
            Log.e(TAG, "crop init failed", t);
            releaseAll();
            ready.countDown();
            return;
        }
        ready.countDown();
        note("crop 渲染线程就绪 buf=" + bufW + "x" + bufH + " out=" + outW + "x" + outH
                + " crop=" + round(cx) + "," + round(cy) + "," + round(cw) + "," + round(ch)
                + " prog=" + program + " tex=" + texId);

        long lastBeat = 0;
        int beats = 0;
        long lastSwapAt = 0;
        long beatArrive = 0;
        long beatUpd = 0;
        int waitMs = (int) Math.max(4, Math.min(20, intervalMs));
        try {
            while (running) {
                synchronized (lock) {
                    try { lock.wait(waitMs); } catch (InterruptedException e) { break; }
                }
                if (!running) break;

                // 不依赖 onFrameAvailable 回调（裸线程没有 Looper 时它可能根本不回调），
                // 每轮主动 updateTexImage；没有新缓冲时它立刻返回，不会抛异常。
                boolean fresh = false;
                long ts = 0;
                try {
                    // 前后各读一次时间戳：getTimestamp()==0 就是「没有任何帧」的铁证
                    long tsBefore = surfaceTexture.getTimestamp();
                    surfaceTexture.updateTexImage();
                    updCalls++;
                    ts = surfaceTexture.getTimestamp();
                    if (updCalls <= 8) {
                        note("crop updateTexImage #" + updCalls + " ts前=" + tsBefore
                                + " ts后=" + ts);
                    }
                    if (firstUpdMs < 0) firstUpdMs = SystemClock.elapsedRealtime();
                    // ts==0 表示「上游从来没送过帧」，不能算作新帧（v9.76 的「来帧」就是这么误判的）
                    if (ts != 0 && ts != lastSeenTs) {
                        lastSeenTs = ts;
                        arriveCount++;
                        fresh = true;
                        // transform 每帧都刷：首帧可能读在「还没来帧」的时刻（ts=0），
                        // 那时拿到的是单位矩阵，不能用它锁死后面的采样
                        float[] m = new float[16];
                        surfaceTexture.getTransformMatrix(m);
                        System.arraycopy(m, 0, txMatrix, 0, 16);
                        txReady = true;
                        if (!transformLogged) {
                            transformLogged = true;
                            note("crop 首帧 transform16=[" + join(m) + "] ts=" + ts
                                    + "（buf=" + bufW + "x" + bufH + "）");
                        }
                    }
                    // 1.5 秒还一个真帧都没有：直接判定上游无帧，别等录完再发现是黑片
                    if (arriveCount == 0 && !upstreamSilent
                            && SystemClock.elapsedRealtime() - firstUpdMs > 1500) {
                        upstreamSilent = true;
                        note("crop 上游无帧：updateTexImage 已调用 " + updCalls
                                + " 次，getTimestamp() 一直是 0（回调=" + cbCount
                                + "）→ 屏幕镜像没往这块 SurfaceTexture 送有效缓冲");
                    }
                } catch (Throwable t) {
                    errCount++;
                    lastError = "updateTexImage 失败：" + describe(t);
                    if (errCount <= 3 || errCount % 120 == 0) {
                        note("crop " + lastError + " #" + errCount);
                        Log.w(TAG, "updateTexImage failed", t);
                    }
                    fresh = false;
                }

                // 新帧到了、且够一个目标帧间隔就画；画面长时间没变化时补一帧，
                // 免得编码器一直拿不到输入（有些机型静态画面下镜像不出新帧）
                long wall = SystemClock.elapsedRealtime();
                long since = wall - lastSwapAt;
                boolean due = since >= intervalMs;
                boolean keepAlive = since >= 150;
                boolean drew = false;

                if ((fresh && due) || keepAlive) {
                    try {
                        draw();
                        drew = true;
                        lastSwapAt = SystemClock.elapsedRealtime();
                        frameCount++;
                        if (!firstFrameLogged) {
                            firstFrameLogged = true;
                            note("crop 首帧已送进编码器 pts=" + lastPtsNs + "ns 耗时="
                                    + (SystemClock.elapsedRealtime() - startWall) + "ms");
                        }
                    } catch (Throwable t) {
                        errCount++;
                        lastError = describe(t);
                        if (errCount <= 3 || errCount % 120 == 0) {
                            note("crop 渲染失败 #" + errCount + "：" + lastError);
                            Log.w(TAG, "crop draw failed", t);
                        }
                    }
                }

                // 心跳放在 continue 之前：没画出帧的时候也要能看见卡在哪
                // v9.77：心跳固定 500ms 一次（前 60 次），并且带「本 500ms 真新帧」计数
                long t2 = SystemClock.elapsedRealtime();
                long beatEvery = 500;
                if (beats < 60 && t2 - lastBeat >= beatEvery) {
                    long dArrive = arriveCount - beatArrive;
                    long dUpd = updCalls - beatUpd;
                    beatArrive = arriveCount;
                    beatUpd = updCalls;
                    lastBeat = t2;
                    beats++;
                    note("crop 心跳 " + (t2 - startWall) + "ms 真新帧+" + dArrive + "/" + dUpd
                            + "次update 累计" + stats()
                            + " pts=" + (lastPtsNs / 1000000) + "ms"
                            + (dArrive == 0 ? "（本次无真新帧）" : "")
                            + (upstreamSilent && arriveCount == 0 ? " ← 上游无帧" : "")
                            + (drew ? "" : "（本轮未绘制）"));
                }
            }
        } finally {
            note("crop 渲染线程退出 总计 " + stats());
            releaseAll();
        }
    }

    /**
     * 画一帧并送进编码器。
     *
     * <p><b>时间轴（v9.76 修复）</b>：PTS 一律用「墙钟经过时间」按目标帧间隔量化，
     * 不再用 SurfaceTexture 的时间戳。<br>
     * 原因有两个：
     * <ol>
     *   <li>原来的基准 <code>firstTsNs</code> 可能被「补帧」路径写成 0（没有任何新帧时
     *       走 keepAlive 分支，传进来的 ts 是 0），首帧基准一错，后面每帧的 PTS 就整体
     *       偏移/跳变，成片时长会从几秒变成几十秒。</li>
     *   <li><code>eglPresentationTimeANDROID</code> 只在部分驱动上真的被编码器采用；
     *       但按墙钟算出来的 PTS 无论编码器采不采用都对——采用了就照它写盘，
     *       没采用则编码器自己按真实时间打时间戳，两者都等于真实经过时间。</li>
     * </ol>
     * 量化到 1/fps 是为了让引擎的 CFR 补帧逻辑正好落在槽位上。
     */
    private void draw() {
        long nowNs = SystemClock.elapsedRealtimeNanos();
        if (baseWallNs < 0) baseWallNs = nowNs;
        long slot = (nowNs - baseWallNs) / intervalNs;
        long pts = slot * intervalNs;
        // 严格递增：同一槽位内补画多帧时顺延一个间隔，避免编码器丢帧或时间轴倒流
        if (pts <= lastPtsNs) pts = lastPtsNs + intervalNs;
        lastPtsNs = pts;
        frameNo++;
        if (ptsLogged < 5) {
            ptsLogged++;
            note("crop pts #" + frameNo + "=" + pts + "ns（" + (pts / 1000000) + "ms）"
                    + " 墙钟=" + ((nowNs - baseWallNs) / 1000000) + "ms"
                    + " 帧间隔=" + (intervalNs / 1000) + "us");
        }

        GLES20.glViewport(0, 0, outW, outH);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(program);

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
        GLES20.glUniform1i(uTex, 0);
        GLES20.glUniform4f(uCrop, cx, cy, cw, ch);
        if (uTx >= 0 && txReady) {
            GLES20.glUniformMatrix4fv(uTx, 1, false, txMatrix, 0);
        } else if (!uTxWarned) {
            uTxWarned = true;
            note("crop 着色器里没有 uTx（loc=" + uTx + " txReady=" + txReady + "），"
                    + "纹理不做变换，画面可能错位");
        }

        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, vertexBuf);
        GLES20.glEnableVertexAttribArray(aTex);
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, texBuf);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aTex);

        int ge = GLES20.glGetError();
        if (ge != 0) {
            glErrCount++;
            if (glErrCount <= 3) {
                note("crop GL 错误 0x" + Integer.toHexString(ge)
                        + "（prog=" + program + " pos=" + aPos + " tex=" + aTex
                        + " uTex=" + uTex + " uCrop=" + uCrop + " uTx=" + uTx + "）");
            }
        }

        // 时间戳交给编码器，保证音画同步；扩展不可用不算致命，只记一次日志
        boolean ptOk = EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, pts);
        if (ptCallLogged < 3) {
            ptCallLogged++;
            note("crop eglPresentationTimeANDROID(" + pts + ")=" + ptOk
                    + (ptOk ? "" : " eglErr=" + hexEg()));
        }
        if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
            throw new RuntimeException("eglSwapBuffers 失败 eglErr=" + hexEg()
                    + "（编码器输入面可能不接受当前 EGL 配置）");
        }
    }

    // --------------------------------------------------------------- 初始化

    private void initAll() throws Exception {
        startWall = SystemClock.elapsedRealtime();
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
            throw new RuntimeException("eglGetDisplay 失败");
        }
        int[] ver = new int[2];
        if (!EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)) {
            throw new RuntimeException("eglInitialize 失败 eglErr=" + hexEg());
        }
        note("crop EGL " + ver[0] + "." + ver[1]);

        EGLConfig config = chooseConfig(true);
        boolean recordable = config != null;
        if (config == null) {
            note("crop 没有 RECORDABLE 配置，退回普通 8-8-8-8 配置");
            config = chooseConfig(false);
        }
        if (config == null) throw new RuntimeException("eglChooseConfig 找不到可用配置");

        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        if (eglContext == null || eglContext == EGL14.EGL_NO_CONTEXT) {
            throw new RuntimeException("eglCreateContext 失败 eglErr=" + hexEg());
        }
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config,
                encoderSurface, new int[]{EGL14.EGL_NONE}, 0);
        if (eglSurface == null || eglSurface == EGL14.EGL_NO_SURFACE) {
            throw new RuntimeException("eglCreateWindowSurface(编码器面) 失败 eglErr=" + hexEg());
        }
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            throw new RuntimeException("eglMakeCurrent 失败 eglErr=" + hexEg());
        }
        note("crop EGL 配置 " + (recordable ? "RECORDABLE" : "普通") + "，makeCurrent ok");

        program = buildProgram();
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        aTex = GLES20.glGetAttribLocation(program, "aTex");
        uTex = GLES20.glGetUniformLocation(program, "uTex");
        uCrop = GLES20.glGetUniformLocation(program, "uCrop");
        uTx = GLES20.glGetUniformLocation(program, "uTx");
        if (aPos < 0 || aTex < 0 || uTex < 0 || uCrop < 0) {
            throw new RuntimeException("着色器变量没找到 pos=" + aPos + " tex=" + aTex
                    + " uTex=" + uTex + " uCrop=" + uCrop + " uTx=" + uTx);
        }
        note("crop 着色器 ok aPos=" + aPos + " aTex=" + aTex + " uTex=" + uTex
                + " uCrop=" + uCrop + " uTx=" + uTx + "（uTex=samplerExternalOES）");
        vertexBuf = floats(new float[]{-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f});
        texBuf = floats(new float[]{0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f});   // 上下翻转

        texId = createExternalTexture();
        if (texId == 0) throw new RuntimeException("glGenTextures 没拿到纹理 id");
        clearGlErrors();

        surfaceTexture = new SurfaceTexture(texId);
        // 缓冲区尺寸跟着 VirtualDisplay 的整屏尺寸走（不是裁剪后的尺寸）
        surfaceTexture.setDefaultBufferSize(bufW, bufH);
        note("crop SurfaceTexture setDefaultBufferSize=" + bufW + "x" + bufH
                + "（镜像整屏，编码器输出面=" + outW + "x" + outH + "）");
        surfaceTexture.setOnFrameAvailableListener(new SurfaceTexture.OnFrameAvailableListener() {
            @Override public void onFrameAvailable(SurfaceTexture st) {
                cbCount++;
                framePending = true;
                synchronized (lock) { lock.notifyAll(); }
            }
        });
        inputSurface = new Surface(surfaceTexture);
        if (!inputSurface.isValid()) throw new RuntimeException("SurfaceTexture 的 Surface 无效");
    }

    private EGLConfig chooseConfig(boolean recordable) {
        int[] attr = recordable
                ? new int[]{
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL_RECORDABLE_ANDROID, 1,
                    EGL14.EGL_NONE}
                : new int[]{
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_NONE};
        EGLConfig[] configs = new EGLConfig[1];
        int[] num = new int[1];
        if (!EGL14.eglChooseConfig(eglDisplay, attr, 0, configs, 0, 1, num, 0) || num[0] < 1) {
            return null;
        }
        return configs[0];
    }

    private void releaseAll() {
        try {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            }
        } catch (Throwable ignore) { }
        try {
            if (eglSurface != null && eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface);
            }
        } catch (Throwable ignore) { }
        try {
            if (eglContext != null && eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext);
            }
        } catch (Throwable ignore) { }
        try {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(eglDisplay);
        } catch (Throwable ignore) { }
        try { EGL14.eglReleaseThread(); } catch (Throwable ignore) { }
        eglDisplay = EGL14.EGL_NO_DISPLAY;
        eglContext = EGL14.EGL_NO_CONTEXT;
        eglSurface = EGL14.EGL_NO_SURFACE;

        SurfaceTexture st = surfaceTexture;
        surfaceTexture = null;
        try { if (st != null) st.release(); } catch (Throwable ignore) { }
        Surface s = inputSurface;
        inputSurface = null;
        try { if (s != null) s.release(); } catch (Throwable ignore) { }
    }

    // ------------------------------------------------------------ 工具方法

    private void note(String s) {
        if (rep != null) {
            try { rep.note(s); } catch (Throwable ignore) { }
        }
        Log.i(TAG, s);
    }

    private static String hexEg() {
        return "0x" + Integer.toHexString(EGL14.eglGetError());
    }

    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m == null ? "" : "：" + m);
    }

    private static String round(float f) {
        return String.valueOf(Math.round(f * 1000f) / 1000f);
    }

    /** 把 16 个矩阵值拼成一行，方便从 diag 里一眼看出 transform 到底是什么 */
    private static String join(float[] m) {
        StringBuilder sb = new StringBuilder(96);
        for (int i = 0; i < m.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(round(m[i]));
        }
        return sb.toString();
    }

    private void clearGlErrors() {
        for (int i = 0; i < 16 && GLES20.glGetError() != 0; i++) { }
    }

    private static FloatBuffer floats(float[] arr) {
        FloatBuffer b = ByteBuffer.allocateDirect(arr.length * FLOAT_SIZE)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(arr).position(0);
        return b;
    }

    private static int createExternalTexture() {
        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, t[0]);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        return t[0];
    }

    private static int buildProgram() throws Exception {
        int v = compile(GLES20.GL_VERTEX_SHADER, VS);
        int f = compile(GLES20.GL_FRAGMENT_SHADER, FS);
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES20.glGetProgramInfoLog(p);
            throw new RuntimeException("着色器链接失败：" + log);
        }
        GLES20.glDeleteShader(v);
        GLES20.glDeleteShader(f);
        return p;
    }

    private static int compile(int type, String src) throws Exception {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES20.glGetShaderInfoLog(s);
            GLES20.glDeleteShader(s);
            throw new RuntimeException("着色器编译失败：" + log);
        }
        return s;
    }
}
