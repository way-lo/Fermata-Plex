package me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.plex;

import static java.util.Objects.requireNonNull;

import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.addon.AddonManager;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.DefaultMediaLib;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.lib.MediaLib.Item;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.media.service.FermataServiceUiBinder;
import me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.ui.fragment.MediaLibFragment;
import me.aap.utils.ui.view.FloatingButton;

public class PlexFragment extends MediaLibFragment {

	@Override
	protected ListAdapter createAdapter(FermataServiceUiBinder b) {
		return new ListAdapter(getMainActivity(), getRootItem());
	}

	@Override
	public CharSequence getFragmentTitle() {
		return "Plex";
	}

	@Override
	public int getFragmentId() {
		return me.aap.fermatamodfs.auto.dear.google.why.bingo2.fs.R.id.plex_fragment;
	}

	@Override
	public FloatingButton.Mediator getFloatingButtonMediator() {
		return PlexFloatingButtonMediator.instance;
	}

	@Override
	protected boolean isRefreshSupported() {
		return true;
	}

	@Override
	protected boolean isSupportedItem(Item i) {
		return i instanceof PlexItem;
	}

	@Override
	protected boolean isSupportedItemId(String id) {
		return id.equals(PlexRootItem.ID) || id.startsWith(PlexItem.SERVER_SCHEME + ':')
				|| id.startsWith(PlexItem.DIR_SCHEME + ':') || id.startsWith(PlexItem.MEDIA_SCHEME + ':');
	}

	public void navBarItemReselected(int itemId) {
		getAdapter().setParent(getRootItem());
	}

	void onFabClick() {
		PlexAddon addon = getAddon();
		if (!addon.isSignedIn()) {
			addon.signInWithBrowser(requireContext());
		} else {
			getRootItem().resetServers();
			getAdapter().setParent(getRootItem());
			reload();
		}
	}

	private PlexAddon getAddon() {
		return requireNonNull(AddonManager.get().getAddon(PlexAddon.class));
	}

	PlexRootItem getRootItem() {
		return getAddon().getRootItem((DefaultMediaLib) getMainActivity().getLib());
	}
}
