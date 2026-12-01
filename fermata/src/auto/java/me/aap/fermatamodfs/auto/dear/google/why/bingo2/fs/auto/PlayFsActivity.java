package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.auto;

import static me.aap.utils.async.Completed.completed;
import static me.aap.utils.ui.UiUtils.showAlert;

import android.content.Context;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.AddonInfo;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.AddonManager;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.service.FermataMediaServiceConnection;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.activity.FermataActivity;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.activity.MainActivityDelegate;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.log.Log;
import me.aap.utils.ui.activity.AppActivity;
import me.aap.utils.ui.activity.SplitCompatActivityBase;

import com.google.android.play.core.splitcompat.SplitCompat;

/**
 * The full Fermata UI, running on a private virtual display whose output is the Android Auto
 * navigation surface provided by {@link PlayFsService}. Input from the car is injected by the
 * service through {@link #injectTouch} and {@link #injectKey}.
 */
public class PlayFsActivity extends SplitCompatActivityBase
		implements FermataActivity, AddonManager.Listener {
	private static FermataMediaServiceConnection service;
	@Nullable
	private static PlayFsActivity instance;
	@Nullable
	private static Rect contentInsets;

	@Nullable
	static PlayFsActivity getInstance() {
		return instance;
	}

	/** Insets (in surface pixels) covered by Android Auto's own buttons. */
	static void setContentInsets(@Nullable Rect insets) {
		contentInsets = insets;
		PlayFsActivity a = instance;
		if (a != null) a.applyInsets();
	}

	@Override
	protected FutureSupplier<MainActivityDelegate> createDelegate(AppActivity a) {
		FermataMediaServiceConnection s = service;
		if ((s != null) && s.isConnected()) {
			return completed(new MainActivityDelegate(a, s.createBinder()));
		}
		return FermataMediaServiceConnection.connect(a).map(c -> {
			service = c;
			return new MainActivityDelegate(a, c.createBinder());
		}).onFailure(err -> showAlert(getContext(), String.valueOf(err)));
	}

	@Override
	protected void attachBaseContext(Context base) {
		MainActivityDelegate.attachBaseContext(base);
		super.attachBaseContext(base);
	}

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		MainActivityDelegate.setTheme(this, true);
		super.onCreate(savedInstanceState);
		instance = this;
		AddonManager.get().addBroadcastListener(this);
		Log.i("PlayFsActivity created on display ", getWindowManager().getDefaultDisplay().getDisplayId());
		applyInsets();
	}

	@Override
	protected void onDestroy() {
		AddonManager.get().removeBroadcastListener(this);
		if (instance == this) instance = null;
		super.onDestroy();
	}

	@Override
	public void finish() {
		FermataMediaServiceConnection s = service;
		service = null;
		if (s != null) s.disconnect();
		super.finish();
	}

	@Override
	public void onBackPressed() {
		getActivityDelegate().onSuccess(MainActivityDelegate::onBackPressed);
	}

	@Override
	public boolean isCarActivity() {
		return true;
	}

	@SuppressWarnings("unchecked")
	@NonNull
	@Override
	public FutureSupplier<MainActivityDelegate> getActivityDelegate() {
		return (FutureSupplier<MainActivityDelegate>) super.getActivityDelegate();
	}

	@Override
	public void onAddonChanged(AddonManager mgr, AddonInfo info, boolean installed) {
		SplitCompat.installActivity(this);
	}

	void injectTouch(MotionEvent e) {
		try {
			dispatchTouchEvent(e);
		} catch (Exception ex) {
			Log.e(ex, "Failed to inject touch event");
		}
	}

	void injectKey(int keyCode) {
		injectKey(keyCode, 0);
	}

	void injectKey(int keyCode, int meta) {
		try {
			long t = android.os.SystemClock.uptimeMillis();
			dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0, meta));
			dispatchKeyEvent(new KeyEvent(t, t + 10, KeyEvent.ACTION_UP, keyCode, 0, meta));
		} catch (Exception ex) {
			Log.e(ex, "Failed to inject key event");
		}
	}

	boolean isAtHome() {
		MainActivityDelegate d = getActivityDelegate().peek();
		if (d == null) return true;
		me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.view.BodyLayout b = d.getBody();
		if ((b != null) && (b.isVideoMode() || b.isRadioMode())) return false;
		return d.isHomeFragmentActive();
	}

	@Nullable
	private android.widget.TextView debugView;
	private final Runnable hideDebug = () -> {
		if (debugView != null) debugView.setVisibility(View.GONE);
	};

	/** Temporary on-screen readout of the raw input the car sends, for tuning knob controls. */
	void showInputDebug(String text) {
		if (debugView == null) {
			debugView = new android.widget.TextView(this);
			debugView.setTextColor(0xFF000000);
			debugView.setBackgroundColor(0xE6E5A00D);
			debugView.setTextSize(16);
			int p = (int) (8 * getResources().getDisplayMetrics().density);
			debugView.setPadding(p, p / 2, p, p / 2);
			android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
					android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
					android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
					android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
			lp.bottomMargin = p * 2;
			addContentView(debugView, lp);
		}
		debugView.setText(text);
		debugView.setVisibility(View.VISIBLE);
		debugView.bringToFront();
		debugView.removeCallbacks(hideDebug);
		debugView.postDelayed(hideDebug, 4000);
	}

	void goHome() {
		getActivityDelegate().onSuccess(MainActivityDelegate::showMainMenu);
	}

	private void applyInsets() {
		Rect r = contentInsets;
		View root = findViewById(android.R.id.content);
		if (root == null) return;
		if (r == null) root.setPadding(0, 0, 0, 0);
		else root.setPadding(r.left, r.top, r.right, r.bottom);
	}
}
