package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.plex;

import static me.aap.utils.async.Completed.completed;
import static me.aap.utils.async.Completed.completedNull;

import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.BrowsableItemBase;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.BrowsableItem;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.Item;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.pref.BrowsableItemPrefs;
import me.aap.utils.app.App;
import me.aap.utils.async.FutureSupplier;

/**
 * Any browsable Plex node: a library section, a show, a season, an artist, an album,
 * or a virtual list such as Recently Added / On Deck.
 */
public class PlexDirItem extends BrowsableItemBase implements PlexItem {
	private final PlexServerItem server;
	private final String key;
	private final String title;
	@Nullable
	private final String thumb;
	/** Library type (movie/show/artist) when this is a library section, otherwise null. */
	@Nullable
	private final String sectionType;
	@Nullable
	private String subtitle;

	PlexDirItem(BrowsableItem parent, PlexServerItem server, String key, String title,
							@Nullable String thumb, @Nullable String sectionType) {
		super(DIR_SCHEME + ':' + server.getServerId() + ':' + key, parent, null);
		this.server = server;
		this.key = key;
		this.title = title;
		this.thumb = thumb;
		this.sectionType = sectionType;
	}

	@Override
	protected FutureSupplier<List<Item>> listChildren() {
		return App.get().execute(() -> {
			List<Item> items = new ArrayList<>();
			String path = key;

			if (sectionType != null) {
				if (!"artist".equals(sectionType)) {
					items.add(new PlexDirItem(this, server, key + "/onDeck", "Continue Watching", null, null));
				}
				items.add(new PlexDirItem(this, server, key + "/recentlyAdded", "Recently Added", null, null));
				path = key + "/all";
			}

			JSONObject mc = server.get(path);
			JSONArray md = mc.optJSONArray("Metadata");
			if (md != null) {
				for (int i = 0; i < md.length(); i++) {
					JSONObject m = md.optJSONObject(i);
					if (m == null) continue;
					Item it = toItem(this, server, m, path);
					if (it != null) items.add(it);
				}
			}

			JSONArray dirs = mc.optJSONArray("Directory");
			if (dirs != null) {
				for (int i = 0; i < dirs.length(); i++) {
					JSONObject d = dirs.optJSONObject(i);
					if (d == null) continue;
					String k = d.optString("key", "");
					if (k.isEmpty()) continue;
					if (!k.startsWith("/")) k = path + '/' + k;
					items.add(new PlexDirItem(this, server, k, d.optString("title", "Folder"),
							d.optString("thumb", null), null));
				}
			}

			return items;
		});
	}

	@Nullable
	static Item toItem(BrowsableItem parent, PlexServerItem server, JSONObject m,
										 @Nullable String parentPath) {
		String type = m.optString("type");

		switch (type) {
			case "movie":
			case "episode":
			case "track":
			case "clip":
				return PlexMediaItem.create(parent, server, m);
			default:
				String k = m.optString("key", "");
				if (k.isEmpty()) return null;
				if (!k.startsWith("/") && (parentPath != null)) k = parentPath + '/' + k;
				PlexDirItem d = new PlexDirItem(parent, server, k, dirTitle(m), m.optString("thumb", null),
						null);
				d.subtitle = dirSubtitle(m);
				return d;
		}
	}

	private static String dirTitle(JSONObject m) {
		String t = m.optString("title", "");
		if ("season".equals(m.optString("type")) && t.isEmpty()) {
			return "Season " + m.optInt("index");
		}
		return t.isEmpty() ? "Untitled" : t;
	}

	@Nullable
	private static String dirSubtitle(JSONObject m) {
		switch (m.optString("type")) {
			case "show": {
				int n = m.optInt("childCount", 0);
				int y = m.optInt("year", 0);
				String s = (n > 0) ? (n + (n == 1 ? " season" : " seasons")) : "";
				if (y > 0) s = s.isEmpty() ? String.valueOf(y) : (y + " · " + s);
				return s;
			}
			case "season": {
				int n = m.optInt("leafCount", 0);
				return (n > 0) ? (n + (n == 1 ? " episode" : " episodes")) : null;
			}
			case "album":
				return m.optString("parentTitle", null);
			default:
				return null;
		}
	}

	@NonNull
	@Override
	public String getName() {
		return title;
	}

	@Override
	protected FutureSupplier<String> buildTitle(int seqNum, BrowsableItemPrefs parentPrefs) {
		return completed(title);
	}

	@Override
	protected FutureSupplier<String> buildSubtitle() {
		return completed((subtitle != null) ? subtitle : "");
	}

	@NonNull
	@Override
	public FutureSupplier<Uri> getIconUri() {
		String u = server.image(thumb, 300);
		return (u != null) ? completed(Uri.parse(u)) : completedNull();
	}

	@Override
	public int getIcon() {
		if ("show".equals(sectionType) || "movie".equals(sectionType)) {
			return me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.R.drawable.video;
		}
		return super.getIcon();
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
