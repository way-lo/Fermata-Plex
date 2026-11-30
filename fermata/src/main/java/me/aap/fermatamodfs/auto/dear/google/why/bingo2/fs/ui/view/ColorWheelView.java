package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * A hue/saturation color wheel. Brightness (HSV value) is set separately with {@link #setValue}.
 */
public class ColorWheelView extends View {
	public interface Listener {
		void onColorChanged(int color);
	}

	private final Paint huePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint satPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final float[] hsv = {0f, 1f, 1f};
	private float cx, cy, radius;
	@Nullable
	private Listener listener;

	public ColorWheelView(Context ctx) {
		super(ctx);
		dimPaint.setColor(Color.BLACK);
		markerPaint.setStyle(Paint.Style.STROKE);
		markerPaint.setStrokeWidth(3 * ctx.getResources().getDisplayMetrics().density);
	}

	public void setListener(@Nullable Listener listener) {
		this.listener = listener;
	}

	public void setColor(int color) {
		Color.colorToHSV(color, hsv);
		invalidate();
	}

	public int getColor() {
		return Color.HSVToColor(hsv);
	}

	public float getValue() {
		return hsv[2];
	}

	public void setValue(float value) {
		hsv[2] = Math.max(0f, Math.min(1f, value));
		invalidate();
		notifyListener();
	}

	@Override
	protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
		int w = MeasureSpec.getSize(widthMeasureSpec);
		int max = (int) (240 * getResources().getDisplayMetrics().density);
		int size = Math.min(w, max);
		setMeasuredDimension(w, size);
	}

	@Override
	protected void onSizeChanged(int w, int h, int oldw, int oldh) {
		super.onSizeChanged(w, h, oldw, oldh);
		float pad = 8 * getResources().getDisplayMetrics().density;
		cx = w / 2f;
		cy = h / 2f;
		radius = Math.max(1f, Math.min(w, h) / 2f - pad);
		int[] hues = {Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA,
				Color.RED};
		huePaint.setShader(new SweepGradient(cx, cy, hues, null));
		satPaint.setShader(new RadialGradient(cx, cy, radius, Color.WHITE, 0x00FFFFFF,
				Shader.TileMode.CLAMP));
	}

	@Override
	protected void onDraw(Canvas c) {
		c.drawCircle(cx, cy, radius, huePaint);
		c.drawCircle(cx, cy, radius, satPaint);
		dimPaint.setAlpha(Math.round((1f - hsv[2]) * 255));
		c.drawCircle(cx, cy, radius, dimPaint);

		double a = Math.toRadians(hsv[0]);
		float r = hsv[1] * radius;
		float mx = cx + (float) Math.cos(a) * r;
		float my = cy + (float) Math.sin(a) * r;
		float mr = 10 * getResources().getDisplayMetrics().density;
		markerPaint.setColor(Color.BLACK);
		c.drawCircle(mx, my, mr + markerPaint.getStrokeWidth(), markerPaint);
		markerPaint.setColor(Color.WHITE);
		c.drawCircle(mx, my, mr, markerPaint);
	}

	@SuppressLint("ClickableViewAccessibility")
	@Override
	public boolean onTouchEvent(MotionEvent e) {
		switch (e.getActionMasked()) {
			case MotionEvent.ACTION_DOWN:
			case MotionEvent.ACTION_MOVE:
				if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
				float dx = e.getX() - cx;
				float dy = e.getY() - cy;
				float h = (float) Math.toDegrees(Math.atan2(dy, dx));
				if (h < 0) h += 360f;
				hsv[0] = h;
				hsv[1] = Math.min(1f, (float) Math.sqrt(dx * dx + dy * dy) / radius);
				invalidate();
				notifyListener();
				return true;
			default:
				return super.onTouchEvent(e);
		}
	}

	private void notifyListener() {
		if (listener != null) listener.onColorChanged(getColor());
	}
}
