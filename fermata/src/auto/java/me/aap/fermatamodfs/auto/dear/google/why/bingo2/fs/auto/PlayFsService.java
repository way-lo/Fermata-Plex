package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.auto;

import static android.os.SystemClock.uptimeMillis;
import static android.view.MotionEvent.ACTION_DOWN;
import static android.view.MotionEvent.ACTION_MOVE;
import static android.view.MotionEvent.ACTION_UP;
import static androidx.core.graphics.drawable.IconCompat.createWithResource;

import android.app.ActivityOptions;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.provider.Settings;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.car.app.AppManager;
import androidx.car.app.CarAppService;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.Session;
import androidx.car.app.SessionInfo;
import androidx.car.app.SurfaceCallback;
import androidx.car.app.SurfaceContainer;
import androidx.car.app.model.Action;
import androidx.car.app.model.ActionStrip;
import androidx.car.app.model.CarIcon;
import androidx.car.app.model.Template;
import androidx.car.app.navigation.model.NavigationTemplate;
import androidx.activity.OnBackPressedCallback;
import androidx.car.app.validation.HostValidator;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.FermataApplication;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.R;
import me.aap.utils.concurrent.HandlerExecutor;
import me.aap.utils.function.Cancellable;
import me.aap.utils.log.Log;

/**
 * "FS Fermata Play": shows the full Fermata UI on the car screen without mirroring the phone.
 * <p>
 * Android Auto gives navigation apps a surface to draw on. This service turns that surface into
 * a private virtual display, launches {@link PlayFsActivity} on it and forwards the car's taps,
 * drags and button presses to the activity.
 */
public class PlayFsService extends CarAppService {

	@NonNull
	@Override
	public Session onCreateSession(@NonNull SessionInfo sessionInfo) {
		return new Session() {
			@NonNull
			@Override
			public Screen onCreateScreen(@NonNull Intent intent) {
				return new PlayScreen(getCarContext());
			}
		};
	}

	@NonNull
	@Override
	public HostValidator createHostValidator() {
		return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
	}

