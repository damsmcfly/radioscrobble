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

import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.DynamicDrawableSpan;
import android.text.style.ImageSpan;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.adapter.SectionIndexView;
import com.damsmcfly.radioscrobble.adapter.StationRow;
import com.damsmcfly.radioscrobble.adapter.UiUtils;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.Radios;
import com.damsmcfly.radioscrobble.model.StationCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Search page: filter the stations by country, format and genre
public class StationFilterFragment extends MainActivityFragment {
  private final List<Radio> results = new ArrayList<>();
  // Displayed: Radio, or String for a letter heading
  private final List<Object> items = new ArrayList<>();
  private static final int TYPE_STATION = 0;
  private static final int TYPE_SECTION = 1;
  @Nullable
  private RecyclerView recyclerView;
  // Filter tag per spinner position (null: any)
  private final List<String> countryTags = new ArrayList<>();
  private final List<String> formatTags = new ArrayList<>();
  private final List<String> genreTags = new ArrayList<>();
  private View formView;
  private View resultsView;
  private TextView emptyTextView;
  private Spinner countrySpinner;
  private Spinner formatSpinner;
  private Spinner genreSpinner;
  private Button showButton;
  @Nullable
  private RecyclerView.Adapter<RecyclerView.ViewHolder> adapter;
  private boolean isShowingResults = false;

  @Override
  int getLayout() {
    return R.layout.content_station_filter;
  }

  @NonNull
  @Override
  View.OnClickListener getFloatingActionButtonOnClickListener() {
    return v -> {
    };
  }

  @Override
  int getFloatingActionButtonResource() {
    return DEFAULT_RESOURCE;
  }

  @Override
  int getTitle() {
    return isShowingResults ? R.string.title_search_results : R.string.title_search;
  }

  // Search results follow the playing station (name in accent colour)
  private final java.util.function.Consumer<Radio> currentRadioListener = radio -> {
    if (adapter != null) {
      adapter.notifyDataSetChanged();
    }
  };

  @Override
  public void onResume() {
    super.onResume();
    getMainActivity().getPlayerController().addCurrentRadioListener(currentRadioListener);
    currentRadioListener.accept(null);
    updateSectionIndex();
  }

  @Override
  public void onPause() {
    super.onPause();
    getMainActivity().getPlayerController().removeCurrentRadioListener(currentRadioListener);
  }

  @Override
  void onCreateView(@NonNull View view, @Nullable ViewGroup container) {
    formView = view.findViewById(R.id.filter_form);
    resultsView = view.findViewById(R.id.filter_results);
    emptyTextView = view.findViewById(R.id.filter_empty_text_view);
    countrySpinner = view.findViewById(R.id.country_spinner);
    formatSpinner = view.findViewById(R.id.format_spinner);
    genreSpinner = view.findViewById(R.id.genre_spinner);
    showButton = view.findViewById(R.id.show_stations_button);
    final StationCatalog catalog = StationCatalog.get(requireContext());
    fill(countrySpinner, countryTags, R.string.country, catalog.getCountries());
    fill(formatSpinner, formatTags, R.string.any_format, catalog.getFormats(requireContext()));
    fill(genreSpinner, genreTags, R.string.radio_tag, catalog.getGenres());
    showButton.setOnClickListener(v -> showResults(true));
    recyclerView = view.findViewById(R.id.filter_recycler_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(view.getContext()));
    // Separator between stations only, not around letter headings
    final Drawable separator = ContextCompat.getDrawable(view.getContext(), R.drawable.list_separator);
    if (separator != null) {
      recyclerView.addItemDecoration(new RecyclerView.ItemDecoration() {
        @Override
        public void onDraw(@NonNull Canvas canvas, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
          for (int i = 0; i < parent.getChildCount(); i++) {
            final View child = parent.getChildAt(i);
            final int position = parent.getChildAdapterPosition(child);
            if ((position >= 0) && (position + 1 < items.size()) &&
              (items.get(position) instanceof Radio) && (items.get(position + 1) instanceof Radio)) {
              final int top = child.getBottom();
              separator.setBounds(parent.getPaddingLeft(), top, parent.getWidth() - parent.getPaddingRight(),
                top + separator.getIntrinsicHeight());
              separator.draw(canvas);
            }
          }
        }
      });
    }
    adapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
      @NonNull
      @Override
      public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        final LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        return (viewType == TYPE_SECTION) ?
          new RecyclerView.ViewHolder(inflater.inflate(R.layout.row_section, parent, false)) {
          } :
          new RowHolder(inflater.inflate(R.layout.row_station, parent, false));
      }

