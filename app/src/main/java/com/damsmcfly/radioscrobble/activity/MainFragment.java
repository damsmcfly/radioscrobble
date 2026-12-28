/*
 * Copyright (c) 2018-2026. Stephane Treuchot
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights to
 * use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
 * of the Software, and to permit persons to whom the Software is furnished to
 * do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
 * EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES
 * OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT
 * HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
 * FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR
 * OTHER DEALINGS IN THE SOFTWARE.
 */

package com.damsmcfly.radioscrobble.activity;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.content.res.ColorStateList;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.List;

import androidx.annotation.NonNull;
import androidx.core.view.MenuItemCompat;
import androidx.core.widget.NestedScrollView;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.radioscrobble.BuildConfig;
import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.adapter.UiUtils;
import com.damsmcfly.radioscrobble.adapter.RadiosMainAdapter;
import com.damsmcfly.radioscrobble.adapter.SectionIndexView;
import com.damsmcfly.radioscrobble.cast.CastManager;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.Radios;
import com.damsmcfly.radioscrobble.service.NowPlayingFeeds;
import com.damsmcfly.radioscrobble.model.StationCatalog;

public class MainFragment extends MainActivityFragment {
  private final RadiosMainAdapter.Listener radiosMainAdapterListener = new RadiosMainAdapter.Listener() {
    @Override
    public void onClick(@NonNull Radio radio) {
      if (getNetworkProxy().isDeviceOnline()) {
        getMainActivity().getPlayerController().startReading(radio);
        // Playback starts: show the full now-playing card
        getMainActivity().getPlayerController().getNowPlayingCard().showFor(radio);
        radioLongPressUserHint.show();
      } else {
        tell(R.string.no_internet);
      }
    }

    @Override
    public void onCountChange(boolean isEmpty) {
      MainFragment.this.isEmpty = isEmpty;
      updateDefaultView();
    }

    @Override
    public boolean onLongClick(@Nullable Uri webPageUri) {
      if (webPageUri == null) {
        tell(R.string.no_web_page);
      } else {
        assert getActivity() != null;
        getActivity().startActivity(new Intent(Intent.ACTION_VIEW, webPageUri));
      }
      return true;
    }
  };
  private FrameLayout defaultFrameLayout;
  private View loadingView;
  private View emptyView;
  private boolean isEmpty = false;
  private final Runnable syncListener = this::updateDefaultView;
  private MenuItem upnpMenuItem;
  private MenuItem preferredMenuItem;
  @Nullable
  private MenuItem editMenuItem;
  @Nullable
  private SectionIndexView sectionIndexView;
  private UserHint radioLongPressUserHint;
  private UserHint dlnaEnableUserHint;
  private UserHint preferredRadiosUserHint;
  @Nullable
  private RadiosMainAdapter radiosMainAdapter;
  private RecyclerView radiosRecyclerView;

  private static final long NOW_PLAYING_REFRESH_MS = 60 * 1000L;
  private static final long NOW_PLAYING_SCROLL_DELAY_MS = 700;
  private final android.os.Handler nowPlayingHandler = new android.os.Handler(android.os.Looper.getMainLooper());
  private final Runnable nowPlayingRefresher = new Runnable() {
    @Override
    public void run() {
      requestNowPlaying();
      nowPlayingHandler.postDelayed(this, NOW_PLAYING_REFRESH_MS);
    }
  };
  private final Runnable nowPlayingAfterScroll = this::requestNowPlaying;
  private static final long NOW_PLAYING_RETRY_MS = 500;
  private final Runnable streamListener = () -> {
    if (radiosMainAdapter != null) {
      radiosMainAdapter.onStreamChanged();
    }
  };

  // Soon, once (list changed, scrolling stopped...)
  private void scheduleNowPlaying(long delay) {
    if (isResumed()) {
      nowPlayingHandler.removeCallbacks(nowPlayingAfterScroll);
      nowPlayingHandler.postDelayed(nowPlayingAfterScroll, delay);
    }
  }