	private static final class PlayScreen extends Screen
			implements SurfaceCallback, DefaultLifecycleObserver {
		private static final long LAUNCH_TIMEOUT = 5000;
		private final HandlerExecutor handler = FermataApplication.get().getHandler();
		@Nullable
		private VirtualDisplay vd;
		@Nullable
		private SurfaceContainer sc;
		private float dragX;
		private float dragY;
		private long dragDownTime;
		private long dragMoveTime;
		@Nullable
		private Cancellable dragUp;
		@Nullable
		private Cancellable launchCheck;
		/** Set once a touchscreen tap arrives; until then input is treated as knob/touchpad. */
		private boolean touchSeen;
		private boolean panMode;
		private long lastKnobKey;

		PlayScreen(@NonNull CarContext ctx) {
			super(ctx);
			ctx.getCarService(AppManager.class).setSurfaceCallback(this);
			getLifecycle().addObserver(this);
			ctx.getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
				@Override
				public void handleOnBackPressed() {
					PlayFsActivity a = PlayFsActivity.getInstance();
					debug("Back");
					if ((a == null) || a.isAtHome()) getCarContext().finishCarApp();
					else a.onBackPressed();
				}
			});
			Log.i("PlayScreen created. Car API level: ", ctx.getCarAppApiLevel());
		}

		@Override
		public void onDestroy(@NonNull LifecycleOwner owner) {
			release();
		}

		// ---- surface ----

		@Override
		public void onSurfaceAvailable(@NonNull SurfaceContainer sc) {
			Surface s = sc.getSurface();
			if (s == null) return;
			this.sc = sc;
			int w = sc.getWidth();
			int h = sc.getHeight();
			int dpi = sc.getDpi();
			Log.i("Car surface available: ", w, "x", h, " dpi=", dpi);

			if (!Settings.canDrawOverlays(getCarContext())) {
				drawMessage(s, "Fermata needs one permission on the phone",
						"On your phone open Settings > Apps > Special app access > Display over other apps, " +
								"allow Fermata, then open FS Fermata Play again.");
				return;
			}

			if (vd == null) {
				DisplayManager dm = getCarContext().getSystemService(DisplayManager.class);
				vd = dm.createVirtualDisplay("FermataPlayFS", w, h, dpi, s,
						DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
				launchActivity();
			} else {
				vd.setSurface(s);
				vd.resize(w, h, dpi);
				if (PlayFsActivity.getInstance() == null) launchActivity();
			}
		}

		@Override
		public void onSurfaceDestroyed(@NonNull SurfaceContainer sc) {
			Log.i("Car surface destroyed");
			release();
		}

		@Override
		public void onStableAreaChanged(@NonNull Rect stableArea) {
			SurfaceContainer c = sc;
			if (c == null) return;
			PlayFsActivity.setContentInsets(new Rect(stableArea.left, stableArea.top,
					Math.max(0, c.getWidth() - stableArea.right),
					Math.max(0, c.getHeight() - stableArea.bottom)));
		}

		private void launchActivity() {
			VirtualDisplay d = vd;
			if (d == null) return;
			try {
				Intent i = new Intent(getCarContext(), PlayFsActivity.class);
				i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
				ActivityOptions o = ActivityOptions.makeBasic();
				o.setLaunchDisplayId(d.getDisplay().getDisplayId());
				FermataApplication.get().startActivity(i, o.toBundle());
			} catch (Exception ex) {
				Log.e(ex, "Failed to start PlayFsActivity");
				showLaunchFailure(String.valueOf(ex));
				return;
			}

			if (launchCheck != null) launchCheck.cancel();
			launchCheck = handler.schedule(() -> {
				launchCheck = null;
				if ((vd != null) && (PlayFsActivity.getInstance() == null)) {
					showLaunchFailure("Android didn't open the Fermata screen.");
				}
			}, LAUNCH_TIMEOUT);
		}

		private void showLaunchFailure(String reason) {
			SurfaceContainer c = sc;
			releaseDisplay();
			if ((c != null) && (c.getSurface() != null)) {
				drawMessage(c.getSurface(), "Couldn't open Fermata on the car screen",
						reason + " Close FS Fermata Play and open it again. If this keeps happening, " +
								"send a photo of this screen.");
			}
		}

		private void release() {
			if (launchCheck != null) {
				launchCheck.cancel();
				launchCheck = null;
			}
			PlayFsActivity a = PlayFsActivity.getInstance();
			if (a != null) a.finish();
			releaseDisplay();
			sc = null;
		}

		private void releaseDisplay() {
			if (vd != null) {
				vd.release();
				vd = null;
			}
		}

		private static void drawMessage(Surface s, String title, String body) {
			Canvas c = null;
			try {
				c = s.lockCanvas(null);
				c.drawColor(Color.BLACK);
				float scale = c.getHeight() / 480f;
				TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
				tp.setColor(0xFFE5A00D);
				tp.setTextSize(28 * scale);
				int width = (int) (c.getWidth() * 0.8f);
				float x = c.getWidth() * 0.1f;
				StaticLayout t = StaticLayout.Builder.obtain(title, 0, title.length(), tp, width)
						.setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
				TextPaint bp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
				bp.setColor(Color.WHITE);
				bp.setTextSize(20 * scale);
				StaticLayout b = StaticLayout.Builder.obtain(body, 0, body.length(), bp, width)
						.setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
				float y = c.getHeight() * 0.25f;
				c.save();
				c.translate(x, y);
				t.draw(c);
				c.translate(0, t.getHeight() + 20 * scale);
				b.draw(c);
				c.restore();
			} catch (Exception ex) {
				Log.e(ex, "Failed to draw message on car surface");
			} finally {
				if (c != null) {
					try {
						s.unlockCanvasAndPost(c);
					} catch (Exception ignore) {
					}
				}
			}
		}

		// ---- input ----

		@Override
		public void onClick(float x, float y) {
			PlayFsActivity a = PlayFsActivity.getInstance();
			if (a == null) return;
			touchSeen = true;
			debug(String.format(java.util.Locale.US, "Tap %.0f, %.0f", x, y));
			endDrag();
			long t = uptimeMillis();
			a.injectTouch(touch(t, t, ACTION_DOWN, x, y));
			a.injectTouch(touch(t, t + 50, ACTION_UP, x, y));
		}

		@Override
		public void onScroll(float distanceX, float distanceY) {
			PlayFsActivity a = PlayFsActivity.getInstance();
			SurfaceContainer c = sc;
			if ((a == null) || (c == null)) return;
			debug(String.format(java.util.Locale.US, "Scroll dx=%.1f dy=%.1f%s", distanceX, distanceY,
					touchSeen ? " (touch)" : " (knob)"));

			if (!touchSeen) {
				// Knob nudge in pan mode: move focus in that direction instead of dragging.
				long now = uptimeMillis();
				if (now - lastKnobKey < 150) return;
				lastKnobKey = now;
				if (Math.abs(distanceX) > Math.abs(distanceY)) {
					key((distanceX > 0) ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT);
				} else if (distanceY != 0) {
					key((distanceY > 0) ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_UP);
				}
				return;
			}

			long t = uptimeMillis();
			dragMoveTime = t;

			if (dragUp == null) {
				dragX = c.getWidth() / 2f;
				dragY = c.getHeight() / 2f;
				dragDownTime = t;
				a.injectTouch(touch(t, t, ACTION_DOWN, dragX, dragY));
				scheduleDragUp(300);
			}

			dragX -= distanceX;
			dragY -= distanceY;
			a.injectTouch(touch(dragDownTime, t, ACTION_MOVE, dragX, dragY));
		}

		@Override
		public void onScale(float focusX, float focusY, float scaleFactor) {
			debug(String.format(java.util.Locale.US, "Zoom %.2f%s", scaleFactor,
					touchSeen ? " (touch)" : " (knob)"));
			if (touchSeen) return;
			// Knob rotation in pan mode: step focus forward/backward like Tab.
			PlayFsActivity a = PlayFsActivity.getInstance();
			if (a == null) return;
			if (scaleFactor > 1f) a.injectKey(KeyEvent.KEYCODE_TAB);
			else if (scaleFactor < 1f) a.injectKey(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON);
		}

		@Override
		public void onFling(float velocityX, float velocityY) {
			debug(String.format(java.util.Locale.US, "Fling vx=%.0f vy=%.0f", velocityX, velocityY));
		}

		private void debug(String text) {
			PlayFsActivity a = PlayFsActivity.getInstance();
			if (a != null) a.showInputDebug((panMode ? "[pan] " : "") + text);
		}

		private void scheduleDragUp(long delay) {
			dragUp = handler.schedule(() -> {
				if (dragUp == null) return;
				long t = uptimeMillis();
				long end = dragMoveTime + delay;
				if (end > t) {
					scheduleDragUp(end - t);
				} else {
					endDrag();
				}
			}, delay);
		}

		private void endDrag() {
			if (dragUp == null) return;
			dragUp.cancel();
			dragUp = null;
			PlayFsActivity a = PlayFsActivity.getInstance();
			if (a != null) {
				a.injectTouch(touch(dragDownTime, uptimeMillis(), ACTION_UP, dragX, dragY));
			}
		}

		private static MotionEvent touch(long down, long time, int action, float x, float y) {
			MotionEvent e = MotionEvent.obtain(down, time, action, x, y, 0);
			e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
			return e;
		}

		private void key(int keyCode) {
			PlayFsActivity a = PlayFsActivity.getInstance();
			if (a != null) a.injectKey(keyCode);
		}

		private Action keyButton(@DrawableRes int icon, int keyCode, String name) {
			return button(icon, () -> {
				debug("Button " + name);
				key(keyCode);
			});
		}

		// ---- template ----

		@NonNull
		@Override
		public Template onGetTemplate() {
			ActionStrip top = new ActionStrip.Builder()
					.addAction(button(me.aap.utils.R.drawable.back, () -> {
						PlayFsActivity a = PlayFsActivity.getInstance();
						if (a != null) a.onBackPressed();
					}))
					.addAction(button(R.drawable.home, () -> {
						PlayFsActivity a = PlayFsActivity.getInstance();
						if (a != null) a.goHome();
					}))
					.addAction(keyButton(me.aap.utils.R.drawable.move_left, KeyEvent.KEYCODE_DPAD_LEFT, "left"))
					.addAction(keyButton(me.aap.utils.R.drawable.move_right, KeyEvent.KEYCODE_DPAD_RIGHT, "right"))
					.build();
			ActionStrip map = new ActionStrip.Builder()
					.addAction(Action.PAN)
					.addAction(keyButton(me.aap.utils.R.drawable.move_up, KeyEvent.KEYCODE_DPAD_UP, "up"))
					.addAction(keyButton(me.aap.utils.R.drawable.move_down, KeyEvent.KEYCODE_DPAD_DOWN, "down"))
					.addAction(keyButton(me.aap.utils.R.drawable.check, KeyEvent.KEYCODE_DPAD_CENTER, "OK"))
					.build();
			return new NavigationTemplate.Builder().setActionStrip(top).setMapActionStrip(map)
					.setPanModeListener(isInPanMode -> {
						panMode = isInPanMode;
						debug(isInPanMode ? "Pan mode ON: nudge = move, turn = next/prev"
								: "Pan mode OFF");
					}).build();
		}

		private Action button(@DrawableRes int icon, Runnable onClick) {
			return new Action.Builder()
					.setIcon(new CarIcon.Builder(createWithResource(getCarContext(), icon)).build())
					.setOnClickListener(onClick::run).build();
		}
	}
}
