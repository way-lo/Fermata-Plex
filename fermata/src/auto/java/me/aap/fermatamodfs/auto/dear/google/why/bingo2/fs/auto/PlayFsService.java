package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.auto;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.support.v4.media.session.PlaybackStateCompat;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Surface;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.car.app.AppManager;
import androidx.car.app.CarAppService;
import androidx.car.app.CarContext;
import androidx.car.app.CarToast;
import androidx.car.app.Screen;
import androidx.car.app.ScreenManager;
import androidx.car.app.Session;
import androidx.car.app.SessionInfo;
import androidx.car.app.SurfaceCallback;
import androidx.car.app.SurfaceContainer;
import androidx.car.app.constraints.ConstraintManager;
import androidx.car.app.model.Action;
import androidx.car.app.model.ActionStrip;
import androidx.car.app.model.CarColor;
import androidx.car.app.model.CarIcon;
import androidx.car.app.model.GridItem;
import androidx.car.app.model.GridTemplate;
import androidx.car.app.model.ItemList;
import androidx.car.app.model.ListTemplate;
import androidx.car.app.model.Row;
import androidx.car.app.model.Template;
import androidx.car.app.navigation.model.NavigationTemplate;
import androidx.car.app.validation.HostValidator;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.IconCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.R;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.AddonManager;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.MediaLibAddon;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.engine.MediaEngine;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.DefaultMediaLib;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.BrowsableItem;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.Item;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.PlayableItem;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.pref.MediaPrefs;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.service.FermataMediaServiceConnection;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.service.MediaSessionCallback;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.function.Cancellable;
import me.aap.utils.log.Log;

/**
 * "FS Fermata Play": Fermata in the car with Android Auto's own screens.
 * <p>
 * Browsing uses Android Auto's grid and list templates, so the car's knob, touch screen and Back
 * button work natively and Android Auto draws the selection highlight. The car screen surface is
 * used only for the picture: video is rendered straight onto it while the playback screen is open.
 */
public class PlayFsService extends CarAppService {
	private static final int WHITE = Color.WHITE;
	private static final int PLEX_ORANGE = 0xFFE5A00D;

	@NonNull
	@Override
	public HostValidator createHostValidator() {
		return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
	}

	@NonNull
	@Override
	public Session onCreateSession(@NonNull SessionInfo sessionInfo) {
		return new FsSession();
	}

	// ---------------------------------------------------------------------------------------------
	// Session: owns the media service connection and the car screen surface.
	// ---------------------------------------------------------------------------------------------

