package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.auto;

import static android.content.pm.PackageManager.PERMISSION_GRANTED;
import static me.aap.utils.async.Completed.completed;
import static me.aap.utils.async.Completed.failed;

import android.app.Presentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentController;
import androidx.fragment.app.FragmentHostCallback;
import androidx.fragment.app.FragmentManager;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.service.FermataMediaServiceConnection;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.activity.FermataActivity;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.activity.MainActivityDelegate;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.view.BodyLayout;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.function.Supplier;
import me.aap.utils.log.Log;
import me.aap.utils.ui.activity.ActivityDelegate;

/**
 * Hosts the full Fermata UI in a {@link Presentation} window on the car's virtual display.
 * <p>
 * Android 14 doesn't let a regular app start activities on a display it created (that needs the
 * system-only ACTIVITY_EMBEDDING permission), but the display's owner may show windows on it.
 * This class plays the role of the activity for {@link MainActivityDelegate}, the same way
 * {@link MainCarActivity} does for the legacy projection API: it provides the window, a fragment
 * manager and the activity callbacks.
 */
public class PlayFsHost extends ContextThemeWrapper implements FermataActivity {
	@Nullable
	private static PlayFsHost instance;
	private static FermataMediaServiceConnection service;
	private final Display display;
	private final Handler handler = new Handler(Looper.getMainLooper());
	private Presentation presentation;
	private FragmentController fragments;
	private FrameLayout root;
	@SuppressWarnings("unchecked")
	private FutureSupplier<MainActivityDelegate> delegate =
			(FutureSupplier<MainActivityDelegate>) NO_DELEGATE;
	@Nullable
	private Rect insets;
	@Nullable
	private TextView debugView;
	private boolean stopped;

	PlayFsHost(Context app, Display display) {
		super(app.createDisplayContext(display), 0);
		this.display = display;
	}

	@Nullable
	static PlayFsHost getInstance() {
		return instance;
	}

	// ---- lifecycle ----

	void start() {
		instance = this;
		MainActivityDelegate.setTheme(this, true);
		presentation = new Presentation(this, display, getThemeResId());
		presentation.setCancelable(false);
		root = new FrameLayout(this);
		presentation.setContentView(root);

		fragments = FragmentController.createController(new Host());
		fragments.attachHost(null);
		fragments.dispatchCreate();

		FermataMediaServiceConnection s = service;
		if ((s != null) && s.isConnected()) {
			createDelegate(s);
		} else {
			FermataMediaServiceConnection.connect(this).main().onSuccess(c -> {
				service = c;
				if (!stopped) createDelegate(c);
			}).onFailure(err -> Log.e(err, "Failed to connect to the media service"));
		}
	}

	private void createDelegate(FermataMediaServiceConnection c) {
		MainActivityDelegate d = new MainActivityDelegate(this, c.createBinder());
		delegate = completed(d);
		ActivityDelegate.setContextToDelegate(ctx -> d);
		d.onActivityCreate(null);
		presentation.show();
		fragments.dispatchActivityCreated();
		fragments.dispatchStart();
		fragments.dispatchResume();
		fragments.execPendingActions();
		d.onActivityResume();
		applyInsets();
		handler.postDelayed(this::focusFirstTile, 600);
		Log.i("Fermata UI shown on car display ", display.getDisplayId());
	}

	void stop() {
		if (stopped) return;
		stopped = true;
		MainActivityDelegate d = delegate.peek();
		try {
			if (d != null) d.onActivityPause();
			fragments.dispatchPause();
			fragments.dispatchStop();
			if (d != null) d.onActivityDestroy();
			fragments.dispatchDestroy();
		} catch (Exception ex) {
			Log.e(ex, "Error while stopping the car UI");
		}
		try {
			presentation.dismiss();
		} catch (Exception ignore) {
		}
		ActivityDelegate.setContextToDelegate(null);
		//noinspection unchecked
		delegate = (FutureSupplier<MainActivityDelegate>) NO_DELEGATE;
		if (instance == this) instance = null;
		FermataMediaServiceConnection s = service;
		service = null;
		if (s != null) s.disconnect();
	}

	boolean isShown() {
		return delegate.peek() != null;
	}

	// ---- car integration ----

