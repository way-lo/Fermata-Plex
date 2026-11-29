package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.plex;

import static me.aap.utils.async.Completed.completed;
import static me.aap.utils.async.Completed.completedNull;

import android.net.Uri;
import android.support.v4.media.MediaMetadataCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.engine.MetadataBuilder;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.BrowsableItem;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.PlayableItemBase;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.pref.BrowsableItemPrefs;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.text.SharedTextBuilder;
import me.aap.utils.text.TextUtils;
import me.aap.utils.vfs.generic.GenericFileSystem;

/** A directly played Plex movie, episode, music track or clip. */
public class PlexMediaItem extends PlayableItemBase implements PlexItem {
	private final PlexServerItem server;
	private final String partKey;
	private final String type;
	private final String title;
	@Nullable
	private final String subtitle;
	@Nullable
	private final String album;
	@Nullable
	private final String artist;
	@Nullable
	private final String thumb;
	private final long durationMs;

	private PlexMediaItem(BrowsableItem parent, PlexServerItem server, String ratingKey, String url,
												String partKey, String type, String title, @Nullable String subtitle,
												@Nullable String album, @Nullable String artist, @Nullable String thumb,
												long durationMs) {
		super(MEDIA_SCHEME + ':' + server.getServerId() + ':' + ratingKey, parent,
				GenericFileSystem.getInstance().create(url));
		this.server = server;
		this.partKey = partKey;
		this.type = type;
		this.title = title;
		this.subtitle = subtitle;
		this.album = album;
		this.artist = artist;
		this.thumb = thumb;
		this.durationMs = durationMs;
	}

	@Nullable
	static PlexMediaItem create(BrowsableItem parent, PlexServerItem server, JSONObject m) {
		String ratingKey = m.optString("ratingKey", "");
		if (ratingKey.isEmpty()) return null;
		String partKey = partKey(m);
		if (partKey == null) return null;
		String base = server.getBase();
		if (base == null) return null;

		String type = m.optString("type");
		String name = m.optString("title", "Untitled");
		String sub = null;
		String album = null;
		String artist = null;
		String thumb = m.optString("thumb", null);

		switch (type) {
			case "episode": {
				int s = m.optInt("parentIndex", -1);
				int e = m.optInt("index", -1);
				String se = ((s >= 0) && (e >= 0)) ? ("S" + s + "E" + e) : ((e >= 0) ? ("E" + e) : null);
				if (se != null) name = se + " · " + name;
				sub = m.optString("grandparentTitle", null);
				artist = sub;
				album = m.optString("parentTitle", null);
				break;
			}
			case "track":
				artist = m.optString("originalTitle", null);
				if (artist == null) artist = m.optString("grandparentTitle", null);
				album = m.optString("parentTitle", null);
				sub = artist;
				if (thumb == null) thumb = m.optString("parentThumb", null);
				break;
			case "movie": {
				int y = m.optInt("year", 0);
				if (y > 0) sub = String.valueOf(y);
				break;
			}
			default:
				break;
		}

		String url = PlexApi.withToken(base + partKey, server.getToken());
		return new PlexMediaItem(parent, server, ratingKey, url, partKey, type, name, sub, album, artist,
				thumb, m.optLong("duration", 0));
	}

	@Nullable
	private static String partKey(JSONObject m) {
		JSONArray media = m.optJSONArray("Media");
		if ((media == null) || (media.length() == 0)) return null;
		JSONObject m0 = media.optJSONObject(0);
		if (m0 == null) return null;
		JSONArray parts = m0.optJSONArray("Part");
		if ((parts == null) || (parts.length() == 0)) return null;
		JSONObject p0 = parts.optJSONObject(0);
		if (p0 == null) return null;
		String k = p0.optString("key", "");
		return k.isEmpty() ? null : k;
	}

	@NonNull
	@Override
	public Uri getLocation() {
		// Use the server's current connection, which may have changed since the list was loaded.
		String base = server.getBase();
		if (base == null) return super.getLocation();
		return Uri.parse(PlexApi.withToken(base + partKey, server.getToken()));
	}

	@Override
	public String getOrigId() {
		return getId();
	}

	@Override
	public boolean isVideo() {
		return !"track".equals(type);
	}

	@Override
	public boolean isSeekable() {
		return true;
	}

	@Override
	public boolean isStream() {
		return false;
	}

	@NonNull
	@Override
	public String getName() {
		return title;
	}

	@NonNull
	@Override
	protected FutureSupplier<MediaMetadataCompat> loadMeta() {
		return buildMeta(new MetadataBuilder());
	}

	@NonNull
	@Override
	protected FutureSupplier<MediaMetadataCompat> buildMeta(MetadataBuilder meta) {
		meta.putString(MediaMetadataCompat.METADATA_KEY_TITLE, title);
		meta.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title);
		if (album != null) meta.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, album);
		if (artist != null) meta.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist);
		if (durationMs > 0) meta.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs);
		String img = server.image(thumb, 500);
		if (img != null) meta.setImageUri(img);
		return completed(meta.build());
	}

	@Override
	protected FutureSupplier<String> buildTitle(int seqNum, BrowsableItemPrefs parentPrefs) {
		return completed(title);
	}

	@Override
	protected FutureSupplier<String> buildSubtitle() {
		try (SharedTextBuilder tb = SharedTextBuilder.get()) {
			if (subtitle != null) tb.append(subtitle);
			if (durationMs > 0) {
				if (tb.length() != 0) tb.append(" · ");
				TextUtils.timeToString(tb, (int) (durationMs / 1000));
			}
			return completed(tb.toString());
		}
	}

	@NonNull
	@Override
	public FutureSupplier<Uri> getIconUri() {
		String u = server.image(thumb, 300);
		return (u != null) ? completed(Uri.parse(u)) : completedNull();
	}
}
