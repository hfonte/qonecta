package com.headqlink.link;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Reprodutor OpenGL ES 2.0 do mosaico 2x2 das câmaras do Leapmotor C10.
 * Adaptado de LeapCamC10 (MIT, walas630) para a Qonecta+.
 */
public class DashcamVideoView extends GLSurfaceView implements GLSurfaceView.Renderer {
    public interface SurfaceCallback {
        void onSurfaceReady(Surface surface);
    }

    public interface CaptureCallback {
        void onCaptured(Bitmap bitmap);
    }

    private static final String VERTEX_SHADER =
            "attribute vec4 aPosition;\n" +
            "attribute vec2 aUv;\n" +
            "varying vec2 vUv;\n" +
            "void main() { gl_Position=aPosition; vUv=aUv; }\n";

    private static final String FRAGMENT_SHADER =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision highp float;\n" +
            "uniform samplerExternalOES uVideo;\n" +
            "uniform mat4 uSTMatrix;\n" +
            "uniform float uQuadrant;\n" +
            "uniform float uFlat;\n" +
            "uniform float uStrength;\n" +
            "uniform float uZoom;\n" +
            "uniform float uTheta;\n" +
            "uniform float uCropY;\n" +
            "varying vec2 vUv;\n" +
            "void main() {\n" +
            "  vec2 uv=vec2(vUv.x,0.5+(vUv.y-0.5)*uCropY);\n" +
            "  if (uQuadrant >= 0.0) {\n" +
            "    if (uFlat > 0.5) {\n" +
            "      vec2 p=(uv-vec2(0.5))*2.0;\n" +
            "      p.y*=0.75;\n" +
            "      float r=length(p);\n" +
            "      float focal=tan(uTheta);\n" +
            "      float rFish=atan(r*focal)/uTheta;\n" +
            "      float gain=(r>0.0001)? rFish/r : focal/uTheta;\n" +
            "      p*=mix(1.0,gain,uStrength);\n" +
            "      p/=uZoom;\n" +
            "      p.y/=0.75;\n" +
            "      uv=vec2(0.5)+0.5*p;\n" +
            "    }\n" +
            "    uv=clamp(uv,vec2(0.002),vec2(0.998));\n" +
            "    float col=mod(uQuadrant,2.0);\n" +
            "    float row=floor(uQuadrant/2.0);\n" +
            "    uv=0.5*uv+vec2(col*0.5,(1.0-row)*0.5);\n" +
            "  }\n" +
            "  vec4 source=uSTMatrix*vec4(uv,0.0,1.0);\n" +
            "  gl_FragColor=texture2D(uVideo,source.xy);\n" +
            "}\n";

    private final FloatBuffer mesh;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean frameReady = new AtomicBoolean(false);
    private final float[] stMatrix = new float[16];
    private volatile int selectedQuadrant = -1;
    private volatile boolean flatten = false;
    private volatile float strength = 0.65f;
    private volatile float zoom = 1.20f;
    private volatile boolean fillFrame = false;
    private volatile CaptureCallback captureRequest;
    private volatile SurfaceCallback surfaceCallback;
    private volatile Surface playbackSurface;
    private SurfaceTexture texture;
    private int program, oesId, attrPosition, attrUv, uniformMatrix;
    private int uniformView, uniformFlat, uniformStrength, uniformZoom, uniformTheta, uniformCropY;
    private int framebufferWidth, framebufferHeight;

    public DashcamVideoView(Context context) {
        this(context, null);
    }

