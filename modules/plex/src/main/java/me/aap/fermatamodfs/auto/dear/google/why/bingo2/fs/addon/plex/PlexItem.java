package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.plex;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib;

/** Marker for all items owned by the Plex addon. */
public interface PlexItem extends MediaLib.Item {
	String SERVER_SCHEME = "plexs";
	String DIR_SCHEME = "plexd";
	String MEDIA_SCHEME = "plexm";
}