	static final class FsSession extends Session
			implements SurfaceCallback, DefaultLifecycleObserver, VideoMotionGuard.Listener {
		final FutureSupplier<FermataMediaServiceConnection> conn =
				FermataMediaServiceConnection.connect(null);
		@Nullable
		private SurfaceContainer sc;
		@Nullable
		PlayScreen play;
		private boolean guarded;
		private Cancellable speed = Cancellable.CANCELED;
		@Nullable
		private Surface attachedSurface;
		@Nullable
		private MediaEngine attachedEngine;

		FsSession() {
			getLifecycle().addObserver(this);
		}

		@NonNull
		@Override
		public Screen onCreateScreen(@NonNull Intent intent) {
			CarContext ctx = getCarContext();
			ctx.getCarService(AppManager.class).setSurfaceCallback(this);
			try {
				speed = VideoMotionGuard.addSpeedListener(ctx, this);
			} catch (Throwable err) {
				Log.e(err, "FS Play: speed listener unavailable");
			}
			return new HomeScreen(this);
		}

		@Override
		public void onDestroy(@NonNull LifecycleOwner owner) {
			speed.cancel();
			detachVideo();
			FermataMediaServiceConnection c = conn.peek();
			if (c != null) c.disconnect();
		}

		@Nullable
		MediaSessionCallback cb() {
			FermataMediaServiceConnection c = conn.peek();
			return (c == null) ? null : c.getMediaSessionCallback();
		}

		void play(@NonNull Screen from, @NonNull PlayableItem i) {
			MediaSessionCallback cb = cb();
			if (cb == null) return;

			if (i.equals(cb.getCurrentItem())) {
				if (cb.getPlaybackState().getState() == PlaybackStateCompat.STATE_PAUSED) cb.onPlay();
			} else {
				detachVideo();
				cb.playItem(i, -1);
			}

			from.getScreenManager().push(new PlayScreen(this));
		}

		// ---- surface ----

		@Override
		public void onSurfaceAvailable(@NonNull SurfaceContainer sc) {
			Log.i("FS Play surface: ", sc.getWidth(), "x", sc.getHeight(), " dpi=", sc.getDpi());
			this.sc = sc;
			attachedSurface = null;
			attachedEngine = null;
			updateSurface();
		}

		@Override
		public void onSurfaceDestroyed(@NonNull SurfaceContainer sc) {
			detachVideo();
			this.sc = null;
		}

		@Override
		public void onVideoMotionGuardChanged(boolean guarded) {
			this.guarded = guarded;
			updateSurface();
			PlayScreen p = play;
			if (p != null) p.invalidate();
		}

		/** Puts the right thing on the car screen surface: the video, or a now-playing card. */
		void updateSurface() {
			SurfaceContainer c = sc;
			MediaSessionCallback cb = cb();

			if ((play == null) || (c == null) || (c.getSurface() == null) || (cb == null)) {
				detachVideo();
				return;
			}

			if (guarded) {
				detachVideo();
				VideoMotionGuard.drawGuard(getCarContext(), c);
				return;
			}

			PlayableItem i = cb.getCurrentItem();

			if ((i != null) && i.isVideo()) {
				MediaEngine eng = cb.getEngine();
				if ((attachedSurface != c.getSurface()) || (eng == null) || (eng != attachedEngine)) {
					cb.setExternalSurface(c.getSurface(), c.getWidth(), c.getHeight());
					attachedSurface = c.getSurface();
					attachedEngine = eng;
				}
			} else {
				detachVideo();
				drawCard(c, (i == null) ? getCarContext().getString(R.string.loading) : i.getName());
			}
		}

		/** Re-applies the surface so the engine picks up a changed video scale. */
		void reapplySurface() {
			attachedSurface = null;
			attachedEngine = null;
			updateSurface();
		}

		void detachVideo() {
			if (attachedSurface == null) return;
			attachedSurface = null;
			attachedEngine = null;
			MediaSessionCallback cb = cb();
			if (cb != null) cb.setExternalSurface(null, 0, 0);
		}

		private static void drawCard(SurfaceContainer sc, String title) {
			Surface s = sc.getSurface();
			if (s == null) return;
			Canvas c = null;
			try {
				c = s.lockCanvas(null);
				c.drawColor(Color.BLACK);
				int w = c.getWidth();
				int h = c.getHeight();
				TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
				tp.setColor(WHITE);
				tp.setTextSize(Math.max(24, h / 14f));
				tp.setFakeBoldText(true);
				String text = TextUtils.isEmpty(title) ? "" : title;
				int width = (int) (w * 0.8f);
				StaticLayout l = StaticLayout.Builder.obtain(text, 0, text.length(), tp, width)
						.setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(3)
						.setEllipsize(TextUtils.TruncateAt.END).build();
				c.save();
				c.translate((w - width) / 2f, (h - l.getHeight()) / 2f);
				l.draw(c);
				c.restore();
			} catch (Throwable err) {
				Log.d("FS Play: couldn't draw on the car surface: ", err);
			} finally {
				if (c != null) {
					try {
						s.unlockCanvasAndPost(c);
					} catch (Throwable ignore) {
					}
				}
			}
		}
	}

	// ---------------------------------------------------------------------------------------------
	// Home: a grid of tiles (Continue, add-ons such as Plex and TV, Folders, Favorites, Playlists).
	// ---------------------------------------------------------------------------------------------

	static final class HomeScreen extends Screen {
		private final FsSession s;
		@Nullable
		private List<Item> items;
		@Nullable
		private PlayableItem last;

		HomeScreen(FsSession s) {
			super(s.getCarContext());
			this.s = s;
			load();
		}

