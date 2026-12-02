package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.auto;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import me.aap.utils.log.Log;

/**
 * Draws a full-screen text card (black background, title and status line) on the car screen
 * surface between videos.
 * <p>
 * It uses OpenGL ES rather than {@link Surface#lockCanvas}: a canvas leaves the surface connected
 * for good, after which the video decoder can't attach to it, whereas an EGL window surface
 * disconnects when it's destroyed. Drawing fails while a video engine still holds the surface;
 * callers retry until the engine has let go.
 */
final class SurfaceCard {
	private static final String VERTEX = "attribute vec2 p;attribute vec2 t;varying vec2 v;" +
			"void main(){gl_Position=vec4(p,0.0,1.0);v=t;}";
	private static final String FRAGMENT = "precision mediump float;varying vec2 v;" +
			"uniform sampler2D s;void main(){gl_FragColor=texture2D(s,v);}";
	private static final float[] QUAD = {
			// x, y, u, v (bitmap rows run top-down, GL bottom-up)
			-1f, -1f, 0f, 1f,
			1f, -1f, 1f, 1f,
			-1f, 1f, 0f, 0f,
			1f, 1f, 1f, 0f,
	};

	private SurfaceCard() {
	}

	/** Returns false if the surface is still in use by something else (retry later). */
	static boolean draw(Surface surface, int width, int height, String title, String status) {
		if ((surface == null) || !surface.isValid() || (width <= 0) || (height <= 0)) return false;
		EGLDisplay dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
		if (dpy == EGL14.EGL_NO_DISPLAY) return false;
		int[] ver = new int[2];
		if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) return false;

		int[] attrs = {
				EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
				EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
				EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_NONE};
		EGLConfig[] cfg = new EGLConfig[1];
		int[] num = new int[1];
		if (!EGL14.eglChooseConfig(dpy, attrs, 0, cfg, 0, 1, num, 0) || (num[0] == 0)) return false;

		EGLContext ctx = EGL14.eglCreateContext(dpy, cfg[0], EGL14.EGL_NO_CONTEXT,
				new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
		if ((ctx == null) || (ctx == EGL14.EGL_NO_CONTEXT)) return false;

		EGLSurface es = null;
		Bitmap bm = null;
		try {
			es = EGL14.eglCreateWindowSurface(dpy, cfg[0], surface, new int[]{EGL14.EGL_NONE}, 0);
			if ((es == null) || (es == EGL14.EGL_NO_SURFACE)) return false; // still connected
			if (!EGL14.eglMakeCurrent(dpy, es, es, ctx)) return false;

			bm = render(width, height, title, status);
			GLES20.glViewport(0, 0, width, height);
			GLES20.glClearColor(0f, 0f, 0f, 1f);
			GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
			drawBitmap(bm);
			return EGL14.eglSwapBuffers(dpy, es);
		} catch (Throwable err) {
			Log.d("FS Play: card not drawn: ", err);
			return false;
		} finally {
			if (bm != null) bm.recycle();
			EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
					EGL14.EGL_NO_CONTEXT);
			if ((es != null) && (es != EGL14.EGL_NO_SURFACE)) EGL14.eglDestroySurface(dpy, es);
			EGL14.eglDestroyContext(dpy, ctx);
			EGL14.eglReleaseThread();
		}
	}

	private static Bitmap render(int w, int h, String title, String status) {
		Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
		Canvas c = new Canvas(bm);
		c.drawColor(Color.BLACK);
		int textWidth = (int) (w * 0.8f);

		TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
		tp.setColor(Color.WHITE);
		tp.setFakeBoldText(true);
		tp.setTextSize(Math.max(24f, h / 12f));
		StaticLayout t = layout(title, tp, textWidth, 2);

		TextPaint sp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
		sp.setColor(0xFFBBBBBB);
		sp.setTextSize(Math.max(18f, h / 20f));
		StaticLayout s = layout(status, sp, textWidth, 3);

		float gap = TextUtils.isEmpty(status) ? 0 : h / 30f;
		float total = t.getHeight() + gap + s.getHeight();
		float y = (h - total) / 2f;
		c.save();
		c.translate((w - textWidth) / 2f, y);
		t.draw(c);
		c.translate(0, t.getHeight() + gap);
		s.draw(c);
		c.restore();
		return bm;
	}

	private static StaticLayout layout(String text, TextPaint p, int width, int maxLines) {
		String s = (text == null) ? "" : text;
		return StaticLayout.Builder.obtain(s, 0, s.length(), p, width)
				.setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(maxLines)
				.setEllipsize(TextUtils.TruncateAt.END).build();
	}

	private static void drawBitmap(Bitmap bm) {
		int prog = GLES20.glCreateProgram();
		int vs = shader(GLES20.GL_VERTEX_SHADER, VERTEX);
		int fs = shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT);
		GLES20.glAttachShader(prog, vs);
		GLES20.glAttachShader(prog, fs);
		GLES20.glLinkProgram(prog);
		GLES20.glUseProgram(prog);

		int[] tex = new int[1];
		GLES20.glGenTextures(1, tex, 0);
		GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0]);
		GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
		GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
		GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S,
				GLES20.GL_CLAMP_TO_EDGE);
		GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T,
				GLES20.GL_CLAMP_TO_EDGE);
		GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bm, 0);

		FloatBuffer quad = ByteBuffer.allocateDirect(QUAD.length * 4)
				.order(ByteOrder.nativeOrder()).asFloatBuffer();
		quad.put(QUAD).position(0);
		int p = GLES20.glGetAttribLocation(prog, "p");
		int t = GLES20.glGetAttribLocation(prog, "t");
		GLES20.glEnableVertexAttribArray(p);
		GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 16, quad);
		quad.position(2);
		GLES20.glEnableVertexAttribArray(t);
		GLES20.glVertexAttribPointer(t, 2, GLES20.GL_FLOAT, false, 16, quad);
		GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "s"), 0);
		GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

		GLES20.glDeleteTextures(1, tex, 0);
		GLES20.glDeleteShader(vs);
		GLES20.glDeleteShader(fs);
		GLES20.glDeleteProgram(prog);
	}

	private static int shader(int type, String src) {
		int s = GLES20.glCreateShader(type);
		GLES20.glShaderSource(s, src);
		GLES20.glCompileShader(s);
		return s;
	}
}
