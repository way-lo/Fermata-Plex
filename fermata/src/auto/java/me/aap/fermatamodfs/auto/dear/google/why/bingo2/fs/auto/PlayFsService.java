package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.auto;

import android.content.Context;
import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.StringRes;
import java.io.File;
import java.util.Comparator;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.IntentPlayable;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.fragment.LocalMediaScanner;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.support.v4.media.session.PlaybackStateCompat;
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
		/** The video last put on the surface; a different one gets a Loading card first. */
		@Nullable
		private PlayableItem attachedItem;
		/** An item we've asked to play that hasn't shown its first picture yet. */
		@Nullable
		private PlayableItem pending;
		@Nullable
		private String cardKey;
		/** The item whose playback failed; its error card stays until something else is played. */
		@Nullable
		private PlayableItem failed;
		private int cardToken;
		private final Handler handler = new Handler(Looper.getMainLooper());

		FsSession() {
			getLifecycle().addObserver(this);
			// Keep the car on this app's audio between items and after stopping, instead of letting
			// it fall back to its own radio.
			conn.main().onCompletion((c, err) -> {
				MediaSessionCallback cb = (c == null) ? null : c.getMediaSessionCallback();
				if ((cb != null) && getLifecycle().getCurrentState().isAtLeast(
						androidx.lifecycle.Lifecycle.State.CREATED)) {
					cb.setKeepAudioFocus(true);
				}
			});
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
			MediaSessionCallback cb = cb();
			if (cb != null) cb.setKeepAudioFocus(false);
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

			boolean retry = i.equals(failed);
			failed = null;

			if (!retry && i.equals(cb.getCurrentItem())) {
				pending = null;
				if (cb.getPlaybackState().getState() == PlaybackStateCompat.STATE_PAUSED) cb.onPlay();
			} else {
				pending = i;
				detachVideo();
				cb.playItem(i, -1);
			}

			from.getScreenManager().push(new PlayScreen(this));
		}

		void next() {
			skip(true);
		}

		void prev() {
			skip(false);
		}

		/** Skips to the next/previous item in the current folder; a toast if there's none. */
		private void skip(boolean next) {
			MediaSessionCallback cb = cb();
			PlayableItem cur = (cb == null) ? null : cb.getCurrentItem();
			if (cur == null) cur = pending;
			if ((cb == null) || (cur == null)) return;
			PlayableItem from = cur;

			(next ? cb.getNextPlayable(from) : cb.getPrevPlayable(from)).main().onCompletion((n, err) -> {
				if (n == null) {
					CarToast.makeText(getCarContext(), next ? R.string.fs_play_no_next : R.string.fs_play_no_prev,
							CarToast.LENGTH_SHORT).show();
					return;
				}
				MediaSessionCallback c = cb();
				if (c == null) return;
				failed = null;
				pending = n;
				detachVideo();
				// Same path as auto-advance (build 30): stop fully, then play without a surface;
				// updateSurface() attaches it once the Loading card proves the surface is free.
				c.playItemFresh(n, -1);
				updateSurface();
			});
		}

		/** True when nothing is playing, loading or failed: e.g. the folder has finished. */
		boolean idle() {
			MediaSessionCallback cb = cb();
			return (cb == null) || ((pending == null) && (failed == null) && (cb.getCurrentItem() == null));
		}

		// ---- surface ----

		@Override
		public void onSurfaceAvailable(@NonNull SurfaceContainer sc) {
			Log.i("FS Play surface: ", sc.getWidth(), "x", sc.getHeight(), " dpi=", sc.getDpi());
			this.sc = sc;
			attachedSurface = null;
			attachedEngine = null;
			cardKey = null;
			updateSurface();
		}

		@Override
		public void onSurfaceDestroyed(@NonNull SurfaceContainer sc) {
			detachVideo();
			cardToken++;
			cardKey = null;
			this.sc = null;
		}

		@Override
		public void onVideoMotionGuardChanged(boolean guarded) {
			this.guarded = guarded;
			updateSurface();
		}

		// What the car screen surface should show, decided on every playback state change:
		//  - a video that's playing: the video itself;
		//  - a new item that's still loading (including a dead link that never starts):
		//    a "Loading..." card, so the previous video's last frame isn't left on screen;
		//  - a playback error: a "Can't play this" card;
		//  - audio (radio, music): a card with the station or track name;
		//  - video while the video-in-motion guard is on: a card saying so.

		/** Puts the right thing on the car screen surface (see above). */
		void updateSurface() {
			SurfaceContainer c = sc;
			MediaSessionCallback cb = cb();

			if ((play == null) || (c == null) || (c.getSurface() == null) || (cb == null)) {
				detachVideo();
				return;
			}

			Context ctx = getCarContext();
			PlayableItem cur = cb.getCurrentItem();
			int state = cb.getPlaybackState().getState();
			PlayableItem target = (pending != null) ? pending : cur;
			boolean isCurrent = (target != null) && target.equals(cur);
			String name = (target == null) ? "" : title(target);
			String loading = ctx.getString(R.string.loading);

			if (isCurrent && (state == PlaybackStateCompat.STATE_ERROR)) {
				// Playback stops right after an error, so remember it: otherwise the next state
				// change (stopped, no current item) would replace the message with a blank card.
				failed = target;
				pending = null;
			}

			if ((failed != null) && (pending == null)) {
				showCard(title(failed), ctx.getString(R.string.fs_play_cant_play), null);
			} else if ((target == null) || !target.isVideo()) {
				if (isCurrent) pending = null;
				boolean busy = (target != null) && (!isCurrent || (state == PlaybackStateCompat.STATE_BUFFERING) ||
						(state == PlaybackStateCompat.STATE_CONNECTING) ||
						(state == PlaybackStateCompat.STATE_NONE));
				showCard(name, busy ? loading : "", null);
			} else if (guarded) {
				showCard(name, ctx.getString(R.string.video_disabled_while_driving), null);
			} else if (!isCurrent) {
				showCard(name, loading, null);
			} else if ((pending != null) || !target.equals(attachedItem)) {
				// A freshly started video (picked, or the next one in the folder): blank out the
				// previous picture, then attach.
				pending = null;
				showCard(name, loading, this::attachVideo);
			} else {
				MediaEngine eng = cb.getEngine();
				if ((attachedSurface != c.getSurface()) || (eng == null) || (eng != attachedEngine)) {
					attachVideo();
				}
			}
		}

		private void attachVideo() {
			SurfaceContainer c = sc;
			MediaSessionCallback cb = cb();
			if ((play == null) || (c == null) || (c.getSurface() == null) || (cb == null)) return;
			cardToken++; // cancel any card still waiting to be drawn
			cardKey = null;
			cb.setExternalSurface(c.getSurface(), c.getWidth(), c.getHeight());
			attachedSurface = c.getSurface();
			attachedEngine = cb.getEngine();
			attachedItem = cb.getCurrentItem();
		}

		/**
		 * Draws a text card on the surface once the video engine has let go of it (drawing fails
		 * while it's still attached, so this retries for a couple of seconds), then runs then.
		 */
		private void showCard(String title, String status, @Nullable Runnable then) {
			detachVideo();
			String key = title + '\n' + status;

			if (key.equals(cardKey)) {
				if (then != null) then.run();
				return;
			}

			int token = ++cardToken;
			drawCard(token, key, title, status, then, 0);
		}

		private void drawCard(int token, String key, String title, String status,
													@Nullable Runnable then, int attempt) {
			if (token != cardToken) return;
			SurfaceContainer c = sc;
			if ((c == null) || (c.getSurface() == null)) return;

			if (SurfaceCard.draw(c.getSurface(), c.getWidth(), c.getHeight(), title, status)) {
				cardKey = key;
				if (then != null) then.run();
			} else if (attempt < 15) {
				handler.postDelayed(() -> drawCard(token, key, title, status, then, attempt + 1), 150);
			} else {
				Log.d("FS Play: gave up drawing card: ", title);
				if (then != null) then.run();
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
	}

	// ---------------------------------------------------------------------------------------------
	// Home: the same tiles as the phone's main menu (same names, icons and saved order), minus
	// Gallery and Settings, plus a "Continue" tile for the last played item.
	// ---------------------------------------------------------------------------------------------

	static final class Tile {
		final int id;
		final String label;
		@DrawableRes
		final int icon;
		final int color;
		final Runnable open;

		Tile(int id, String label, @DrawableRes int icon, int color, Runnable open) {
			this.id = id;
			this.label = label;
			this.icon = icon;
			this.color = color;
			this.open = open;
		}
	}

	static final class HomeScreen extends Screen {
		private static final String MENU_PREFS = "home_menu";
		private static final String PREF_CARD_ORDER = "card_order";
		private final FsSession s;
		@Nullable
		private List<Tile> tiles;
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
					tiles = Collections.emptyList();
					invalidate();
					return;
				}

				Context ctx = getCarContext();
				DefaultMediaLib lib = (DefaultMediaLib) cb.getMediaLib();
				List<Tile> list = new ArrayList<>();
				list.add(new Tile(R.id.folders_fragment, ctx.getString(R.string.folders),
						me.aap.utils.R.drawable.folder, WHITE, () -> browse(lib.getFolders())));
				list.add(new Tile(R.id.favorites_fragment, ctx.getString(R.string.favorites),
						R.drawable.favorite, WHITE, () -> browse(lib.getFavorites())));
				list.add(new Tile(R.id.playlists_fragment, ctx.getString(R.string.playlists),
						R.drawable.playlist, WHITE, () -> browse(lib.getPlaylists())));
				list.add(new Tile(R.id.video_gallery_fragment, ctx.getString(R.string.video_player),
						R.drawable.video_outline, WHITE, this::localVideos));

				for (MediaLibAddon a : AddonManager.get().getAddons(MediaLibAddon.class)) {
					try {
						if (!a.isRootItemVisible()) continue;
						Item root = a.getRootItem(lib);
						if (root == null) continue;
						int id = a.getAddonId();
						int color = (id == R.id.plex_fragment) ? PLEX_ORANGE : WHITE;
						list.add(new Tile(id, ctx.getString(a.getInfo().addonName), a.getInfo().icon,
								color, () -> open(this, s, root)));
					} catch (Throwable ex) {
						Log.e(ex, "FS Play: add-on root failed: ", a);
					}
				}

				// Folders, Favorites and Playlists only show up once they have something in them.
				BrowsableItem[] dirs = {lib.getFolders(), lib.getFavorites(), lib.getPlaylists()};
				int[] ids = {R.id.folders_fragment, R.id.favorites_fragment, R.id.playlists_fragment};
				dropEmpty(list, dirs, ids, 0, () -> {
					order(ctx, list);
					lib.getLastPlayedItem().main().onCompletion((li, err2) -> {
						last = li;
						tiles = list;
						invalidate();
					});
				});
			});
		}

		private static void dropEmpty(List<Tile> list, BrowsableItem[] dirs, int[] ids, int idx,
																	Runnable done) {
			if (idx == dirs.length) {
				done.run();
				return;
			}
			int id = ids[idx];
			dirs[idx].<Item>getUnsortedChildren().main().onCompletion((children, err) -> {
				if ((err == null) && ((children == null) || children.isEmpty())) {
					list.removeIf(t -> t.id == id);
				}
				dropEmpty(list, dirs, ids, idx + 1, done);
			});
		}

		/** Uses the order saved by the phone's main menu, else the phone's default order. */
		private static void order(Context ctx, List<Tile> list) {
			String saved = ctx.getSharedPreferences(MENU_PREFS, Context.MODE_PRIVATE)
					.getString(PREF_CARD_ORDER, null);
			List<Tile> original = new ArrayList<>(list);
			if ((saved != null) && !saved.isEmpty()) {
				String[] ids = saved.split(",");
				list.sort(Comparator.comparingInt(t -> {
					String v = String.valueOf(t.id);
					for (int i = 0; i < ids.length; i++) if (v.equals(ids[i])) return i;
					return ids.length + original.indexOf(t);
				}));
			} else {
				list.sort(Comparator.comparingInt(t -> {
					int p = priority(t.id);
					return (p >= 0) ? p : 100 + original.indexOf(t);
				}));
			}
		}

		private static int priority(int id) {
			if (id == R.id.plex_fragment) return 0;
			if (id == R.id.tv_fragment) return 1;
			if (id == R.id.radio_fragment) return 2;
			return -1;
		}

		private void browse(BrowsableItem dir) {
			open(this, s, dir);
		}

		private void localVideos() {
			List<Level<File>> path = new ArrayList<>(1);
			path.add(new Level<>(null, 0));
			getScreenManager().push(new LocalVideosScreen(s, path));
		}

		@NonNull
		@Override
		public Template onGetTemplate() {
			Context ctx = getCarContext();
			GridTemplate.Builder b = new GridTemplate.Builder()
					.setTitle(ctx.getString(R.string.app_name_auto)).setHeaderAction(Action.APP_ICON);
			List<Tile> tiles = this.tiles;
			if (tiles == null) return b.setLoading(true).build();

			int max = limit(ctx, ConstraintManager.CONTENT_LIMIT_TYPE_GRID, 18);
			ItemList.Builder l = new ItemList.Builder();
			int n = 0;

			PlayableItem last = this.last;
			if (last != null) {
				l.addItem(tile(ctx, ctx.getString(R.string.fs_play_continue), R.drawable.play, WHITE,
						() -> s.play(this, last)));
				n++;
			}

			for (Tile t : tiles) {
				if (n++ >= max) break;
				l.addItem(tile(ctx, t.label, t.icon, t.color, t.open));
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
		if (i instanceof PlayableItem) {
			s.play(from, (PlayableItem) i);
		} else if (i instanceof BrowsableItem) {
			List<Level<BrowsableItem>> path = new ArrayList<>(1);
			path.add(new Level<>((BrowsableItem) i, 0));
			from.getScreenManager().push(new BrowseScreen(s, path));
		}
	}

	// ---------------------------------------------------------------------------------------------
	// Lists: one Android Auto list per folder. Going into a folder replaces the list screen instead
	// of stacking a new one, so deep libraries (Plex shows > seasons > episodes) never hit Android
	// Auto's limit on how many screens a task may stack. Back goes up one page or one folder.
	// ---------------------------------------------------------------------------------------------

	static final class Level<N> {
		@Nullable
		final N node;
		final int page;

		Level(@Nullable N node, int page) {
			this.node = node;
			this.page = page;
		}
	}

	abstract static class PagedScreen<N, C> extends Screen {
		final FsSession s;
		final List<Level<N>> path;
		@Nullable
		private List<C> children;
		@StringRes
		private int emptyMsg = R.string.fs_play_empty;

		PagedScreen(FsSession s, List<Level<N>> path) {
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
		}

		Level<N> level() {
			return path.get(path.size() - 1);
		}

		@Nullable
		List<C> children() {
			return children;
		}

		/** Called once the children are loaded; must run on the main thread. */
		void setChildren(@Nullable List<C> children, @StringRes int emptyMsg) {
			this.children = (children == null) ? Collections.emptyList() : children;
			this.emptyMsg = emptyMsg;
			invalidate();
		}

		abstract String title(@Nullable N node);

		/** Returns null to skip this child. */
		@Nullable
		abstract Row row(Context ctx, C child);

		abstract PagedScreen<N, C> create(List<Level<N>> path);

		void back() {
			Level<N> l = level();
			if (l.page > 0) {
				List<Level<N>> p = new ArrayList<>(path);
				p.set(p.size() - 1, new Level<>(l.node, l.page - 1));
				replace(p);
			} else if (path.size() > 1) {
				replace(new ArrayList<>(path.subList(0, path.size() - 1)));
			} else {
				getScreenManager().pop();
			}
		}

		void enter(N node) {
			List<Level<N>> p = new ArrayList<>(path.size() + 1);
			p.addAll(path);
			p.add(new Level<>(node, 0));
			replace(p);
		}

		private void nextPage() {
			Level<N> l = level();
			List<Level<N>> p = new ArrayList<>(path);
			p.set(p.size() - 1, new Level<>(l.node, l.page + 1));
			replace(p);
		}

		private void replace(List<Level<N>> p) {
			ScreenManager sm = getScreenManager();
			sm.push(create(p));
			sm.remove(this);
		}

		@NonNull
		@Override
		public Template onGetTemplate() {
			Context ctx = getCarContext();
			Level<N> lvl = level();
			List<C> children = this.children;
			String title = title(lvl.node);
			ListTemplate.Builder b = new ListTemplate.Builder().setHeaderAction(Action.BACK);

			if (children == null) return b.setTitle(title).setLoading(true).build();

			int limit = limit(ctx, ConstraintManager.CONTENT_LIMIT_TYPE_LIST, 100);
			boolean paged = children.size() > limit;
			int per = paged ? Math.max(1, limit - 1) : limit;
			int pages = paged ? (children.size() + per - 1) / per : 1;
			int page = Math.min(lvl.page, pages - 1);
			int start = page * per;
			int end = Math.min(start + per, children.size());

			b.setTitle(paged ? title + " (" + (page + 1) + "/" + pages + ")" : title);
			ItemList.Builder l = new ItemList.Builder();

			for (int idx = start; idx < end; idx++) {
				Row r = row(ctx, children.get(idx));
				if (r != null) l.addItem(r);
			}

			if (end < children.size()) {
				l.addItem(new Row.Builder().setTitle(ctx.getString(R.string.fs_play_next_page))
						.addText((page + 2) + " / " + pages).setBrowsable(true)
						.setOnClickListener(this::nextPage).build());
			}

			l.setNoItemsMessage(ctx.getString(emptyMsg));
			return b.setSingleList(l.build()).build();
		}
	}

	/** Fermata's library: folders, favorites, playlists and add-ons (Plex, TV, Radio...). */
	static final class BrowseScreen extends PagedScreen<BrowsableItem, Item> {

		BrowseScreen(FsSession s, List<Level<BrowsableItem>> path) {
			super(s, path);
			BrowsableItem dir = level().node;
			if (dir == null) {
				setChildren(null, R.string.fs_play_empty);
				return;
			}
			dir.<Item>getChildren().main().onCompletion((list, err) -> {
				if (err != null) Log.e(err, "FS Play: failed to load ", dir);
				setChildren(list, (err != null) ? R.string.fs_play_load_failed : R.string.fs_play_empty);
			});
		}

		@Override
		String title(@Nullable BrowsableItem node) {
			return (node == null) ? "" : PlayFsService.title(node);
		}

		@Override
		PagedScreen<BrowsableItem, Item> create(List<Level<BrowsableItem>> path) {
			return new BrowseScreen(s, path);
		}

		@Nullable
		@Override
		Row row(Context ctx, Item i) {
			Row.Builder r = new Row.Builder().setTitle(PlayFsService.title(i))
					.setImage(icon(ctx, i.getIcon(), WHITE));
			// Check playable first: TV channels and radio stations are both playable and
			// browsable (their browsable side is the programme guide), and should play.
			if (i instanceof PlayableItem) {
				PlayableItem pi = (PlayableItem) i;
				MediaSessionCallback cb = s.cb();
				if ((cb != null) && pi.equals(cb.getCurrentItem())) {
					r.addText(ctx.getString(R.string.current_track));
				}
				r.setOnClickListener(() -> s.play(this, pi));
			} else if (i instanceof BrowsableItem) {
				BrowsableItem dir = (BrowsableItem) i;
				r.setBrowsable(true).setOnClickListener(() -> enter(dir));
			} else {
				return null;
			}
			return r.build();
		}
	}

	/** The phone's "Video Player": videos found anywhere on the device, by folder. */
	static final class LocalVideosScreen extends PagedScreen<File, Object> {

		LocalVideosScreen(FsSession s, List<Level<File>> path) {
			super(s, path);
			Context ctx = getCarContext();
			if (!hasVideoPermission(ctx)) {
				setChildren(null, R.string.use_phone_to_grant_perm);
				return;
			}
			LocalMediaScanner scanner = LocalMediaScanner.get(ctx);
			if (scanner.isFresh()) {
				list(scanner);
			} else {
				Handler h = new Handler(Looper.getMainLooper());
				scanner.scan(() -> h.post(() -> list(scanner)));
			}
		}

		private void list(LocalMediaScanner scanner) {
			File folder = level().node;
			List<Object> children = new ArrayList<>();
			if (folder == null) {
				children.addAll(scanner.folderRoots(true));
				setChildren(children, R.string.gallery_no_folders);
			} else {
				children.addAll(scanner.listFolder(folder, false, true));
				setChildren(children, R.string.gallery_empty);
			}
		}

		private static boolean hasVideoPermission(Context ctx) {
			String perm = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ?
					Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_EXTERNAL_STORAGE;
			return ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED;
		}

		@Override
		String title(@Nullable File node) {
			return (node == null) ? getCarContext().getString(R.string.video_player) : node.getName();
		}

		@Override
		PagedScreen<File, Object> create(List<Level<File>> path) {
			return new LocalVideosScreen(s, path);
		}

		@Nullable
		@Override
		Row row(Context ctx, Object child) {
			File folder;
			LocalMediaScanner.MediaFile media;

			if (child instanceof File) {
				folder = (File) child;
				media = null;
			} else if (child instanceof LocalMediaScanner.FolderEntry) {
				LocalMediaScanner.FolderEntry e = (LocalMediaScanner.FolderEntry) child;
				folder = e.isFolder() ? e.getFolder() : null;
				media = e.isFolder() ? null : e.media();
			} else {
				return null;
			}

			if (folder != null) {
				return new Row.Builder().setTitle(TextUtils.isEmpty(folder.getName()) ? "/" :
								folder.getName()).setImage(icon(ctx, me.aap.utils.R.drawable.folder, WHITE))
						.setBrowsable(true).setOnClickListener(() -> enter(folder)).build();
			}

			if ((media == null) || !media.video) return null;
			LocalMediaScanner.MediaFile m = media;
			return new Row.Builder().setTitle(TextUtils.isEmpty(m.name) ? "…" : m.name)
					.setImage(icon(ctx, R.drawable.video, WHITE))
					.setOnClickListener(() -> playLocal(m)).build();
		}

		/** Plays the video with its folder as the playlist, so the next one follows. */
		private void playLocal(LocalMediaScanner.MediaFile m) {
			MediaSessionCallback cb = s.cb();
			File dir = level().node;
			List<Object> children = children();
			if ((cb == null) || (dir == null) || (children == null)) return;

			List<LocalMediaScanner.MediaFile> videos = new ArrayList<>(children.size());
			for (Object o : children) {
				if (!(o instanceof LocalMediaScanner.FolderEntry)) continue;
				LocalMediaScanner.FolderEntry e = (LocalMediaScanner.FolderEntry) o;
				if (!e.isFolder() && (e.media() != null) && e.media().video) videos.add(e.media());
			}

			LocalVideoFolder folder =
					new LocalVideoFolder(cb.getMediaLib(), getCarContext(), dir, videos);
			PlayableItem p = folder.find(m.uri());
			if (p != null) s.play(this, p);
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
		private int idleToken;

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
			int st = state.getState();
			if ((st == PlaybackStateCompat.STATE_STOPPED) || (st == PlaybackStateCompat.STATE_NONE)) {
				// After the last video in a folder playback just stops. Auto-advance and Next also
				// pass through a brief stop, so check again a moment later before going back.
				int token = ++idleToken;
				s.handler.postDelayed(() -> {
					if ((token == idleToken) && (s.play == this) && s.idle()) {
						s.detachVideo();
						getScreenManager().pop();
					}
				}, 1500);
			}
			boolean p = st == PlaybackStateCompat.STATE_PLAYING;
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
					.addAction(button(ctx, R.drawable.prev, s::prev))
					.addAction(button(ctx, R.drawable.next, s::next))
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