	void setContentInsets(@Nullable Rect r) {
		insets = r;
		applyInsets();
	}

	private void applyInsets() {
		Rect r = insets;
		if (root == null) return;
		if (r == null) root.setPadding(0, 0, 0, 0);
		else root.setPadding(r.left, r.top, r.right, r.bottom);
	}

	boolean isAtHome() {
		MainActivityDelegate d = delegate.peek();
		if (d == null) return true;
		BodyLayout b = d.getBody();
		if ((b != null) && (b.isVideoMode() || b.isRadioMode())) return false;
		return d.isHomeFragmentActive();
	}

	void onBackPressed() {
		MainActivityDelegate d = delegate.peek();
		if (d == null) return;
		BodyLayout b = d.getBody();
		if ((b != null) && b.isVideoMode()) {
			// Back from full-screen video stops playback instead of leaving it running unseen.
			try {
				d.getMediaSessionCallback().onStop();
			} catch (Exception ex) {
				Log.e(ex, "Failed to stop playback");
			}
		}
		d.onBackPressed();
	}

	/** Puts the knob focus on the first main-menu tile so it can be moved right away. */
	void focusFirstTile() {
		if (stopped || (root == null)) return;
		View focused = root.findFocus();
		if ((focused != null) && (focused.getParent() instanceof androidx.recyclerview.widget.RecyclerView)) {
			return;
		}
		androidx.recyclerview.widget.RecyclerView list = findList(root);
		View first = null;
		if ((list != null) && (list.getChildCount() > 0)) first = list.getChildAt(0);
		if (first == null) first = FocusFinder.getInstance().findNextFocus(root, null, View.FOCUS_DOWN);
		if (first != null) first.requestFocusFromTouch();
	}

	@Nullable
	private static androidx.recyclerview.widget.RecyclerView findList(View v) {
		if ((v instanceof androidx.recyclerview.widget.RecyclerView r) && r.isShown()) return r;
		if (v instanceof ViewGroup g) {
			for (int i = 0, n = g.getChildCount(); i < n; i++) {
				androidx.recyclerview.widget.RecyclerView r = findList(g.getChildAt(i));
				if (r != null) return r;
			}
		}
		return null;
	}

	void goHome() {
		MainActivityDelegate d = delegate.peek();
		if (d == null) return;
		d.showMainMenu();
		handler.postDelayed(this::focusFirstTile, 300);
	}

	void injectTouch(MotionEvent e) {
		try {
			presentation.dispatchTouchEvent(e);
		} catch (Exception ex) {
			Log.e(ex, "Failed to inject touch event");
		}
	}

	void injectKey(int keyCode) {
		injectKey(keyCode, 0);
	}