  // Feeds of the stations on screen; only their tiles are refreshed
  private void requestNowPlaying() {
    if (!isResumed() || (radiosMainAdapter == null) || (radiosRecyclerView == null)) {
      return;
    }
    final java.util.List<Integer> positions = new java.util.ArrayList<>();
    final android.graphics.Rect rect = new android.graphics.Rect();
    for (int i = 0; i < radiosRecyclerView.getChildCount(); i++) {
      final View child = radiosRecyclerView.getChildAt(i);
      if (child.getLocalVisibleRect(rect)) {
        positions.add(radiosRecyclerView.getChildAdapterPosition(child));
      }
    }
    // List not loaded or laid out yet (start, Favorites switch): try again shortly
    if (positions.isEmpty()) {
      scheduleNowPlaying(NOW_PLAYING_RETRY_MS);
      return;
    }
    final StationCatalog catalog = StationCatalog.get(requireContext());
    final java.util.List<StationCatalog.Entry> entries = new java.util.ArrayList<>();
    for (final Radio radio : radiosMainAdapter.getRadiosAt(positions)) {
      final StationCatalog.Entry entry = catalog.getEntry(radio.getCatalogId());
      if (entry != null) {
        entries.add(entry);
      }
    }
    NowPlayingFeeds.request(entries, catalogIds -> {
      if (radiosMainAdapter != null) {
        radiosMainAdapter.onNowPlayingChanged(catalogIds);
      }
    });
  }

  @Override
  public void onPause() {
    super.onPause();
    // Nothing fetched while the list isn't shown
    nowPlayingHandler.removeCallbacksAndMessages(null);
    NowPlayingFeeds.removeStreamListener(streamListener);
    final androidx.core.widget.NestedScrollView nestedScrollView = getMainActivity().findViewById(R.id.nested_scroll_view);
    if (nestedScrollView != null) {
      nestedScrollView.setOnScrollChangeListener((androidx.core.widget.NestedScrollView.OnScrollChangeListener) null);
    }
  }

  @Override
  public void onResume() {
    super.onResume();
    assert getActivity() != null;
    // Force column count
    onConfigurationChanged(getActivity().getResources().getConfiguration());
    // Layout (tile/row) may have changed in the Settings page
    if (radiosRecyclerView != null) {
      setLayoutManager();
    }
    // View is kept when coming back to this screen: attach the index each time
    sectionIndexView = getMainActivity().findViewById(R.id.section_index_view);
    sectionIndexView.setListener(this::scrollToSection);
    updateSectionIndex();
    // What's playing: now (after layout), every minute, and once scrolling stops
    nowPlayingHandler.removeCallbacksAndMessages(null);
    nowPlayingHandler.postDelayed(nowPlayingRefresher, 500);
    // Stream title of the station being played, on its pill
    NowPlayingFeeds.removeStreamListener(streamListener);
    NowPlayingFeeds.addStreamListener(streamListener);
    streamListener.run();
    final androidx.core.widget.NestedScrollView nestedScrollView = getMainActivity().findViewById(R.id.nested_scroll_view);
    if (nestedScrollView != null) {
      nestedScrollView.setOnScrollChangeListener((androidx.core.widget.NestedScrollView.OnScrollChangeListener) (v, x, y, oldX, oldY) -> {
        scheduleNowPlaying(NOW_PLAYING_SCROLL_DELAY_MS);
      });
    }
  }


  @Override
  public void onDestroy() {
    super.onDestroy();
    StationCatalog.removeSyncListener(syncListener);
    if (radiosMainAdapter != null) {
      radiosMainAdapter.onDestroy();
    }
  }

  @Override
  public void onCreate(@Nullable Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (savedInstanceState != null) {
      Radios.setInstance(requireContext(), getMainActivity().getLoadingAlertDialog());
      Radios.setPreferred(savedInstanceState.getBoolean(getString(R.string.key_preferred_radios)));
    }
  }

  @Override
  public void onSaveInstanceState(@NonNull Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putBoolean(getString(R.string.key_preferred_radios), Radios.isPreferred());
  }

  @Override
  int getLayout() {
    return R.layout.content_main;
  }

  @Override
  @NonNull
  View.OnClickListener getFloatingActionButtonOnClickListener() {
    return v -> lanTest(() -> {
      getMainActivity().getUpnpController().showDialog();
      dlnaEnableUserHint.show();
    });
  }

