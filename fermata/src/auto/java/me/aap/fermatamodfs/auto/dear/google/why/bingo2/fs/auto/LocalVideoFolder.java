package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.auto;

import static me.aap.utils.async.Completed.completed;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.ExtRoot;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.IntentPlayable;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.Item;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.PlayableItem;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.fragment.LocalMediaScanner;
import me.aap.utils.async.FutureSupplier;

/**
 * The videos of one on-device folder, used as the parent of the video being played so that
 * playback continues with the next video in the folder (Fermata's "play next").
 */
final class LocalVideoFolder extends ExtRoot {
	private final List<Item> items;
	private final List<Uri> uris;

	LocalVideoFolder(MediaLib lib, Context ctx, File dir, List<LocalMediaScanner.MediaFile> videos) {
		super("fsplay_local:" + dir.getAbsolutePath(), lib);
		items = new ArrayList<>(videos.size());
		uris = new ArrayList<>(videos.size());
		for (LocalMediaScanner.MediaFile m : videos) {
			Uri u = m.uri();
			items.add(new IntentPlayable(this, ctx, u, true));
			uris.add(u);
		}
	}

	@Nullable
	PlayableItem find(Uri u) {
		int i = uris.indexOf(u);
		return (i < 0) ? null : (PlayableItem) items.get(i);
	}

	@Override
	protected FutureSupplier<List<Item>> listChildren() {
		return completed(new ArrayList<>(items));
	}
}
