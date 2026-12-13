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
 *   <li>每一步都单独计数并写日志：上游来帧（cb）、updateTexImage（upd）、
 *       真正送进编码器的帧（frames）、异常次数与最后一次错误原文。
 *       零帧时用户看 diag 就能判断卡在哪一层。</li>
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

    private static final String FS =
            "precision mediump float;\n"
          + "varying vec2 vTex;\n"
          + "uniform sampler2D uTex;\n"
          + "uniform vec4 uCrop;\n"     // x, y, w, h（0..1，y 从屏幕顶部算）
          + "void main() {\n"
          + "  vec2 p = uCrop.xy + vTex * uCrop.zw;\n"
          + "  gl_FragColor = texture2D(uTex, vec2(p.x, p.y));\n"
          + "}\n";

    /** 编码器吃下的尺寸（偶数） */
    private final int outW, outH;
    /** SurfaceTexture 的缓冲区尺寸 = VirtualDisplay 的整屏尺寸 */
    private final int bufW, bufH;
    private final float cx, cy, cw, ch;
    private final long intervalMs;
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
    private boolean firstFrameLogged;
    private boolean transformLogged;
    private boolean ptsWarned;

    private volatile boolean running;
    private volatile boolean framePending;
    private volatile Throwable initError;

    /** 渲染线程写、别的线程读的计数：一律 volatile，否则读到的可能永远是最初的 0 */
    private volatile long cbCount;      // onFrameAvailable 回调次数（仅作诊断，渲染不依赖它）
    private volatile long arriveCount;  // 真的收到新帧的次数（时间戳变化）
    private volatile long updCalls;     // updateTexImage 调用次数
    private volatile long frameCount;   // 真正画完并 swap 进编码器的帧
    private volatile long errCount;     // 渲染异常次数
    private volatile long glErrCount;   // GL 错误码次数
    private volatile String lastError = "";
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
        this.intervalMs = Math.max(10, 1000 / f - 1);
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

    /** 一行统计，用于引擎日志与失败文案 */
    public String stats() {
        String s = "来帧=" + arriveCount + " 回调=" + cbCount + " update=" + updCalls
                + " 送编码器=" + frameCount + " 异常=" + errCount + " gl=" + glErrCount;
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
        try {
            while (running) {
                synchronized (lock) {
                    try { lock.wait(20); } catch (InterruptedException e) { break; }
                }
                if (!running) break;

                // 不依赖 onFrameAvailable 回调（裸线程没有 Looper 时它可能根本不回调），
                // 每轮主动 updateTexImage；没有新缓冲时它立刻返回，不会抛异常。
                boolean fresh = false;
                long ts = 0;
                try {
                    surfaceTexture.updateTexImage();
                    updCalls++;
                    ts = surfaceTexture.getTimestamp();
                    if (ts != lastSeenTs) {
                        lastSeenTs = ts;
                        arriveCount++;
                        fresh = true;
                        if (!transformLogged) {
                            transformLogged = true;
                            float[] m = new float[16];
                            surfaceTexture.getTransformMatrix(m);
                            System.arraycopy(m, 0, txMatrix, 0, 16);
                            txReady = true;
                            note("crop 首帧到达 transform=[" + round(m[0]) + "," + round(m[5])
                                    + "," + round(m[12]) + "," + round(m[13]) + "] ts=" + ts);
                        }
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
                if (!(fresh && due) && !keepAlive) continue;

                try {
                    draw(fresh ? ts : 0);
                    lastSwapAt = SystemClock.elapsedRealtime();
                    frameCount++;
                    if (!firstFrameLogged) {
                        firstFrameLogged = true;
                        note("crop 首帧已送进编码器 ts=" + lastPtsNs + " 耗时="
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

                long t2 = SystemClock.elapsedRealtime();
                boolean needBeat = (beats < 10) ? (t2 - lastBeat >= 500) : (t2 - lastBeat >= 3000);
                if (needBeat && beats < 60) {
                    lastBeat = t2;
                    beats++;
                    note("crop 心跳 " + (t2 - startWall) + "ms " + stats());
                }
            }
        } finally {
            note("crop 渲染线程退出 总计 " + stats());
            releaseAll();
        }
    }

    private long firstTsNs = -1;

    private void draw(long tsNs) {
        // SurfaceTexture 的时间戳是 CLOCK_MONOTONIC 绝对纳秒，必须先减去首帧基准，
        // 否则编码器拿到的 PTS 巨大，成片时长会被拉长成几十秒（录几秒变 24 秒）
        if (firstTsNs < 0) firstTsNs = tsNs;
        long pts = tsNs - firstTsNs;
        if (pts < 0) pts = 0;
        if (pts <= 0) pts = lastPtsNs + 16000000L;
        if (pts <= lastPtsNs) pts = lastPtsNs + 1000000L;
        lastPtsNs = pts;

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
                        + " uTex=" + uTex + " uCrop=" + uCrop + "）");
            }
        }

        // 时间戳交给编码器，保证音画同步；扩展不可用不算致命，只记一次日志
        if (!EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, pts)) {
            if (!ptsWarned) {
                ptsWarned = true;
                note("crop eglPresentationTimeANDROID 不可用 eglErr=" + hexEg()
                        + "，改用 swap 时间戳");
            }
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
                    + " uTex=" + uTex + " uCrop=" + uCrop);
        }
        vertexBuf = floats(new float[]{-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f});
        texBuf = floats(new float[]{0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f});   // 上下翻转

        texId = createExternalTexture();
        if (texId == 0) throw new RuntimeException("glGenTextures 没拿到纹理 id");
        clearGlErrors();

        surfaceTexture = new SurfaceTexture(texId);
        // 缓冲区尺寸跟着 VirtualDisplay 的整屏尺寸走（不是裁剪后的尺寸）
        surfaceTexture.setDefaultBufferSize(bufW, bufH);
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