    public DashcamVideoView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setEGLContextClientVersion(2);
        setPreserveEGLContextOnPause(true);
        setRenderer(this);
        setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        float[] vertices = {
                -1f, -1f, 0f, 0f,
                 1f, -1f, 1f, 0f,
                -1f,  1f, 0f, 1f,
                 1f,  1f, 1f, 1f
        };
        ByteBuffer bytes = ByteBuffer.allocateDirect(vertices.length * 4).order(ByteOrder.nativeOrder());
        mesh = bytes.asFloatBuffer();
        mesh.put(vertices);
        mesh.position(0);
        Matrix.setIdentityM(stMatrix, 0);
    }

    public void setSurfaceCallback(SurfaceCallback callback) {
        this.surfaceCallback = callback;
        Surface present = playbackSurface;
        if (present != null && callback != null) uiHandler.post(() -> callback.onSurfaceReady(present));
    }

    public Surface getPlaybackSurface() {
        return playbackSurface;
    }

    public void setPresentation(int quadrant, boolean flat, float amount, float viewZoom) {
        selectedQuadrant = quadrant;
        flatten = flat && quadrant >= 0;
        strength = Math.max(0f, Math.min(1f, amount));
        zoom = Math.max(1f, Math.min(1.8f, viewZoom));
        requestRender();
    }

    public void setFillFrame(boolean enabled) {
        fillFrame = enabled;
        requestRender();
    }

    public void requestScreenshot(CaptureCallback callback) {
        captureRequest = callback;
        requestRender();
    }

    @Override
    public void onSurfaceCreated(GL10 ignored, EGLConfig config) {
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER);
        attrPosition = GLES20.glGetAttribLocation(program, "aPosition");
        attrUv = GLES20.glGetAttribLocation(program, "aUv");
        uniformMatrix = GLES20.glGetUniformLocation(program, "uSTMatrix");
        uniformView = GLES20.glGetUniformLocation(program, "uQuadrant");
        uniformFlat = GLES20.glGetUniformLocation(program, "uFlat");
        uniformStrength = GLES20.glGetUniformLocation(program, "uStrength");
        uniformZoom = GLES20.glGetUniformLocation(program, "uZoom");
        uniformTheta = GLES20.glGetUniformLocation(program, "uTheta");
        uniformCropY = GLES20.glGetUniformLocation(program, "uCropY");
        int[] textures = new int[1];
        GLES20.glGenTextures(1, textures, 0);
        oesId = textures[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesId);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        SurfaceTexture newTexture = new SurfaceTexture(oesId);
        newTexture.setOnFrameAvailableListener(t -> {
            frameReady.set(true);
            requestRender();
        });
        Surface newSurface = new Surface(newTexture);
        Surface oldSurface = playbackSurface;
        SurfaceTexture oldTexture = texture;
        texture = newTexture;
        playbackSurface = newSurface;
        frameReady.set(false);
        uiHandler.post(() -> {
            SurfaceCallback current = surfaceCallback;
            if (current != null && newSurface == playbackSurface) current.onSurfaceReady(newSurface);
            if (oldSurface != null && oldSurface != newSurface) oldSurface.release();
            if (oldTexture != null && oldTexture != newTexture) oldTexture.release();
        });
    }

    @Override
    public void onSurfaceChanged(GL10 ignored, int width, int height) {
        framebufferWidth = width;
        framebufferHeight = height;
        GLES20.glViewport(0, 0, width, height);
        requestRender();
    }

    @Override
    public void onDrawFrame(GL10 ignored) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if (texture == null || program == 0) return;
        if (frameReady.getAndSet(false)) {
            try {
                texture.updateTexImage();
                texture.getTransformMatrix(stMatrix);
            } catch (RuntimeException ignoredError) {
                return;
            }
        }
        final float sourceAspect = 4f / 3f;
        float screenAspect = (float) framebufferWidth / Math.max(1, framebufferHeight);
        float cropY = 1f;
        if (fillFrame && screenAspect > sourceAspect) {
            GLES20.glViewport(0, 0, framebufferWidth, framebufferHeight);
            cropY = sourceAspect / screenAspect;
        } else if (screenAspect > sourceAspect) {
            int vw = Math.max(1, Math.round(framebufferHeight * sourceAspect));
            GLES20.glViewport((framebufferWidth - vw) / 2, 0, vw, framebufferHeight);
        } else {
            int vh = Math.max(1, Math.round(framebufferWidth / sourceAspect));
            GLES20.glViewport(0, (framebufferHeight - vh) / 2, framebufferWidth, vh);
        }
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesId);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uVideo"), 0);
        GLES20.glUniformMatrix4fv(uniformMatrix, 1, false, stMatrix, 0);
        GLES20.glUniform1f(uniformView, (float) selectedQuadrant);
        GLES20.glUniform1f(uniformFlat, flatten ? 1f : 0f);
        GLES20.glUniform1f(uniformStrength, strength);
        GLES20.glUniform1f(uniformZoom, zoom);
        GLES20.glUniform1f(uniformTheta, selectedQuadrant >= 2 ? 1.25f : 1.19f);
        GLES20.glUniform1f(uniformCropY, cropY);
        mesh.position(0);
        GLES20.glEnableVertexAttribArray(attrPosition);
        GLES20.glVertexAttribPointer(attrPosition, 2, GLES20.GL_FLOAT, false, 4 * 4, mesh);
        mesh.position(2);
        GLES20.glEnableVertexAttribArray(attrUv);
        GLES20.glVertexAttribPointer(attrUv, 2, GLES20.GL_FLOAT, false, 4 * 4, mesh);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(attrPosition);
        GLES20.glDisableVertexAttribArray(attrUv);
        CaptureCallback capture = captureRequest;
        if (capture != null) {
            captureRequest = null;
            Bitmap snapshot = readPixels();
            uiHandler.post(() -> capture.onCaptured(snapshot));
        }
    }

    private Bitmap readPixels() {
        int width = framebufferWidth;
        int height = framebufferHeight;
        if (width <= 0 || height <= 0) return null;
        try {
            ByteBuffer pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder());
            GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1);
            GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels);
            int[] colors = new int[width * height];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int offset = 4 * (y * width + x);
                    int red = pixels.get(offset) & 255;
                    int green = pixels.get(offset + 1) & 255;
                    int blue = pixels.get(offset + 2) & 255;
                    int alpha = pixels.get(offset + 3) & 255;
                    colors[(height - 1 - y) * width + x] = (alpha << 24) | (red << 16) | (green << 8) | blue;
                }
            }
            return Bitmap.createBitmap(colors, width, height, Bitmap.Config.ARGB_8888);
        } catch (Exception e) {
            return null;
        }
    }

    private static int createProgram(String vertex, String fragment) {
        int vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex);
        int fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment);
        int id = GLES20.glCreateProgram();
        GLES20.glAttachShader(id, vs);
        GLES20.glAttachShader(id, fs);
        GLES20.glLinkProgram(id);
        int[] status = new int[1];
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, status, 0);
        if (status[0] == 0) throw new RuntimeException("GL link: " + GLES20.glGetProgramInfoLog(id));
        GLES20.glDeleteShader(vs);
        GLES20.glDeleteShader(fs);
        return id;
    }

    private static int compileShader(int type, String code) {
        int id = GLES20.glCreateShader(type);
        GLES20.glShaderSource(id, code);
        GLES20.glCompileShader(id);
        int[] status = new int[1];
        GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) throw new RuntimeException("GL shader: " + GLES20.glGetShaderInfoLog(id));
        return id;
    }

    public void dispose() {
        surfaceCallback = null;
        captureRequest = null;
        Surface current = playbackSurface;
        playbackSurface = null;
        if (current != null) current.release();
    }
}
