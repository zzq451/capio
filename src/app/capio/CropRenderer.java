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
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * 区域录制：屏幕画面经 SurfaceTexture 进来，用着色器裁出指定矩形，再送进编码器。
 * 输出尺寸由调用方给定，裁剪区域用 0..1 的相对比例表示。
 */
public class CropRenderer {

    private static final String TAG = "CropRenderer";
    private static final int FLOAT_SIZE = 4;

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
          + "uniform vec4 uCrop;\n"     // x, y, w, h（0..1）
          + "void main() {\n"
          + "  vec2 p = uCrop.xy + vTex * uCrop.zw;\n"
          + "  gl_FragColor = texture2D(uTex, vec2(p.x, p.y));\n"
          + "}\n";

    private final int outW, outH;
    private final float cx, cy, cw, ch;
    private final Object lock = new Object();
    private final Runnable frameWaiter = new Runnable() {
        @Override public void run() {
            synchronized (lock) {
                try { lock.wait(20); } catch (InterruptedException ignore) { }
            }
        }
    };

    private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private int program = 0;
    private int texId = 0;
    private int aPos = 0, aTex = 0, uTex = 0, uCrop = 0;
    private FloatBuffer vertexBuf, texBuf;
    private SurfaceTexture surfaceTexture;
    private Surface inputSurface;
    private Thread renderThread;
    private volatile boolean running;
    private long frameCount;

    public CropRenderer(float x, float y, float w, float h, int outW, int outH) {
        this.cx = x; this.cy = y; this.cw = w; this.ch = h;
        this.outW = outW & ~1;
        this.outH = outH & ~1;
    }

    /** 交给 VirtualDisplay 的输入面 */
    public Surface getInputSurface() {
        return inputSurface;
    }

    public long frames() {
        return frameCount;
    }

    public void start(Surface encoderSurface) throws Exception {
        initGL(encoderSurface);

        texId = createExternalTexture();
        surfaceTexture = new SurfaceTexture(texId);
        surfaceTexture.setDefaultBufferSize(outW, outH);
        inputSurface = new Surface(surfaceTexture);
        surfaceTexture.setOnFrameAvailableListener(new SurfaceTexture.OnFrameAvailableListener() {
            @Override public void onFrameAvailable(SurfaceTexture st) {
                synchronized (lock) { lock.notifyAll(); }
            }
        });

        running = true;
        renderThread = new Thread(new Runnable() {
            @Override public void run() { renderLoop(); }
        }, "capio-crop-render");
        renderThread.start();
    }

    private void renderLoop() {
        // EGL 上下文是线程绑定的：渲染线程必须自己 makeCurrent，否则所有 GL 调用都会失败
        try {
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext);
        } catch (Throwable t) {
            Log.e(TAG, "render thread makeCurrent failed", t);
            return;
        }
        while (running) {
            synchronized (lock) {
                try { lock.wait(50); } catch (InterruptedException e) { break; }
            }
            if (!running) break;
            try {
                surfaceTexture.updateTexImage();
                long ts = surfaceTexture.getTimestamp();
                draw(ts);
                EGL14.eglSwapBuffers(eglDisplay, eglSurface);
                frameCount++;
            } catch (Throwable t) {
                Log.w(TAG, "render frame failed", t);
            }
        }
    }

    private void draw(long timestampNs) {
        GLES20.glViewport(0, 0, outW, outH);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(program);

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
        GLES20.glUniform1i(uTex, 0);
        GLES20.glUniform4f(uCrop, cx, cy, cw, ch);

        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, vertexBuf);
        GLES20.glEnableVertexAttribArray(aTex);
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, texBuf);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aTex);

        // 时间戳交给编码器，保证音画同步
        try {
            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, timestampNs);
        } catch (Throwable ignore) { }
    }

    public void stop() {
        running = false;
        synchronized (lock) { lock.notifyAll(); }
        if (renderThread != null) {
            try { renderThread.join(800); } catch (InterruptedException ignore) { }
            renderThread = null;
        }
        releaseGL();
        try { if (inputSurface != null) inputSurface.release(); } catch (Throwable ignore) { }
        try { if (surfaceTexture != null) surfaceTexture.release(); } catch (Throwable ignore) { }
        inputSurface = null;
        surfaceTexture = null;
    }

    // ------------------------------------------------------------------ EGL

    private void initGL(Surface encoderSurface) throws Exception {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] ver = new int[2];
        if (!EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)) {
            throw new RuntimeException("eglInitialize failed");
        }
        int[] cfgAttr = {
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] num = new int[1];
        if (!EGL14.eglChooseConfig(eglDisplay, cfgAttr, 0, configs, 0, 1, num, 0)
                || num[0] == 0) {
            throw new RuntimeException("eglChooseConfig failed");
        }
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        if (eglContext == null || eglContext == EGL14.EGL_NO_CONTEXT) {
            throw new RuntimeException("eglCreateContext failed");
        }
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0],
                encoderSurface, new int[]{EGL14.EGL_NONE}, 0);
        if (eglSurface == null || eglSurface == EGL14.EGL_NO_SURFACE) {
            throw new RuntimeException("eglCreateWindowSurface failed");
        }
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext);

        program = buildProgram(VS, FS);
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        aTex = GLES20.glGetAttribLocation(program, "aTex");
        uTex = GLES20.glGetUniformLocation(program, "uTex");
        uCrop = GLES20.glGetUniformLocation(program, "uCrop");
        vertexBuf = floats(new float[]{-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f});
        texBuf = floats(new float[]{0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f});  // 上下翻转
    }

    private void releaseGL() {
        try { if (eglDisplay != EGL14.EGL_NO_DISPLAY) EGL14.eglMakeCurrent(eglDisplay,
                EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); } catch (Throwable ignore) { }
        try { if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface); } catch (Throwable ignore) { }
        try { if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext); } catch (Throwable ignore) { }
        try { if (eglDisplay != EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(eglDisplay); } catch (Throwable ignore) { }
        eglDisplay = EGL14.EGL_NO_DISPLAY;
        eglContext = EGL14.EGL_NO_CONTEXT;
        eglSurface = EGL14.EGL_NO_SURFACE;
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

    private static int buildProgram(String vs, String fs) {
        int v = compile(GLES20.GL_VERTEX_SHADER, vs);
        int f = compile(GLES20.GL_FRAGMENT_SHADER, fs);
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        return p;
    }

    private static int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        return s;
    }
}