	/**
	 * Sends a key to the UI. Keys injected this way bypass the window's own focus navigation, so
	 * arrows, Tab and OK that nothing consumes are turned into focus moves and clicks here.
	 */
	void injectKey(int keyCode, int meta) {
		try {
			long t = SystemClock.uptimeMillis();
			KeyEvent down = new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0, meta);
			KeyEvent up = new KeyEvent(t, t + 10, KeyEvent.ACTION_UP, keyCode, 0, meta);
			boolean handled = presentation.dispatchKeyEvent(down);
			handled |= presentation.dispatchKeyEvent(up);
			if (handled) return;

			Window w = presentation.getWindow();
			if (w == null) return;
			View decor = w.getDecorView();
			View focused = decor.findFocus();

			if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER) || (keyCode == KeyEvent.KEYCODE_ENTER)) {
				if (focused != null) focused.performClick();
				return;
			}

			int dir;
			switch (keyCode) {
				case KeyEvent.KEYCODE_DPAD_UP -> dir = View.FOCUS_UP;
				case KeyEvent.KEYCODE_DPAD_DOWN -> dir = View.FOCUS_DOWN;
				case KeyEvent.KEYCODE_DPAD_LEFT -> dir = View.FOCUS_LEFT;
				case KeyEvent.KEYCODE_DPAD_RIGHT -> dir = View.FOCUS_RIGHT;
				case KeyEvent.KEYCODE_TAB ->
						dir = ((meta & KeyEvent.META_SHIFT_ON) != 0) ? View.FOCUS_BACKWARD : View.FOCUS_FORWARD;
				default -> {
					return;
				}
			}

			View next;
			if ((focused == null) && (decor instanceof ViewGroup g)) {
				next = FocusFinder.getInstance().findNextFocus(g, null,
						(dir == View.FOCUS_BACKWARD) ? View.FOCUS_UP : View.FOCUS_DOWN);
			} else {
				next = (focused == null) ? null : focused.focusSearch(dir);
			}
			if (next != null) next.requestFocusFromTouch();
		} catch (Exception ex) {
			Log.e(ex, "Failed to inject key event");
		}
	}

	/** Temporary on-screen readout of the raw input the car sends, for tuning knob controls. */
	void showInputDebug(String text) {
		if (root == null) return;
		if (debugView == null) {
			debugView = new TextView(this);
			debugView.setTextColor(0xFF000000);
			debugView.setBackgroundColor(0xE6E5A00D);
			debugView.setTextSize(16);
			int p = (int) (8 * getResources().getDisplayMetrics().density);
			debugView.setPadding(p, p / 2, p, p / 2);
			FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
					ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
					Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
			lp.bottomMargin = p * 2;
			root.addView(debugView, lp);
		}
		debugView.setText(text);
		debugView.setVisibility(View.VISIBLE);
		debugView.bringToFront();
		handler.removeCallbacks(hideDebug);
		handler.postDelayed(hideDebug, 4000);
	}

	private final Runnable hideDebug = () -> {
		if (debugView != null) debugView.setVisibility(View.GONE);
	};

	// ---- FermataActivity / AppActivity ----

	@NonNull
	@Override
	public FutureSupplier<MainActivityDelegate> getActivityDelegate() {
		return delegate;
	}

	@Override
	public Window getWindow() {
		return presentation.getWindow();
	}

	@Override
	public View getCurrentFocus() {
		return presentation.getCurrentFocus();
	}

	@NonNull
	@Override
	public FragmentManager getSupportFragmentManager() {
		return fragments.getSupportFragmentManager();
	}

	@Override
	public void setContentView(int layoutResID) {
		View content = LayoutInflater.from(this).inflate(layoutResID, root, false);
		View dbg = debugView;
		root.removeAllViews();
		root.addView(content);
		if (dbg != null) root.addView(dbg);
	}

	@SuppressWarnings("unchecked")
	@Override
	public <T extends View> T findViewById(int id) {
		return (T) presentation.findViewById(id);
	}

	@Override
	public void recreate() {
		Log.i("recreate() ignored on the car display");
	}

	@Override
	public void finish() {
		Log.i("finish() ignored on the car display");
	}

	@Override
	public boolean isFinishing() {
		return stopped;
	}

	@Override
	public void startActivity(Intent intent, @Nullable Bundle options) {
		intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
		getApplicationContext().startActivity(intent, options);
	}

	@Override
	public FutureSupplier<Intent> startActivityForResult(Supplier<Intent> intent) {
		return failed(new UnsupportedOperationException());
	}

	@Override
	public FutureSupplier<int[]> checkPermissions(String... perms) {
		int[] result = new int[perms.length];
		for (int i = 0; i < perms.length; i++) {
			result[i] = (ContextCompat.checkSelfPermission(this, perms[i]) == PERMISSION_GRANTED)
					? PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
		}
		return completed(result);
	}

	@Override
	public Intent getIntent() {
		return new Intent();
	}

	@Override
	public boolean isCarActivity() {
		return true;
	}

	@Override
	public void setRequestedOrientation(int requestedOrientation) {
	}

	private final class Host extends FragmentHostCallback<PlayFsHost> {
		Host() {
			super(PlayFsHost.this, handler, 0);
		}

		@Override
		public PlayFsHost onGetHost() {
			return PlayFsHost.this;
		}

		@NonNull
		@Override
		public LayoutInflater onGetLayoutInflater() {
			return LayoutInflater.from(PlayFsHost.this).cloneInContext(PlayFsHost.this);
		}

		@Nullable
		@Override
		public View onFindViewById(int id) {
			return presentation.findViewById(id);
		}

		@Override
		public boolean onHasView() {
			Window w = presentation.getWindow();
			return (w != null) && (w.peekDecorView() != null);
		}
	}
}