		private void load() {
			s.conn.main().onCompletion((c, err) -> {
				MediaSessionCallback cb = (c == null) ? null : c.getMediaSessionCallback();
				if (cb == null) {
					if (err != null) Log.e(err, "FS Play: media service unavailable");
					items = Collections.emptyList();
					invalidate();
					return;
				}

				DefaultMediaLib lib = (DefaultMediaLib) cb.getMediaLib();
				List<Item> list = new ArrayList<>();
				for (MediaLibAddon a : AddonManager.get().getAddons(MediaLibAddon.class)) {
					try {
						if (!a.isRootItemVisible()) continue;
						Item r = a.getRootItem(lib);
						if (r != null) list.add(r);
					} catch (Throwable ex) {
						Log.e(ex, "FS Play: add-on root failed: ", a);
					}
				}
				list.add(lib.getFolders());
				list.add(lib.getFavorites());
				list.add(lib.getPlaylists());

				lib.getLastPlayedItem().main().onCompletion((li, err2) -> {
					last = li;
					items = list;
					invalidate();
				});
			});
		}

		@NonNull
		@Override
		public Template onGetTemplate() {
			Context ctx = getCarContext();
			GridTemplate.Builder b = new GridTemplate.Builder()
					.setTitle(ctx.getString(R.string.app_name_auto)).setHeaderAction(Action.APP_ICON);
			List<Item> items = this.items;
			if (items == null) return b.setLoading(true).build();

			int max = limit(ctx, ConstraintManager.CONTENT_LIMIT_TYPE_GRID, 18);
			ItemList.Builder l = new ItemList.Builder();
			int n = 0;

			PlayableItem last = this.last;
			if (last != null) {
				l.addItem(tile(ctx, ctx.getString(R.string.fs_play_continue), R.drawable.play, WHITE,
						() -> s.play(this, last)));
				n++;
			}

			for (Item i : items) {
				if (n++ >= max) break;
				int color = (i.getIcon() == R.drawable.plex) ? PLEX_ORANGE : WHITE;
				l.addItem(tile(ctx, title(i), i.getIcon(), color, () -> open(this, s, i)));
			}

			l.setNoItemsMessage(ctx.getString(R.string.fs_play_empty));
			return b.setSingleList(l.build()).build();
		}

		private static GridItem tile(Context ctx, String title, @DrawableRes int icon, int color,
																 Runnable onClick) {
			return new GridItem.Builder().setTitle(title)
					.setImage(icon(ctx, icon, color), GridItem.IMAGE_TYPE_LARGE)
					.setOnClickListener(onClick::run).build();
		}
	}

	static void open(Screen from, FsSession s, Item i) {
		if (i instanceof BrowsableItem) {
			List<Level> path = new ArrayList<>(1);
			path.add(new Level((BrowsableItem) i, 0));
			from.getScreenManager().push(new BrowseScreen(s, path));
		} else if (i instanceof PlayableItem) {
			s.play(from, (PlayableItem) i);
		}
	}

	// ---------------------------------------------------------------------------------------------
	// Browse: one Android Auto list per folder. Going into a folder replaces this screen instead of
	// stacking a new one, so deep libraries (Plex shows > seasons > episodes) never hit Android
	// Auto's limit on how many screens a task may stack. Back goes up one folder (or one page).
	// ---------------------------------------------------------------------------------------------

	static final class Level {
		final BrowsableItem dir;
		final int page;

		Level(BrowsableItem dir, int page) {
			this.dir = dir;
			this.page = page;
		}
	}

	static final class BrowseScreen extends Screen {
		private final FsSession s;
		private final List<Level> path;
		@Nullable
		private List<Item> children;
		private boolean failed;

		BrowseScreen(FsSession s, List<Level> path) {
			super(s.getCarContext());
			this.s = s;
			this.path = path;
			getCarContext().getOnBackPressedDispatcher().addCallback(this,
					new OnBackPressedCallback(true) {
						@Override
						public void handleOnBackPressed() {
							back();
						}
					});
			load();
		}

		private Level level() {
			return path.get(path.size() - 1);
		}

		private void load() {
			level().dir.<Item>getChildren().main().onCompletion((list, err) -> {
				if (err != null) {
					Log.e(err, "FS Play: failed to load ", level().dir);
					failed = true;
				}
				children = (list == null) ? Collections.emptyList() : list;
				invalidate();
			});
		}

		private void back() {
			Level l = level();
			if (l.page > 0) {
				List<Level> p = new ArrayList<>(path);
				p.set(p.size() - 1, new Level(l.dir, l.page - 1));
				replace(p);
			} else if (path.size() > 1) {
				replace(new ArrayList<>(path.subList(0, path.size() - 1)));
			} else {
				getScreenManager().pop();
			}
		}

