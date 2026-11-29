package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.plex;

import static me.aap.utils.async.Completed.completed;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.BrowsableItemBase;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.Item;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.pref.BrowsableItemPrefs;
import me.aap.utils.app.App;
import me.aap.utils.async.FutureSupplier;

public class PlexServerItem extends BrowsableItemBase implements PlexItem {
	private final PlexRootItem root;
	private final PlexApi.Server server;
	private volatile String base;

	PlexServerItem(PlexRootItem root, PlexApi.Server server) {
		super(SERVER_SCHEME + ':' + server.id, root, null);
		this.root = root;
		this.server = server;
	}

	String getServerId() {
		return server.id;
	}

	String getToken() {
		return server.accessToken;
	}

	String getClientId() {
		return root.getAddon().getClientId();
	}

	/** The connection chosen on first use; null until resolved. */
	@Nullable
	String getBase() {
		return base;
	}

	/** Blocking: picks a reachable connection once and reuses it. */
	String base() throws IOException {
		String b = base;
		if (b != null) return b;
		synchronized (this) {
			if (base != null) return base;
			b = PlexApi.pickConnection(getClientId(), server);
			if (b == null) throw new IOException("Server " + server.name + " is not reachable");
			base = b;
			return b;
		}
	}

	JSONObject get(String path) throws IOException {
		try {
			return PlexApi.container(getClientId(), base(), getToken(), path);
		} catch (IOException ex) {
			// The network may have changed (e.g. Wi-Fi -> cellular). Pick a connection again once.
			synchronized (this) {
				base = null;
			}
			return PlexApi.container(getClientId(), base(), getToken(), path);
		}
	}

	@Nullable
	String image(@Nullable String thumb, int size) {
		String b = base;
		return (b == null) ? null : PlexApi.imageUrl(b, getToken(), thumb, size);
	}

	FutureSupplier<Item> loadMediaItem(String ratingKey) {
		return App.get().execute(() -> {
			JSONObject mc = get("/library/metadata/" + ratingKey);
			JSONArray md = mc.optJSONArray("Metadata");
			if ((md == null) || (md.length() == 0)) return null;
			return PlexDirItem.toItem(this, this, md.getJSONObject(0), null);
		});
	}

	@Override
	protected FutureSupplier<List<Item>> listChildren() {
		return App.get().execute(() -> {
			JSONObject mc = get("/library/sections");
			JSONArray dirs = mc.optJSONArray("Directory");
			List<Item> items = new ArrayList<>();
			if (dirs == null) return items;

			for (int i = 0; i < dirs.length(); i++) {
				JSONObject d = dirs.optJSONObject(i);
				if (d == null) continue;
				String type = d.optString("type");
				if (!"movie".equals(type) && !"show".equals(type) && !"artist".equals(type)) continue;
				items.add(new PlexDirItem(this, this, "/library/sections/" + d.optString("key"),
						d.optString("title", "Library"), d.optString("thumb", null), type));
			}
			return items;
		});
	}

	@NonNull
	@Override
	public String getName() {
		return server.name;
	}

	@Override
	protected FutureSupplier<String> buildTitle(int seqNum, BrowsableItemPrefs parentPrefs) {
		return completed(server.name);
	}

	@Override
	protected FutureSupplier<String> buildSubtitle() {
		return completed(server.owned ? "Your server" : "Shared server");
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
