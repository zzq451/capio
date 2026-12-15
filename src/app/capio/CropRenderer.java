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
 * 区域录制渲染层（v9.78 重写）。
 *
 * <p>数据流：VirtualDisplay（整屏 bufW×bufH）→ SurfaceTexture（OES 纹理）
 * → [pass1] 着色器裁剪 + uTx → FBO（RGBA8888 纹理，尺寸 = 编码器输入 outW×outH）
 * → [pass2] 普通 2D 纹理贴满 → 编码器输入面（EGL window surface）→ eglSwapBuffers。
 *
 * <p>为什么拆成两段：OES 外部纹理直接画到 MediaCodec 输入面时，如果驱动/配置
 * 有兼容问题，编码器收到的就是黑帧且没有任何报错。先落到自己的 FBO 里，
 * 就可以用 glReadPixels 直接读出「纹理采样到底有没有画面」，把问题一分为二：
 * FBO 探针有画面而成片黑 → 问题在编码器面/交换；FBO 探针也是黑 → 问题在
 * OES 采样或裁剪坐标。同时 pass2 给编码器的是最普通的 sampler2D 纹理。
 *
 * <p>关键约定：
 * <ul>
 *   <li>所有 EGL / GL / SurfaceTexture 操作都在渲染线程内完成；</li>
 *   <li>EGL 配置必须是 EGL_RECORDABLE_ANDROID + RGBA8888 + ES2，找不到直接报错，
 *       不再退回不兼容配置；</li>
 *   <li><b>在收到第一帧真实画面之前，绝不往编码器送帧</b>。
 *       旧版本 lastSwapAt 初值为 0，第一轮循环就满足 keepAlive 开始画黑帧，
 *       成片第一帧（PTS=0 的 I 帧）永远是纯黑，首帧亮度自检因此恒为 0；</li>
 *   <li>同样在拿到第一帧之前，uTx 还是零矩阵（GLSL mat4 uniform 默认全 0），
 *       采样坐标恒为 (0,0)，所以也不能先画；</li>
 *   <li>uCrop 为屏幕比例坐标（y 从顶部向下）；着色器里换到 GL 的 y 向上空间再乘 uTx。</li>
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
     * pass1：采样 SurfaceTexture 的 OES 纹理，按 uCrop 裁出区域，渲染进 FBO。
     * aTex 是 GL 约定（y 向上），uCrop 是屏幕约定（y 向下），这里换算：
     * v 方向 [1-y-h, 1-y]。最后乘 uTx（SurfaceTexture 的变换矩阵）。
     */
    private static final String FS_OES =
            "#extension GL_OES_EGL_image_external : require\n"
          + "precision mediump float;\n"
          + "varying vec2 vTex;\n"
          + "uniform samplerExternalOES uTex;\n"
          + "uniform vec4 uCrop;\n"     // x, y(顶部向下), w, h（0..1）
          + "uniform mat4 uTx;\n"
          + "void main() {\n"
          + "  vec2 uv = vec2(uCrop.x + vTex.x * uCrop.z,\n"
          + "                 (1.0 - uCrop.y - uCrop.w) + vTex.y * uCrop.w);\n"
          + "  gl_FragColor = texture2D(uTex, (uTx * vec4(uv, 0.0, 1.0)).xy);\n"
          + "}\n";

    /** pass2：把 FBO 里的普通 RGBA 纹理原样贴到编码器输入面 */
    private static final String FS_BLIT =
            "precision mediump float;\n"
          + "varying vec2 vTex;\n"
          + "uniform sampler2D uTex;\n"
          + "void main() {\n"
          + "  gl_FragColor = texture2D(uTex, vTex);\n"
          + "}\n";

    /** 编码器输入面的尺寸（偶数） */
    private final int outW, outH;
    /** SurfaceTexture 的缓冲区尺寸 = VirtualDisplay 的整屏尺寸 */
    private final int bufW, bufH;
    /** 裁剪区域，屏幕比例坐标：x/y 从左上角算，y 向下 */
    private final float cx, cy, cw, ch;
    private final long intervalMs;
    /** 目标帧间隔（纳秒）：PTS 按它量化，保证 CFR 对齐（v9.76 的时间轴逻辑保持不变） */
    private final long intervalNs;
    private final int fps;
    private final Reporter rep;

    private final Object lock = new Object();
    private final CountDownLatch ready = new CountDownLatch(1);

    private Surface encoderSurface;
    private volatile Surface inputSurface;
    /** 只在渲染线程访问 */
    private SurfaceTexture surfaceTexture;
    private Thread renderThread;

    private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;

    private int programOes, programBlit;
    private int aPosOes, aTexOes, uTexOes, uCropOes, uTxOes;
    private int aPosBlit, aTexBlit, uTexBlit;
    /** OES 外部纹理（SurfaceTexture 的消费目标） */
    private int texId;
    /** 中间 FBO 的颜色纹理与 FBO */
    private int offTexId, fboId;
    private final float[] txMatrix = new float[16];
    private boolean txReady;
    private FloatBuffer vertexBuf, texBuf;
    private long startWall;
    private long lastPtsNs;
    /** 时间戳基准（第一帧绘制时的墙钟纳秒）：PTS 按墙钟量化 */
    private long baseWallNs = -1;
    private int frameNo;
    private int ptsLogged;
    private int ptCallLogged;
    private boolean firstSwapLogged;
    private boolean transformLogged;
    private boolean probeLogged;
    private boolean defaultProbeLogged;

    private volatile boolean running;
    private volatile Throwable initError;
    /** 渲染线程内部：是否已经拿到过至少一帧真实画面（拿到前绝不送编码器） */
    private boolean hasFrame;

    // 统计：渲染线程写、其他线程读，一律 volatile
    private volatile long cbCount;      // onFrameAvailable 回调次数（仅作诊断）
    private volatile long arriveCount;  // 真新帧次数（timestamp 变化且非 0）
    private volatile long updCalls;     // updateTexImage 调用次数
    private volatile long drawCalls;    // draw() 次数
    private volatile long swapOk;       // eglSwapBuffers 成功次数（=真正送进编码器的帧）
    private volatile long swapFail;     // eglSwapBuffers 失败次数
    private volatile long errCount;     // 渲染异常次数
    private volatile long glErrCount;   // GL 错误码次数
    private volatile String lastError = "";
    private volatile String probeSummary = "";
    private volatile boolean upstreamSilent;
    private long firstUpdMs = -1;
    private long lastSeenTs = Long.MIN_VALUE;

    public CropRenderer(float x, float y, float w, float h,
                        int outW, int outH, int bufW, int bufH, int fps, Reporter rep) {
        float lx = clamp01(x);
        float ly = clamp01(y);
        float lw = Math.max(0.0001f, Math.min(1f, w));
        float lh = Math.max(0.0001f, Math.min(1f, h));
        if (lx + lw > 1f) lx = 1f - lw;
        if (ly + lh > 1f) ly = 1f - lh;
        if (lx < 0f) lx = 0f;
        if (ly < 0f) ly = 0f;
        this.cx = lx; this.cy = ly; this.cw = lw; this.ch = lh;
        this.outW = Math.max(2, outW & ~1);
        this.outH = Math.max(2, outH & ~1);
        this.bufW = Math.max(2, bufW & ~1);
        this.bufH = Math.max(2, bufH & ~1);
        int f = (fps < 5 || fps > 120) ? 30 : fps;
        this.fps = f;
        this.intervalMs = Math.max(4, 1000 / f - 1);
        this.intervalNs = Math.max(1000000L, 1000000000L / f);
        this.rep = rep;
        for (int i = 0; i < 16; i++) txMatrix[i] = (i % 5 == 0) ? 1f : 0f;
    }

    // ------------------------------------------------------------ 对外接口

    /** 真正 swap 进编码器的帧数 */
    public long frames() {
        return swapOk;
    }

    public boolean alive() {
        Thread t = renderThread;
        return t != null && t.isAlive();
    }

    /** 上游真正送来过的画面帧数（0 = 上游没画面） */
    public long incoming() {
        return arriveCount;
    }

    public boolean upstreamSilent() {
        return upstreamSilent;
    }

    /** 交给 EGL window surface 的编码器输入面（用来核对与 VirtualDisplay 链路一致） */
    public Surface getEncoderSurface() {
        return encoderSurface;
    }

    /** 一行统计，用于引擎日志与失败文案 */
    public String stats() {
        String s = "真新帧=" + arriveCount + " 回调=" + cbCount + " update=" + updCalls
                + " draw=" + drawCalls + " swap成功=" + swapOk + " swap失败=" + swapFail
                + " 异常=" + errCount + " gl=" + glErrCount;
        if (upstreamSilent && arriveCount == 0) s += "（getTimestamp 恒 0：上游无帧）";
        if (probeSummary != null && probeSummary.length() > 0) s += " " + probeSummary;
        if (lastError != null && lastError.length() > 0) s += " 最后错误：" + lastError;
        return s;
    }

    /**
     * 启动渲染线程并等它把 EGL + 着色器 + FBO + SurfaceTexture 建好再返回，
     * 调用方拿到 inputSurface 之后才能交给 VirtualDisplay。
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
            initAll();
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
                + " fps=" + fps + " progOes=" + programOes + " progBlit=" + programBlit
                + " tex=" + texId + " fbo=" + fboId + " offTex=" + offTexId);

        long lastBeat = 0;
        long lastSwapAt = 0;
        long beatArrive = 0, beatUpd = 0, beatDraw = 0, beatSwap = 0;
        int waitMs = (int) Math.max(4, Math.min(20, intervalMs));
        try {
            while (running) {
                synchronized (lock) {
                    try { lock.wait(waitMs); } catch (InterruptedException e) { break; }
                }
                if (!running) break;

                // --- 1) 取帧：不依赖 onFrameAvailable 回调，轮询 updateTexImage ---
                boolean fresh = false;
                try {
                    long tsBefore = surfaceTexture.getTimestamp();
                    surfaceTexture.updateTexImage();
                    updCalls++;
                    long ts = surfaceTexture.getTimestamp();
                    if (firstUpdMs < 0) firstUpdMs = SystemClock.elapsedRealtime();
                    if (updCalls <= 8) {
                        note("crop updateTexImage #" + updCalls + " ts前=" + tsBefore
                                + " ts后=" + ts);
                    }
                    // ts==0 表示上游从未送过帧；只有时间戳变化才是真新帧
                    if (ts != 0 && ts != lastSeenTs) {
                        lastSeenTs = ts;
                        arriveCount++;
                        fresh = true;
                        float[] m = new float[16];
                        surfaceTexture.getTransformMatrix(m);
                        System.arraycopy(m, 0, txMatrix, 0, 16);
                        txReady = true;
                        if (!hasFrame) {
                            hasFrame = true;
                            note("crop 首个真帧到达 ts=" + ts + " 等待="
                                    + (SystemClock.elapsedRealtime() - startWall) + "ms");
                        }
                        if (!transformLogged) {
                            transformLogged = true;
                            note("crop 首帧 transform16=[" + join(m) + "] ts=" + ts
                                    + "（buf=" + bufW + "x" + bufH + "）");
                        }
                    }
                    // 1.5 秒一个真帧都没有：明确判定上游无帧
                    if (arriveCount == 0 && !upstreamSilent && firstUpdMs > 0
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

                // --- 2) 没有真实画面之前，绝不往编码器送帧（避免成片首帧是黑帧） ---
                if (hasFrame && txReady) {
                    long wall = SystemClock.elapsedRealtime();
                    long since = wall - lastSwapAt;
                    boolean due = since >= intervalMs;
                    boolean keepAlive = since >= 150;
                    if ((fresh && due) || keepAlive) {
                        try {
                            draw();
                            lastSwapAt = SystemClock.elapsedRealtime();
                            if (!firstSwapLogged) {
                                firstSwapLogged = true;
                                note("crop 首个有效帧已送进编码器 pts=" + lastPtsNs + "ns 首次等待="
                                        + (lastSwapAt - startWall) + "ms 相对录制起点="
                                        + (lastSwapAt - startWall) + "ms");
                            }
                        } catch (Throwable t) {
                            errCount++;
                            lastError = "draw 失败：" + describe(t);
                            if (errCount <= 3 || errCount % 120 == 0) {
                                note("crop 渲染失败 #" + errCount + "：" + lastError);
                                Log.w(TAG, "crop draw failed", t);
                            }
                        }
                    }
                }

                // --- 3) 心跳：每 500ms 一次，带上本秒增量与累计计数 ---
                long t2 = SystemClock.elapsedRealtime();
                if (t2 - lastBeat >= 500) {
                    long dA = arriveCount - beatArrive;
                    long dU = updCalls - beatUpd;
                    long dD = drawCalls - beatDraw;
                    long dS = swapOk - beatSwap;
                    beatArrive = arriveCount;
                    beatUpd = updCalls;
                    beatDraw = drawCalls;
                    beatSwap = swapOk;
                    lastBeat = t2;
                    note("crop 心跳 " + (t2 - startWall) + "ms 真新帧+" + dA
                            + "/update+" + dU + "/draw+" + dD + "/swap+" + dS
                            + " 累计[" + stats() + "]"
                            + " pts=" + (lastPtsNs / 1000000) + "ms"
                            + (!hasFrame ? "（等首个真帧，未送编码器）" : "")
                            + (dA == 0 ? "（本次无真新帧）" : "")
                            + (upstreamSilent && arriveCount == 0 ? " ← 上游无帧" : ""));
                }
            }
        } finally {
            note("crop 渲染线程退出 总计 " + stats());
            releaseAll();
        }
    }

    /**
     * 画一帧并送进编码器：pass1 OES→FBO（裁剪），pass2 FBO→编码器输入面，然后 swap。
     *
     * <p>PTS 逻辑沿用 v9.76：墙钟经过时间按目标帧间隔量化，严格递增。
     * 每一步都检查返回值并打印明确错误，不再出现「看起来成功其实黑屏」。
     */
    private void draw() {
        if (!txReady) throw new RuntimeException("纹理变换矩阵尚未就绪（不应绘制）");
        long nowNs = SystemClock.elapsedRealtimeNanos();
        if (baseWallNs < 0) baseWallNs = nowNs;
        long slot = (nowNs - baseWallNs) / intervalNs;
        long pts = slot * intervalNs;
        if (pts <= lastPtsNs) pts = lastPtsNs + intervalNs;
        lastPtsNs = pts;
        frameNo++;
        if (ptsLogged < 5) {
            ptsLogged++;
            note("crop pts #" + frameNo + "=" + pts + "ns（" + (pts / 1000000) + "ms）"
                    + " 墙钟=" + ((nowNs - baseWallNs) / 1000000) + "ms"
                    + " 帧间隔=" + (intervalNs / 1000) + "us");
        }
        drainGlErrors();
        drawCalls++;

        // ---- pass1：OES 裁剪 → FBO ----
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId);
        GLES20.glViewport(0, 0, outW, outH);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(programOes);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
        GLES20.glUniform1i(uTexOes, 0);
        GLES20.glUniform4f(uCropOes, cx, cy, cw, ch);
        GLES20.glUniformMatrix4fv(uTxOes, 1, false, txMatrix, 0);
        drawQuad(aPosOes, aTexOes);
        checkGl("pass1(OES→FBO)");

        // FBO 探针：首帧 + 之后每 240 帧看一次，直接确认 OES 采样有没有画面
        if (!probeLogged || drawCalls % 240 == 0) {
            probeFbo();
        }

        // ---- pass2：FBO 纹理 → 编码器输入面 ----
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, outW, outH);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(programBlit);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, offTexId);
        GLES20.glUniform1i(uTexBlit, 0);
        drawQuad(aPosBlit, aTexBlit);
        checkGl("pass2(FBO→编码器面)");

        // 默认帧缓冲（编码器面）读回一次，确认画上去了
        if (!defaultProbeLogged) {
            defaultProbeLogged = true;
            probeDefault();
        }

        // ---- 提交给编码器 ----
        boolean ptOk = EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, pts);
        if (!ptOk) {
            if (ptCallLogged < 5) {
                ptCallLogged++;
                note("crop eglPresentationTimeANDROID(" + pts + ") 失败 eglErr=" + hexEg());
            }
        } else if (ptCallLogged < 3) {
            ptCallLogged++;
            note("crop eglPresentationTimeANDROID(" + pts + ")=true");
        }
        if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
            int err = EGL14.eglGetError();
            swapFail++;
            throw new RuntimeException("eglSwapBuffers 失败 eglErr=0x"
                    + Integer.toHexString(err) + "（编码器输入面可能不接受当前 EGL 配置）");
        }
        swapOk++;
    }

    /** 画全屏四边形：顶点 (-1..1)，纹理 (0..1, y 向上) */
    private void drawQuad(int posLoc, int texLoc) {
        GLES20.glEnableVertexAttribArray(posLoc);
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuf);
        GLES20.glEnableVertexAttribArray(texLoc);
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, texBuf);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(posLoc);
        GLES20.glDisableVertexAttribArray(texLoc);
    }

    /** 检查并清空 GL 错误队列；有错误立刻带阶段名写日志 */
    private void checkGl(String stage) {
        int e = GLES20.glGetError();
        if (e == 0) return;
        int n = 0;
        while (e != 0 && n < 8) {
            glErrCount++;
            lastError = "GL " + stage + " err=0x" + Integer.toHexString(e);
            if (glErrCount <= 5 || glErrCount % 120 == 0) {
                note("crop " + lastError + "（" + stage + " #" + glErrCount + "）");
            }
            e = GLES20.glGetError();
            n++;
        }
    }

    /** 把 FBO 当前内容按 4×4 网格读回，算亮度，判断纹理采样是不是空的 */
    private void probeFbo() {
        int[] grid = new int[16];
        int avg = readGrid(grid, "FBO");
        if (avg < 0) return;
        StringBuilder sb = new StringBuilder(96);
        for (int i = 0; i < grid.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(grid[i]);
            if (i % 4 == 3 && i != grid.length - 1) sb.append('/');
        }
        probeSummary = "FBO探针(4x4)=" + sb + " 平均=" + avg;
        if (!probeLogged) {
            probeLogged = true;
            note("crop GL 探针 pass1 OES→FBO 亮度(4x4)=" + sb + " 平均=" + avg
                    + (avg <= 1 ? " ← 纹理采样全黑（OES 采样/裁剪坐标问题）" : ""));
        } else if (avg <= 1) {
            note("crop GL 探针 pass1 全黑 平均=" + avg + " ← 纹理采样突然变黑");
        }
        drainGlErrors();
    }

    /** 读一次默认帧缓冲（编码器面，swap 之前），只做诊断 */
    private void probeDefault() {
        int[] grid = new int[16];
        int avg = readGrid(grid, "默认帧缓冲");
        if (avg < 0) {
            note("crop GL 探针 pass2 编码器面读回失败（不影响输出，仅诊断）");
        } else {
            note("crop GL 探针 pass2 编码器面 亮度(4x4) 平均=" + avg
                    + (avg <= 1 ? " ← 编码器面读回全黑" : ""));
        }
        drainGlErrors();
    }

    /**
     * 从当前绑定的帧缓冲读取 4×4 个采样点，返回平均亮度（-1 = 读取失败）。
     * 读的是当前 framebuffer，所以 pass1 之后读 FBO，pass2 之后读默认帧缓冲。
     */
    private int readGrid(int[] grid, String tag) {
        ByteBuffer px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
        long sum = 0;
        for (int gy = 0; gy < 4; gy++) {
            for (int gx = 0; gx < 4; gx++) {
                int x = (int) ((gx + 0.5f) * outW / 4f);
                int y = (int) ((gy + 0.5f) * outH / 4f);
                if (x >= outW) x = outW - 1;
                if (y >= outH) y = outH - 1;
                px.clear();
                GLES20.glReadPixels(x, y, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px);
                int e = GLES20.glGetError();
                if (e != 0) {
                    Log.w(TAG, "glReadPixels(" + tag + ") err=0x" + Integer.toHexString(e));
                    return -1;
                }
                int r = px.get(0) & 0xFF;
                int g = px.get(1) & 0xFF;
                int b = px.get(2) & 0xFF;
                int lum = (r * 299 + g * 587 + b * 114) / 1000;
                grid[gy * 4 + gx] = lum;
                sum += lum;
            }
        }
        return (int) (sum / 16);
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

        EGLConfig config = chooseConfig();
        if (config == null) {
            throw new RuntimeException("eglChooseConfig 找不到 RECORDABLE + RGBA8888 + ES2 配置，"
                    + "不能往编码器输入面出画面 eglErr=" + hexEg());
        }
        logConfig(config);

        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        if (eglContext == null || eglContext == EGL14.EGL_NO_CONTEXT) {
            throw new RuntimeException("eglCreateContext 失败 eglErr=" + hexEg());
        }
        if (encoderSurface == null || !encoderSurface.isValid()) {
            throw new RuntimeException("编码器输入面在创建 EGL window surface 时已失效");
        }
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config,
                encoderSurface, new int[]{EGL14.EGL_NONE}, 0);
        if (eglSurface == null || eglSurface == EGL14.EGL_NO_SURFACE) {
            throw new RuntimeException("eglCreateWindowSurface(编码器面) 失败 eglErr=" + hexEg());
        }
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            throw new RuntimeException("eglMakeCurrent 失败 eglErr=" + hexEg());
        }
        int[] sw = new int[1];
        int[] sh = new int[1];
        EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_WIDTH, sw, 0);
        EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_HEIGHT, sh, 0);
        note("crop EGL window surface 就绪 " + sw[0] + "x" + sh[0]
                + "（期望编码器尺寸 " + outW + "x" + outH + "）");

        // ---- 着色器 ----
        programOes = buildProgram(FS_OES);
        aPosOes = GLES20.glGetAttribLocation(programOes, "aPos");
        aTexOes = GLES20.glGetAttribLocation(programOes, "aTex");
        uTexOes = GLES20.glGetUniformLocation(programOes, "uTex");
        uCropOes = GLES20.glGetUniformLocation(programOes, "uCrop");
        uTxOes = GLES20.glGetUniformLocation(programOes, "uTx");
        if (aPosOes < 0 || aTexOes < 0 || uTexOes < 0 || uCropOes < 0 || uTxOes < 0) {
            throw new RuntimeException("OES 着色器变量没找到 pos=" + aPosOes + " tex=" + aTexOes
                    + " uTex=" + uTexOes + " uCrop=" + uCropOes + " uTx=" + uTxOes);
        }
        programBlit = buildProgram(FS_BLIT);
        aPosBlit = GLES20.glGetAttribLocation(programBlit, "aPos");
        aTexBlit = GLES20.glGetAttribLocation(programBlit, "aTex");
        uTexBlit = GLES20.glGetUniformLocation(programBlit, "uTex");
        if (aPosBlit < 0 || aTexBlit < 0 || uTexBlit < 0) {
            throw new RuntimeException("blit 着色器变量没找到 pos=" + aPosBlit
                    + " tex=" + aTexBlit + " uTex=" + uTexBlit);
        }
        note("crop 着色器 ok progOes=" + programOes + "（samplerExternalOES）progBlit="
                + programBlit + "（sampler2D）");
        vertexBuf = floats(new float[]{-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f});
        texBuf = floats(new float[]{0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f});   // y 向上

        // ---- 中间 FBO：RGBA8888，尺寸 = 编码器输入尺寸 ----
        createOffscreen();

        // ---- OES 纹理 + SurfaceTexture ----
        texId = createExternalTexture();
        if (texId == 0) throw new RuntimeException("glGenTextures 没拿到 OES 纹理 id");
        drainGlErrors();

        surfaceTexture = new SurfaceTexture(texId);
        surfaceTexture.setDefaultBufferSize(bufW, bufH);
        note("crop SurfaceTexture setDefaultBufferSize=" + bufW + "x" + bufH
                + "（整屏输入），编码器输出 " + outW + "x" + outH
                + "，裁剪比例 " + round(cx) + "," + round(cy) + "," + round(cw) + "," + round(ch));
        surfaceTexture.setOnFrameAvailableListener(new SurfaceTexture.OnFrameAvailableListener() {
            @Override public void onFrameAvailable(SurfaceTexture st) {
                cbCount++;
                synchronized (lock) { lock.notifyAll(); }
            }
        });
        inputSurface = new Surface(surfaceTexture);
        if (!inputSurface.isValid()) throw new RuntimeException("SurfaceTexture 的 Surface 无效");
    }

    private void createOffscreen() throws Exception {
        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        offTexId = t[0];
        if (offTexId == 0) throw new RuntimeException("glGenTextures 没拿到 FBO 纹理 id");
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, offTexId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, outW, outH, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        int ge = GLES20.glGetError();
        if (ge != 0) throw new RuntimeException("FBO 纹理分配失败 " + outW + "x" + outH
                + " err=0x" + Integer.toHexString(ge));
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);

        int[] f = new int[1];
        GLES20.glGenFramebuffers(1, f, 0);
        fboId = f[0];
        if (fboId == 0) throw new RuntimeException("glGenFramebuffers 没拿到 FBO id");
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, offTexId, 0);
        int status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            throw new RuntimeException("FBO 不完整 status=0x" + Integer.toHexString(status));
        }
        note("crop FBO 就绪 " + outW + "x" + outH + " tex=" + offTexId + " fbo=" + fboId);
    }

    private EGLConfig chooseConfig() {
        int[] attr = new int[]{
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE};
        EGLConfig[] configs = new EGLConfig[1];
        int[] num = new int[1];
        if (!EGL14.eglChooseConfig(eglDisplay, attr, 0, configs, 0, 1, num, 0) || num[0] < 1) {
            return null;
        }
        return configs[0];
    }

    private void logConfig(EGLConfig config) {
        String s = "crop EGL 配置";
        try {
            int[] v = new int[1];
            s += " R=" + cfgAttr(config, EGL14.EGL_RED_SIZE, v)
                    + " G=" + cfgAttr(config, EGL14.EGL_GREEN_SIZE, v)
                    + " B=" + cfgAttr(config, EGL14.EGL_BLUE_SIZE, v)
                    + " A=" + cfgAttr(config, EGL14.EGL_ALPHA_SIZE, v)
                    + " RECORDABLE=" + cfgAttr(config, EGL_RECORDABLE_ANDROID, v)
                    + " ES2=" + (cfgAttr(config, EGL14.EGL_RENDERABLE_TYPE, v) & 4);
        } catch (Throwable t) {
            s += "（属性查询失败：" + describe(t) + "）";
        }
        note(s);
    }

    private int cfgAttr(EGLConfig config, int attribute, int[] v) {
        if (!EGL14.eglGetConfigAttrib(eglDisplay, config, attribute, v, 0)) return -1;
        return v[0];
    }

    private void releaseAll() {
        try {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT
                    && eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext);
                if (programOes != 0) GLES20.glDeleteProgram(programOes);
                if (programBlit != 0) GLES20.glDeleteProgram(programBlit);
                if (texId != 0) {
                    int[] t = new int[]{texId};
                    GLES20.glDeleteTextures(1, t, 0);
                }
                if (offTexId != 0) {
                    int[] t = new int[]{offTexId};
                    GLES20.glDeleteTextures(1, t, 0);
                }
                if (fboId != 0) {
                    int[] f = new int[]{fboId};
                    GLES20.glDeleteFramebuffers(1, f, 0);
                }
            }
        } catch (Throwable ignore) { }
        programOes = 0; programBlit = 0; texId = 0; offTexId = 0; fboId = 0;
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

    private static float clamp01(float f) {
        if (f < 0f) return 0f;
        if (f > 1f) return 1f;
        return f;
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

    private void drainGlErrors() {
        int e = GLES20.glGetError();
        int n = 0;
        while (e != 0 && n < 16) {
            e = GLES20.glGetError();
            n++;
        }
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

    private static int buildProgram(String fs) throws Exception {
        int v = compile(GLES20.GL_VERTEX_SHADER, VS);
        int f = compile(GLES20.GL_FRAGMENT_SHADER, fs);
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
