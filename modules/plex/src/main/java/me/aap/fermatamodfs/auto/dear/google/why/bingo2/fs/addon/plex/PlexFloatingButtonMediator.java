package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.plex;

import android.view.View;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.AddonManager;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.activity.MainActivityDelegate;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.fragment.FloatingButtonMediator;
import me.aap.utils.ui.fragment.ActivityFragment;
import me.aap.utils.ui.view.FloatingButton;

class PlexFloatingButtonMediator extends FloatingButtonMediator {
	static final PlexFloatingButtonMediator instance = new PlexFloatingButtonMediator();

	@Override
	public int getIcon(FloatingButton fb) {
		MainActivityDelegate a = MainActivityDelegate.get(fb.getContext());
		if (a.isVideoMode() || !a.isRootPage()) return getBackIcon();
		PlexAddon addon = AddonManager.get().getAddon(PlexAddon.class);
		return ((addon != null) && addon.isSignedIn())
				? me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.R.drawable.refresh
				: me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.R.drawable.playlist_add;
	}

	@Override
	public void onClick(View v) {
		MainActivityDelegate a = MainActivityDelegate.get(v.getContext());
		if (a.isVideoMode() || !a.isRootPage()) {
			a.onBackPressed();
		} else {
			ActivityFragment f = a.getActiveFragment();
			if (f instanceof PlexFragment) ((PlexFragment) f).onFabClick();
		}
	}
}
