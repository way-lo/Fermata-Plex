package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.plex;

import static me.aap.utils.async.Completed.completed;
import static me.aap.utils.async.Completed.completedEmptyList;
import static me.aap.utils.async.Completed.completedNull;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.BrowsableItemBase;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.DefaultMediaLib;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.Item;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.pref.BrowsableItemPrefs;
import me.aap.utils.app.App;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.pref.PreferenceStore;

public class PlexRootItem extends BrowsableItemBase implements PlexItem {
	public static final String ID = "PLEX";
	private final DefaultMediaLib lib;
	private final PlexAddon addon;
	private volatile List<PlexServerItem> servers;

	PlexRootItem(DefaultMediaLib lib, PlexAddon addon) {
		super(ID, null, null);
		this.lib = lib;
		this.addon = addon;
	}

	PlexAddon getAddon() {
		return addon;
	}

	@Nullable
	FutureSupplier<? extends Item> getItem(@Nullable String scheme, String id) {
		if (scheme == null) return ID.equals(id) ? completed(this) : null;

		switch (scheme) {
			case SERVER_SCHEME:
				return getServer(id.substring(SERVER_SCHEME.length() + 1));
			case DIR_SCHEME: {
				String rest = id.substring(DIR_SCHEME.length() + 1);
				int idx = rest.indexOf(':');
				if (idx <= 0) return completedNull();
				String key = rest.substring(idx + 1);
				return getServer(rest.substring(0, idx)).map(s ->
						(s == null) ? null : (Item) new PlexDirItem(s, s, key, "Plex", null, null));
			}
			case MEDIA_SCHEME: {
				String rest = id.substring(MEDIA_SCHEME.length() + 1);
				int idx = rest.indexOf(':');
				if (idx <= 0) return completedNull();
				String ratingKey = rest.substring(idx + 1);
				return getServer(rest.substring(0, idx)).then(s -> {
					if (s == null) return completedNull();
					return s.loadMediaItem(ratingKey);
				});
			}
			default:
				return null;
		}
	}

	private FutureSupplier<PlexServerItem> getServer(String serverId) {
		return getUnsortedChildren().map(children -> {
			for (Item i : children) {
				if ((i instanceof PlexServerItem s) && s.getServerId().equals(serverId)) return s;
			}
			return null;
		});
	}

	/** Called after sign-in / sign-out so the server list is fetched again. */
	void resetServers() {
		servers = null;
		refresh();
	}

	@Override
	protected FutureSupplier<List<Item>> listChildren() {
		String token = addon.getToken();
		if (token == null) return completedEmptyList();
		String clientId = addon.getClientId();

		return App.get().execute(() -> PlexApi.servers(clientId, token)).map(list -> {
			List<PlexServerItem> s = new ArrayList<>(list.size());
			for (PlexApi.Server srv : list) s.add(new PlexServerItem(this, srv));
			servers = s;
			return new ArrayList<Item>(s);
		});
	}

	@Override
	protected FutureSupplier<String> buildTitle() {
		return completed("Plex");
	}

	@Override
	protected FutureSupplier<String> buildTitle(int seqNum, BrowsableItemPrefs parentPrefs) {
		return completed("Plex");
	}

	@Override
	protected FutureSupplier<String> buildSubtitle() {
		if (addon.getToken() == null) return completed("Not signed in. Tap + to sign in.");
		return getUnsortedChildren().map(c -> "Servers: " + c.size());
	}

	@NonNull
	@Override
	public String getName() {
		return "Plex";
	}

	@NonNull
	@Override
	public DefaultMediaLib getLib() {
		return lib;
	}

	@Override
	public MediaLib.BrowsableItem getParent() {
		return null;
	}

	@NonNull
	@Override
	public PreferenceStore getParentPreferenceStore() {
		return getLib();
	}

	@NonNull
	@Override
	public MediaLib.BrowsableItem getRoot() {
		return this;
	}

	@Override
	public int getIcon() {
		return me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.R.drawable.plex;
	}

	@Override
	public boolean sortChildrenEnabled() {
		return false;
	}

	@Override
	public boolean getTitleSeqNumPref() {
		return false;
	}
}