		private void enter(BrowsableItem dir) {
			Level l = level();
			List<Level> p = new ArrayList<>(path.size() + 1);
			p.addAll(path);
			p.set(p.size() - 1, new Level(l.dir, l.page));
			p.add(new Level(dir, 0));
			replace(p);
		}

		private void nextPage() {
			Level l = level();
			List<Level> p = new ArrayList<>(path);
			p.set(p.size() - 1, new Level(l.dir, l.page + 1));
			replace(p);
		}

		private void replace(List<Level> p) {
			ScreenManager sm = getScreenManager();
			sm.push(new BrowseScreen(s, p));
			sm.remove(this);
		}

		@NonNull
		@Override
		public Template onGetTemplate() {
			Context ctx = getCarContext();
			Level lvl = level();
			List<Item> children = this.children;
			ListTemplate.Builder b = new ListTemplate.Builder().setHeaderAction(Action.BACK);

			if (children == null) return b.setTitle(title(lvl.dir)).setLoading(true).build();

			int limit = limit(ctx, ConstraintManager.CONTENT_LIMIT_TYPE_LIST, 100);
			boolean paged = children.size() > limit;
			int per = paged ? Math.max(1, limit - 1) : limit;
			int pages = paged ? (children.size() + per - 1) / per : 1;
			int page = Math.min(lvl.page, pages - 1);
			int start = page * per;
			int end = Math.min(start + per, children.size());

			b.setTitle(paged ? title(lvl.dir) + " (" + (page + 1) + "/" + pages + ")" : title(lvl.dir));

			MediaSessionCallback cb = s.cb();
			PlayableItem current = (cb == null) ? null : cb.getCurrentItem();
			ItemList.Builder l = new ItemList.Builder();

			for (int idx = start; idx < end; idx++) {
				Item i = children.get(idx);
				Row.Builder r = new Row.Builder().setTitle(title(i))
						.setImage(icon(ctx, i.getIcon(), WHITE));
				if (i instanceof BrowsableItem) {
					BrowsableItem dir = (BrowsableItem) i;
					r.setBrowsable(true).setOnClickListener(() -> enter(dir));
				} else if (i instanceof PlayableItem) {
					PlayableItem pi = (PlayableItem) i;
					if (pi.equals(current)) r.addText(ctx.getString(R.string.current_track));
					r.setOnClickListener(() -> s.play(this, pi));
				} else {
					continue;
				}
				l.addItem(r.build());
			}

			if (end < children.size()) {
				l.addItem(new Row.Builder().setTitle(ctx.getString(R.string.fs_play_next_page))
						.addText((page + 2) + " / " + pages).setBrowsable(true)
						.setOnClickListener(this::nextPage).build());
			}

			l.setNoItemsMessage(ctx.getString(failed ? R.string.fs_play_load_failed :
					R.string.fs_play_empty));
			return b.setSingleList(l.build()).build();
		}
	}

	// ---------------------------------------------------------------------------------------------
	// Playback: the video fills the car screen; Android Auto's own buttons control playback.
	// Back (or Stop) stops playback and returns to the list.
	// ---------------------------------------------------------------------------------------------