  @Override
  @NonNull
  View.OnLongClickListener getFloatingActionButtonOnLongClickListener() {
    return v -> {
      lanTest(() -> getMainActivity().getUpnpController().showDialog());
      return true;
    };
  }

  @Override
  int getFloatingActionButtonResource() {
    return R.drawable.ic_cast_warm_24dp;
  }

  @Override
  int getTitle() {
    return R.string.title_main;
  }

  @Override
  void onCreateView(@NonNull View view, @Nullable ViewGroup container) {
    radiosRecyclerView = view.findViewById(R.id.radios_recycler_view);
    setLayoutManager();
    defaultFrameLayout = view.findViewById(R.id.default_frame_layout);
    loadingView = view.findViewById(R.id.loading_linear_layout);
    emptyView = view.findViewById(R.id.empty_linear_layout);
    StationCatalog.addSyncListener(syncListener);
    // Adapter
    radiosMainAdapter = new RadiosMainAdapter(
      Radios.getInstance()::getActuallySelectedRadios,
      radiosRecyclerView,
      radiosMainAdapterListener,
      getMainActivity().getPlayerController(),
      getMainActivity()::isTileLayout);
    // A-Z index of the whole list (attached in onResume)
    // List changed (loaded, Favorites switch, stations added...): index and what's playing follow
    radiosMainAdapter.setSectionsListener(() -> {
      updateSectionIndex();
      scheduleNowPlaying(NOW_PLAYING_RETRY_MS);
    });
    // Build alert dialogs
    radioLongPressUserHint = new UserHint(getMainActivity(), R.string.key_radio_long_press_got_it, R.string.radio_long_press, 2);
    dlnaEnableUserHint = new UserHint(getMainActivity(), R.string.key_dlna_enable_got_it, R.string.dlna_enable);
    preferredRadiosUserHint = new UserHint(getMainActivity(), R.string.key_preferred_radios_got_it, R.string.preferred_radios);
  }

