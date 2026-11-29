package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.plex;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;

import androidx.annotation.IdRes;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collection;
import java.util.LinkedList;
import java.util.List;
import java.util.UUID;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.AddonInfo;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.FermataAddon;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.MediaLibAddon;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.DefaultMediaLib;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.Item;
import me.aap.utils.app.App;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.function.Supplier;
import me.aap.utils.log.Log;
import me.aap.utils.misc.ChangeableCondition;
import me.aap.utils.pref.PreferenceSet;
import me.aap.utils.pref.PreferenceStore;
import me.aap.utils.pref.PreferenceStore.Pref;
import me.aap.utils.pref.SharedPreferenceStore;
import me.aap.utils.ui.fragment.ActivityFragment;

@Keep
@SuppressWarnings("unused")
public class PlexAddon implements MediaLibAddon, SharedPreferenceStore,
		PreferenceStore.Listener {
	@NonNull
	private static final AddonInfo info = FermataAddon.findAddonInfo(PlexAddon.class.getName());
	static final Pref<Supplier<String>> TOKEN = Pref.s("PLEX_TOKEN", "");
	static final Pref<Supplier<String>> CLIENT_ID = Pref.s("PLEX_CLIENT_ID", "");
	private static final long PIN_POLL_MS = 2000;
	private static final long PIN_TIMEOUT_MS = 10 * 60 * 1000;
	private static PlexRootItem root;
	private final SharedPreferences prefs =
			App.get().getSharedPreferences("plex", Context.MODE_PRIVATE);
	private Collection<ListenerRef<Listener>> listeners;
	private volatile long signInSeq;

	public PlexAddon() {
		addBroadcastListener(this);
	}

	@IdRes
	@Override
	public int getAddonId() {
		return me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.R.id.plex_fragment;
	}

	@NonNull
	@Override
	public AddonInfo getInfo() {
		return info;
	}

	@NonNull
	@Override
	public ActivityFragment createFragment() {
		return new PlexFragment();
	}

	@Override
	public boolean isSupportedItem(Item i) {
		return i instanceof PlexItem;
	}

	@Override
	public PlexRootItem getRootItem(DefaultMediaLib lib) {
		if ((root == null) || (root.getLib() != lib)) root = new PlexRootItem(lib, this);
		return root;
	}

	@Nullable
	@Override
	public FutureSupplier<? extends Item> getItem(DefaultMediaLib lib, @Nullable String scheme,
																								String id) {
		return getRootItem(lib).getItem(scheme, id);
	}

	// ---- account ----

	@Nullable
	String getToken() {
		String t = getStringPref(TOKEN);
		return ((t == null) || t.trim().isEmpty()) ? null : t.trim();
	}

	boolean isSignedIn() {
		return getToken() != null;
	}

	String getClientId() {
		String id = getStringPref(CLIENT_ID);
		if ((id == null) || id.isEmpty()) {
			id = UUID.randomUUID().toString();
			applyStringPref(CLIENT_ID, id);
		}
		return id;
	}

	void setToken(@Nullable String token) {
		applyStringPref(TOKEN, (token == null) ? "" : token.trim());
	}

	/**
	 * Opens Plex's sign-in page in the phone's browser with the link code pre-filled, then polls
	 * plex.tv until the sign-in completes. Nothing has to be typed on the car screen.
	 */
	void signInWithBrowser(Context ctx) {
		long seq = ++signInSeq;
		String clientId = getClientId();

		App.get().execute(() -> PlexApi.createPin(clientId)).main().onSuccess(pin -> {
			Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(PlexApi.authUrl(clientId, pin.code)));
			i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
			try {
				ctx.startActivity(i);
			} catch (Exception ex) {
				Log.e(ex, "Failed to open browser");
				toast("Couldn't open a browser. Open plex.tv/link and enter code " + pin.code);
			}
			pollPin(clientId, pin.id, seq);
		}).onFailure(err -> toast("Plex sign-in failed: " + err.getMessage()));
	}

	private void pollPin(String clientId, long pinId, long seq) {
		App.get().execute(() -> {
			long end = System.currentTimeMillis() + PIN_TIMEOUT_MS;
			while ((System.currentTimeMillis() < end) && (seq == signInSeq)) {
				String t = PlexApi.checkPin(clientId, pinId);
				if (t != null) return t;
				Thread.sleep(PIN_POLL_MS);
			}
			return null;
		}).main().onSuccess(token -> {
			if (token == null) return;
			setToken(token);
			toast("Signed in to Plex");
		}).onFailure(err -> toast("Plex sign-in failed: " + err.getMessage()));
	}

	void signOut() {
		signInSeq++;
		setToken(null);
		toast("Signed out of Plex");
	}

	private static void toast(String msg) {
		App.get().getHandler().post(() -> Toast.makeText(App.get(), msg, Toast.LENGTH_LONG).show());
	}

	@Override
	public void contributeSettings(Context ctx, PreferenceStore store, PreferenceSet set,
																 ChangeableCondition visibility) {
		set.addButton(o -> {
			o.ctitle = "Sign in with Plex";
			o.csubtitle = "Opens Plex's sign-in page in your browser";
			o.visibility = visibility;
			o.onClick = () -> signInWithBrowser(ctx);
		});
		set.addStringPref(o -> {
			o.store = this;
			o.pref = TOKEN;
			o.ctitle = "Plex token";
			o.csubtitle = "Or paste an X-Plex-Token here";
			o.trim = true;
			o.visibility = visibility;
		});
		set.addButton(o -> {
			o.ctitle = "Sign out of Plex";
			o.visibility = visibility;
			o.onClick = this::signOut;
		});
	}

	// ---- preferences ----

	@NonNull
	@Override
	public SharedPreferences getSharedPreferences() {
		return prefs;
	}

	@Override
	public Collection<ListenerRef<Listener>> getBroadcastEventListeners() {
		return listeners != null ? listeners : (listeners = new LinkedList<>());
	}

	@Override
	public void onPreferenceChanged(PreferenceStore store, List<Pref<?>> prefs) {
		if (prefs.contains(TOKEN) && (root != null)) root.resetServers();
	}
}