      @Override
      public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Object item = items.get(position);
        if (holder instanceof RowHolder) {
          ((RowHolder) holder).bind((Radio) item);
        } else {
          ((TextView) holder.itemView).setText((String) item);
        }
      }

      @Override
      public int getItemViewType(int position) {
        return (items.get(position) instanceof String) ? TYPE_SECTION : TYPE_STATION;
      }

      @Override
      public int getItemCount() {
        return items.size();
      }
    };
    recyclerView.setAdapter(adapter);
    updateCount();
  }

  @Override
  void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
    menuInflater.inflate(R.menu.menu_search, menu);
    // Form: add a radio by its stream URL
    menu.findItem(R.id.action_add_url).setVisible(!isShowingResults);
  }

  @Override
  boolean onMenuItemSelected(@NonNull MenuItem item) {
    if (item.getItemId() == R.id.action_add_url) {
      getMainActivity().setFragment(ItemAddFragment.class);
      return true;
    }
    return false;
  }

  // Back on the results page returns to the filters
  @Override
  boolean onBack() {
    if (isShowingResults) {
      showResults(false);
      return true;
    }
    return false;
  }

  // "Any …" first, then the values; the count of matching stations follows the choices
  private void fill(@NonNull Spinner spinner, @NonNull List<String> tags, int anyLabel, @NonNull Map<String, String> values) {
    final List<CharSequence> labels = new ArrayList<>();
    tags.clear();
    labels.add(getString(anyLabel));
    tags.add(null);
    for (final Map.Entry<String, String> value : values.entrySet()) {
      labels.add(StationCatalog.FAVORITES_FORMAT.equals(value.getValue()) ? withHeart(value.getKey()) : value.getKey());
      tags.add(value.getValue());
    }
    spinner.setAdapter(new ArrayAdapter<>(requireContext(), R.layout.view_spinner_item, labels));
    spinner.setSelection(0, false);
    spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
      @Override
      public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
        updateCount();
      }

      @Override
      public void onNothingSelected(AdapterView<?> parent) {
      }
    });
  }

  // Small accent heart before the label
  @NonNull
  private CharSequence withHeart(@NonNull String label) {
    final Drawable heart = ContextCompat.getDrawable(requireContext(), R.drawable.ic_favorite_white_24dp);
    if (heart == null) {
      return label;
    }
    final Drawable tinted = heart.mutate();
    tinted.setTint(UiUtils.getThemeAttributeColor(requireContext(), R.attr.appAccent));
    final int size = Math.round(15 * getResources().getDisplayMetrics().scaledDensity);
    tinted.setBounds(0, 0, size, size);
    final SpannableString result = new SpannableString("\u00A0 " + label);
    result.setSpan(new ImageSpan(tinted, (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ?
      DynamicDrawableSpan.ALIGN_CENTER : DynamicDrawableSpan.ALIGN_BASELINE), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return result;
  }

  @Nullable
  private static String selected(@NonNull Spinner spinner, @NonNull List<String> tags) {
    final int position = spinner.getSelectedItemPosition();
    return ((position < 0) || (position >= tags.size())) ? null : tags.get(position);
  }

  // Stations of the list matching the filters (stations without database entry only when nothing is filtered)
  @NonNull
  private List<Radio> match() {
    final String country = selected(countrySpinner, countryTags);
    final String format = selected(formatSpinner, formatTags);
    final String genre = selected(genreSpinner, genreTags);
    final boolean isAny = (country == null) && (format == null) && (genre == null);
    final StationCatalog catalog = StationCatalog.get(requireContext());
    final List<Radio> matching = new ArrayList<>();
    for (final Radio radio : Radios.getInstance()) {
      final StationCatalog.Entry entry = catalog.getEntry(radio.getCatalogId());
      final boolean isMatching;
      if (StationCatalog.FAVORITES_FORMAT.equals(format)) {
        // Favourites, still narrowed by country and genre when they have them
        isMatching = radio.isPreferred() &&
          ((entry == null) ? ((country == null) && (genre == null)) : entry.matches(country, null, genre));
      } else {
        isMatching = (entry == null) ? isAny : entry.matches(country, format, genre);
      }
      if (isMatching) {
        matching.add(radio);
      }
    }
    return matching;
  }

  private void updateCount() {
    if (showButton != null) {
      final int count = match().size();
      showButton.setText(getResources().getQuantityString(R.plurals.show_stations, count, count));
      showButton.setEnabled(count > 0);
      showButton.setAlpha((count > 0) ? 1f : 0.5f);
    }
  }

  private void showResults(boolean isResults) {
    isShowingResults = isResults;
    if (isResults) {
      results.clear();
      results.addAll(match());
      // Alphabetical, with letter headings, like the station list
      results.sort(Radios.NAME_ORDER);
      items.clear();
      String section = null;
      for (final Radio radio : results) {
        final String radioSection = Radios.getSection(radio);
        if (!radioSection.equals(section)) {
          section = radioSection;
          items.add(section);
        }
        items.add(radio);
      }
      if (adapter != null) {
        adapter.notifyDataSetChanged();
      }
      emptyTextView.setVisibility(results.isEmpty() ? View.VISIBLE : View.GONE);
    } else {
      updateCount();
    }
    formView.setVisibility(isResults ? View.GONE : View.VISIBLE);
    resultsView.setVisibility(isResults ? View.VISIBLE : View.GONE);
    updateSectionIndex();
    getMainActivity().setToolbarTitle(getTitle());
    if (getActivity() != null) {
      getActivity().invalidateOptionsMenu();
    }
  }

  // A-Z index on the results; room kept for it on the right
  private void updateSectionIndex() {
    if (!isResumed() || (recyclerView == null)) {
      return;
    }
    final SectionIndexView sectionIndexView = getMainActivity().findViewById(R.id.section_index_view);
    final List<String> sections = new ArrayList<>();
    for (final Object item : items) {
      if (item instanceof String) {
        sections.add((String) item);
      }
    }
    final boolean isShown = isShowingResults && !sections.isEmpty();
    sectionIndexView.setSections(sections);
    sectionIndexView.setListener(section -> scrollToListPosition(recyclerView, items.indexOf(section)));
    sectionIndexView.setVisibility(isShown ? View.VISIBLE : View.GONE);
    recyclerView.setPaddingRelative(recyclerView.getPaddingStart(), recyclerView.getPaddingTop(),
      getResources().getDimensionPixelSize(isShown ? R.dimen.section_index_width : R.dimen.app_margin), recyclerView.getPaddingBottom());
  }

  private class RowHolder extends RecyclerView.ViewHolder {
    @Nullable
    private Radio radio;

    RowHolder(@NonNull View itemView) {
      super(itemView);
      StationRow.setUp(itemView);
      // Tap: play the station and show the card
      itemView.setOnClickListener(v -> {
        if (radio != null) {
          getMainActivity().getPlayerController().startReading(radio);
          getMainActivity().getPlayerController().getNowPlayingCard().showFor(radio);
        }
      });
    }

    void bind(@NonNull Radio radio) {
      this.radio = radio;
      StationRow.bind(itemView, radio, radio == getMainActivity().getPlayerController().getCurrentRadio());
    }
  }
}
