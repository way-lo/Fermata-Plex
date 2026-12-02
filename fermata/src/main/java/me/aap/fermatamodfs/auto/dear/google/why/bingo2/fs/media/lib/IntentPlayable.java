package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib;

import static me.aap.utils.security.SecurityUtils.md5;

import android.net.Uri;
import android.support.v4.media.MediaDescriptionCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.activity.MainActivityDelegate;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.resource.Rid;
import me.aap.utils.vfs.generic.GenericFileSystem;

/**
 * @author Andrey Pavlenko
 */
public class IntentPlayable extends PlayableItemBase {
	private final boolean video;

	public IntentPlayable(MainActivityDelegate a, Uri u) {
		this(a, u, null);
	}

	public IntentPlayable(MainActivityDelegate a, Uri u, @Nullable Boolean isVideo) {
		this(a.getLib(), a.getContext(), u, isVideo);
	}

	/** For callers without an activity, such as the Android Auto screens. */
	public IntentPlayable(MediaLib lib, android.content.Context ctx, Uri u,
												@Nullable Boolean isVideo) {
		this(new ExtRoot("intent_root", null) {
			@NonNull
			@Override
			public MediaLib getLib() {
				return lib;
			}
		}, ctx, u, isVideo);
	}

	/**
	 * With a parent that lists this item's siblings, so playback can continue with the next one
	 * (see {@link MediaLib.Item#getNextPlayable()}).
	 */
	public IntentPlayable(MediaLib.BrowsableItem parent, android.content.Context ctx, Uri u,
												@Nullable Boolean isVideo) {
		super("intent://" + md5(u.toString()), parent,
				GenericFileSystem.getInstance().create(Rid.create(u)));
		if (isVideo != null) {
			video = isVideo;
		} else {
			String mime = ctx.getContentResolver().getType(u);
			video = (mime == null) || mime.startsWith("video/");
		}
	}

	@NonNull
	@Override
	public FutureSupplier<MediaDescriptionCompat> getMediaDescription() {
		return super.getMediaDescription();
	}

	@Override
	public boolean isVideo() {
		return video;
	}

	@Override
	public boolean isExternal() {
		return true;
	}

	@Override
	public boolean isSeekable() {
		return true;
	}

	@Override
	public String getOrigId() {
		return getId();
	}
}