  @SuppressLint("NotifyDataSetChanged")
  void setLayoutManager() {
    final int tileSize = getResources().getDimensionPixelSize(R.dimen.tile_size);
    final int margin = getResources().getDimensionPixelSize(R.dimen.app_horizontal_margin);
    // Room for the A-Z index on the whole list
    final int endPadding = margin + (Radios.isPreferred() ? 0 : getResources().getDimensionPixelSize(R.dimen.section_index_width));
    radiosRecyclerView.setPaddingRelative(margin, margin, endPadding, margin);
    if (getMainActivity().isTileLayout()) {
      final GridLayoutManager gridLayoutManager = new VarColumnGridLayoutManager(getContext(), tileSize);
      // Letter headings take a whole row
      gridLayoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
        @Override
        public int getSpanSize(int position) {
          return ((radiosMainAdapter != null) && radiosMainAdapter.isSection(position)) ? gridLayoutManager.getSpanCount() : 1;
        }
      });
      radiosRecyclerView.setLayoutManager(gridLayoutManager);
    } else {
      radiosRecyclerView.setLayoutManager(new LinearLayoutManager(getContext(), LinearLayoutManager.VERTICAL, false));
    }
    if (radiosMainAdapter != null) {
      radiosMainAdapter.notifyDataSetChanged();
    }
  }

  @Override
  void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
    menuInflater.inflate(R.menu.menu_main, menu);
    upnpMenuItem = menu.findItem(R.id.action_upnp);
    upnpMenuItem.setVisible(false);
    preferredMenuItem = menu.findItem(R.id.action_preferred);
    editMenuItem = menu.findItem(R.id.action_edit);
    setPreferredMenuItem();
    // Set listener
    getMainActivity().getUpnpController().setIconConsumer(bitmap -> {
      if ((upnpMenuItem != null) && isAdded()) {
        upnpMenuItem.setVisible((bitmap != null));
        if (bitmap != null) {
          upnpMenuItem.setIcon(new BitmapDrawable(getResources(), bitmap));
        }
      }
    });
    final MenuItem castItem = menu.findItem(R.id.action_cast);
    if (castItem != null) {
      if (BuildConfig.HAS_CAST) {
        CastManager.mediaRouteActionProviderSetRouteSelector(requireContext(), castItem);
      } else {
        castItem.setVisible(false);
      }
    }
  }

  @Override
  boolean onMenuItemSelected(@NonNull MenuItem item) {
    final int id = item.getItemId();
    if (id == R.id.action_edit) {
      getMainActivity().setFragment(ModifyFragment.class);
      return true;
    } else if (id == R.id.action_preferred) {
      Radios.setPreferred(!Radios.isPreferred());
      setPreferredMenuItem();
      // Index and its room only on the whole list
      setLayoutManager();
      updateSectionIndex();
      scheduleNowPlaying(NOW_PLAYING_RETRY_MS);
      preferredRadiosUserHint.show();
      return true;
    } else if (id == R.id.action_upnp) {
      getMainActivity().getUpnpController().resetSelectedDevice();
      tell(R.string.no_dlna_selection);
      return true;
    }
    return false;
  }

  private void lanTest(@NonNull Runnable runnable) {
    if (getNetworkProxy().isOnLan()) {
      runnable.run();
    } else {
      tell(R.string.lan_required);
    }
  }

  private void setPreferredMenuItem() {
    final boolean isPreferred = Radios.isPreferred();
    // Whole list: accent heart to show favorites. Favorites: list icon to go back to the whole list.
    // Title is the long-press tooltip.
    preferredMenuItem.setIcon(!isPreferred ? R.drawable.ic_favorite_white_24dp :
      getMainActivity().isTileLayout() ? R.drawable.ic_grid_view_white_24dp : R.drawable.ic_list_white_24dp);
    MenuItemCompat.setIconTintList(preferredMenuItem, ColorStateList.valueOf(
      UiUtils.getThemeAttributeColor(requireContext(), isPreferred ? R.attr.barForeground : R.attr.appAccent)));
    preferredMenuItem.setTitle(isPreferred ? R.string.action_show_all : R.string.action_show_favorites);
    // Whole list: edit stations (pencil). Favorites: edit and reorder.
    if (editMenuItem != null) {
      editMenuItem.setIcon(isPreferred ? R.drawable.ic_edit_note_white_24dp : R.drawable.ic_edit_white_24dp);
      editMenuItem.setTitle(isPreferred ? R.string.title_modify_favorites : R.string.title_modify);
    }
  }

  // Empty list: "Loading" while stations are being read or added, else "No radio"
  private void updateDefaultView() {
    if (defaultFrameLayout == null) {
      return;
    }
    final boolean isLoading = !Radios.isPreferred() && (!Radios.isInit() || StationCatalog.isSyncing());
    defaultFrameLayout.setVisibility(getVisibleFrom(isEmpty));
    loadingView.setVisibility(getVisibleFrom(isLoading));
    emptyView.setVisibility(getVisibleFrom(!isLoading));
  }

  private void updateSectionIndex() {
    if ((sectionIndexView == null) || (radiosMainAdapter == null)) {
      return;
    }
    final List<String> sections = radiosMainAdapter.getSections();
    sectionIndexView.setSections(sections);
    // List changes also reach this screen while another one is shown (e.g. favourite set from Search):
    // only the screen in front shows the index
    if (isResumed()) {
      sectionIndexView.setVisibility((Radios.isPreferred() || sections.isEmpty()) ? View.GONE : View.VISIBLE);
    }
  }

  // The page scrolls as a whole: bring the letter heading to the top
  private void scrollToSection(@NonNull String section) {
    if (radiosMainAdapter != null) {
      scrollToListPosition(radiosRecyclerView, radiosMainAdapter.getSectionPosition(section));
    }
  }

  private static class VarColumnGridLayoutManager extends GridLayoutManager {
    private final int itemWidth;

    VarColumnGridLayoutManager(Context context, int itemWidth) {
      // Dummy size
      super(context, 1);
      this.itemWidth = itemWidth;
    }

    @Override
    public void onLayoutChildren(RecyclerView.Recycler recycler, RecyclerView.State state) {
      setSpanCount(Math.max(1, getWidth() / itemWidth));
      super.onLayoutChildren(recycler, state);
    }
  }
}