	static final class PlayScreen extends Screen
			implements DefaultLifecycleObserver, MediaSessionCallback.Listener {
		private final FsSession s;
		private boolean playing;

		PlayScreen(FsSession s) {
			super(s.getCarContext());
			this.s = s;
			getLifecycle().addObserver(this);
			getCarContext().getOnBackPressedDispatcher().addCallback(this,
					new OnBackPressedCallback(true) {
						@Override
						public void handleOnBackPressed() {
							stopAndClose();
						}
					});
		}

		@Override
		public void onStart(@NonNull LifecycleOwner owner) {
			s.play = this;
			MediaSessionCallback cb = s.cb();
			if (cb != null) {
				cb.addBroadcastListener(this);
				playing = cb.isPlaying();
			}
			s.updateSurface();
		}

		@Override
		public void onStop(@NonNull LifecycleOwner owner) {
			MediaSessionCallback cb = s.cb();
			if (cb != null) cb.removeBroadcastListener(this);
			if (s.play == this) s.play = null;
			s.updateSurface();
		}

		@Override
		public void onPlaybackStateChanged(MediaSessionCallback cb, PlaybackStateCompat state) {
			boolean p = state.getState() == PlaybackStateCompat.STATE_PLAYING;
			if (p != playing) {
				playing = p;
				invalidate();
			}
			s.updateSurface();
		}

		private void stopAndClose() {
			MediaSessionCallback cb = s.cb();
			s.detachVideo();
			if (cb != null) cb.onStop();
			getScreenManager().pop();
		}

		private void playPause() {
			MediaSessionCallback cb = s.cb();
			if (cb == null) return;
			if (cb.isPlaying()) cb.onPause();
			else cb.onPlay();
		}

		private void rewind() {
			MediaSessionCallback cb = s.cb();
			if (cb != null) cb.onRewind();
		}

		private void fastForward() {
			MediaSessionCallback cb = s.cb();
			if (cb != null) cb.onFastForward();
		}

		private void cycleScale() {
			MediaSessionCallback cb = s.cb();
			PlayableItem i = (cb == null) ? null : cb.getCurrentItem();
			if ((i == null) || !i.isVideo()) return;
			int next;
			int msg;
			switch (i.getPrefs().getVideoScalePref()) {
				case MediaPrefs.SCALE_16_9:
					next = MediaPrefs.SCALE_FILL;
					msg = R.string.fs_play_scale_fill;
					break;
				case MediaPrefs.SCALE_FILL:
					next = MediaPrefs.SCALE_BEST;
					msg = R.string.fs_play_scale_best;
					break;
				default:
					next = MediaPrefs.SCALE_16_9;
					msg = R.string.fs_play_scale_16_9;
			}
			i.getPrefs().setVideoScalePref(next);
			s.reapplySurface();
			CarToast.makeText(getCarContext(), msg, CarToast.LENGTH_SHORT).show();
		}

		@NonNull
		@Override
		public Template onGetTemplate() {
			Context ctx = getCarContext();
			ActionStrip controls = new ActionStrip.Builder()
					.addAction(button(ctx, playing ? R.drawable.pause : R.drawable.play, this::playPause))
					.addAction(button(ctx, R.drawable.rw, this::rewind))
					.addAction(button(ctx, R.drawable.ff, this::fastForward))
					.addAction(button(ctx, R.drawable.stop, this::stopAndClose))
					.build();
			ActionStrip map = new ActionStrip.Builder()
					.addAction(button(ctx, R.drawable.fs_play_scale, this::cycleScale))
					.build();
			return new NavigationTemplate.Builder().setActionStrip(controls).setMapActionStrip(map)
					.setBackgroundColor(CarColor.createCustom(Color.BLACK, Color.BLACK)).build();
		}

		private static Action button(Context ctx, @DrawableRes int icon, Runnable onClick) {
			return new Action.Builder().setIcon(icon(ctx, icon, WHITE))
					.setOnClickListener(onClick::run).build();
		}
	}

	// ---------------------------------------------------------------------------------------------
	// Helpers
	// ---------------------------------------------------------------------------------------------

	static String title(Item i) {
		String n = null;
		try {
			n = i.getName();
		} catch (Throwable ignore) {
		}
		return TextUtils.isEmpty(n) ? "…" : n;
	}

	static int limit(Context ctx, int type, int dflt) {
		try {
			int l = ((CarContext) ctx).getCarService(ConstraintManager.class).getContentLimit(type);
			return (l > 0) ? Math.min(l, dflt) : dflt;
		} catch (Throwable err) {
			return dflt;
		}
	}

	private static final Map<Long, CarIcon> icons = new HashMap<>();

	/** Renders a (monochrome) drawable into a tinted bitmap so it shows up on Android Auto's dark UI. */
	static CarIcon icon(Context ctx, @DrawableRes int res, int color) {
		long key = (((long) res) << 32) | (color & 0xFFFFFFFFL);
		CarIcon cached = icons.get(key);
		if (cached != null) return cached;
		CarIcon icon;
		try {
			Drawable d = ContextCompat.getDrawable(ctx, res);
			if (d == null) return CarIcon.APP_ICON;
			d = d.mutate();
			d.setTint(color);
			int size = 128;
			Bitmap bm = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
			Canvas c = new Canvas(bm);
			d.setBounds(0, 0, size, size);
			d.draw(c);
			icon = new CarIcon.Builder(IconCompat.createWithBitmap(bm)).build();
		} catch (Throwable err) {
			Log.e(err, "FS Play: icon failed: ", res);
			icon = CarIcon.APP_ICON;
		}
		icons.put(key, icon);
		return icon;
	}
}
