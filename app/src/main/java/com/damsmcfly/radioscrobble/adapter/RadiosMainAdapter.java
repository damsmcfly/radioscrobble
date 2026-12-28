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

package com.damsmcfly.radioscrobble.adapter;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import androidx.core.graphics.ColorUtils;
import com.damsmcfly.radioscrobble.model.StationCatalog;
import com.damsmcfly.radioscrobble.service.NowPlayingFeeds;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.Radios;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class RadiosMainAdapter extends RadiosDisplayAdapter<RadiosMainAdapter.ViewHolder> {
  private static final float TRACK_SIZE = 0.8f;
  private static final int TYPE_RADIO = 0;
  private static final int TYPE_SECTION = 1;
  // Row layout: same rows as the search results
  private static final int TYPE_ROW = 2;
  // Displayed items: Radio, or String for a section heading (whole list only).
  // No initializer: set by setRadios() from the super constructor.
  private List<Object> items;
  @Nullable
  private Runnable sectionsListener;
  @Nullable
  private RecyclerView attachedRecyclerView;
  @NonNull
  private final CurrentRadioListenerSetter currentRadioListenerSetter;
  @NonNull
  private final BooleanSupplier isTileLayout;
  @Nullable
  private Radio currentRadio;

  public RadiosMainAdapter(
    @NonNull Supplier<List<Radio>> radiosSupplier,
    @NonNull RecyclerView recyclerView,
    @NonNull Listener listener,
    @NonNull CurrentRadioListenerSetter currentRadioListenerSetter,
    @NonNull BooleanSupplier isTileLayout) {
    super(() -> new ArrayList<>(radiosSupplier.get()), R.layout.row_radio, recyclerView, listener);
    this.isTileLayout = isTileLayout;
    this.currentRadioListenerSetter = currentRadioListenerSetter;
    this.currentRadioListenerSetter.setListener(this::onCurrentRadioChange);
  }

  @Override
  @NonNull
  public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    final LayoutInflater inflater = LayoutInflater.from(parent.getContext());
    switch (viewType) {
      case TYPE_SECTION:
        return new SectionViewHolder(inflater.inflate(R.layout.row_section, parent, false));
      case TYPE_ROW:
        return new RowViewHolder(inflater.inflate(R.layout.row_station, parent, false));
      default:
        return new ViewHolder(getView(parent));
    }
  }

  @Override
  public void onBindViewHolder(@NonNull ViewHolder viewHolder, int i) {
    final Object item = items.get(i);
    if (viewHolder instanceof SectionViewHolder) {
      ((SectionViewHolder) viewHolder).setSection((String) item);
    } else {
      viewHolder.setView((Radio) item);
    }
  }

  @Override
  public int getItemCount() {
    return items.size();
  }

  @Override
  public int getItemViewType(int position) {
    return (items.get(position) instanceof String) ? TYPE_SECTION :
      isTileLayout.getAsBoolean() ? TYPE_RADIO : TYPE_ROW;
  }

  @Override
  int indexOf(@NonNull Radio radio) {
    return items.indexOf(radio);
  }

  // Whole list: alphabetical sections (stations already sorted by the supplier)
  @Override
  void setRadios() {
    super.setRadios();
    items = new ArrayList<>();
    final boolean isSectioned = !Radios.isPreferred();
    String section = null;
    for (final Radio radio : getRadios()) {
      if (isSectioned) {
        final String radioSection = Radios.getSection(radio);
        if (!radioSection.equals(section)) {
          section = radioSection;
          items.add(section);
        }
      }
      items.add(radio);
    }
  }

  // What's playing changed for these database stations
  public void onNowPlayingChanged(@NonNull java.util.Set<String> catalogIds) {
    for (int i = 0; i < items.size(); i++) {
      final Object item = items.get(i);
      if ((item instanceof Radio) && catalogIds.contains(((Radio) item).getCatalogId())) {
        notifyItemChanged(i);
      }
    }
  }

  // Radios shown at these adapter positions (letter headings skipped)
  @NonNull
  public List<Radio> getRadiosAt(@NonNull List<Integer> positions) {
    final List<Radio> result = new ArrayList<>();
    for (final int position : positions) {
      if ((position >= 0) && (position < items.size()) && (items.get(position) instanceof Radio)) {
        result.add((Radio) items.get(position));
      }
    }
    return result;
  }

  public boolean isSection(int position) {
    return (position >= 0) && (position < items.size()) && (items.get(position) instanceof String);
  }

  @NonNull
  public List<String> getSections() {
    final List<String> sections = new ArrayList<>();
    for (final Object item : items) {
      if (item instanceof String) {
        sections.add((String) item);
      }
    }
    return sections;
  }

  public int getSectionPosition(@NonNull String section) {
    return items.indexOf(section);
  }

  // Called when the sections may have changed
  public void setSectionsListener(@Nullable Runnable sectionsListener) {
    this.sectionsListener = sectionsListener;
  }

  @Override
  public void onDestroy() {
    super.onDestroy();
    currentRadioListenerSetter.setListener(null);
  }

  @Override
  void onRadiosUpdate(@NonNull Runnable indexedUpdate) {
    onRadiosUpdate();
  }

  @Override
  void onRadiosUpdate() {
    if (!Radios.isInit()) {
      return;
    }
    final List<Object> oldRadios = items;
    setRadios();
    final List<Object> newRadios = items;
    DiffUtil.calculateDiff(new DiffUtil.Callback() {
      @Override
      public int getOldListSize() {
        return oldRadios.size();
      }

      @Override
      public int getNewListSize() {
        return newRadios.size();
      }

      @Override
      public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
        final Object oldItem = oldRadios.get(oldItemPosition);
        final Object newItem = newRadios.get(newItemPosition);
        return (oldItem == newItem) || ((oldItem instanceof String) && oldItem.equals(newItem));
      }

      @Override
      public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
        return true;
      }
    }).dispatchUpdatesTo(this);
    onCountChange();
    if (sectionsListener != null) {
      sectionsListener.run();
    }
  }

  @Override
  void onRadioChange(@NonNull Radio radio) {
    onRadiosUpdate();
    super.onRadioChange(radio);
  }

  private void onCurrentRadioChange(@Nullable Radio radio) {
    notifyItemChanged();
    currentRadio = radio;
    notifyItemChanged();
  }

  private void notifyItemChanged() {
    if (currentRadio != null) {
      notifyItemChanged(indexOf(currentRadio));
    }
  }

  // Row layout: logo | name, location, formats and genres; playing station name in accent
  public class RowViewHolder extends ViewHolder {
    RowViewHolder(@NonNull View itemView) {
      super(itemView, R.id.row_station_name);
      StationRow.setUp(itemView);
      // Whole row reacts, not only the name
      radioTextView.setOnClickListener(null);
      radioTextView.setOnLongClickListener(null);
      radioTextView.setClickable(false);
      radioTextView.setLongClickable(false);
      itemView.setOnClickListener(v -> listener.onClick(radio));
      itemView.setOnLongClickListener(v -> ((Listener) listener).onLongClick(radio.getWebPageUri()));
    }

    @Override
    void setView(@NonNull Radio radio) {
      this.radio = radio;
      StationRow.bind(itemView, radio, radio == currentRadio);
    }
  }

  // Letter heading; not clickable
  public class SectionViewHolder extends ViewHolder {
    SectionViewHolder(@NonNull View itemView) {
      super(itemView);
      radioTextView.setOnClickListener(null);
      radioTextView.setOnLongClickListener(null);
      radioTextView.setClickable(false);
      radioTextView.setLongClickable(false);
    }

    void setSection(@NonNull String section) {
      radioTextView.setText(section);
    }
  }

  public interface CurrentRadioListenerSetter {
    void setListener(@Nullable Consumer<Radio> listener);
  }

  public interface Listener extends RadiosDisplayAdapter.Listener {
    boolean onLongClick(@Nullable Uri webPageUri);
  }

  @Override
  public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
    super.onAttachedToRecyclerView(recyclerView);
    attachedRecyclerView = recyclerView;
  }

  public class ViewHolder extends RadiosDisplayAdapter<?>.ViewHolder {
    private final int backgroundColor;
    private final int currentBackgroundColor;
    private final int textColor;
    @NonNull
    private final Context context;
    // Tile geometry: logo + two lines of name + vertical padding
    private int tileIconSize = 0;

    ViewHolder(@NonNull View itemView) {
      this(itemView, R.id.row_radio_name_text_view);
    }

    ViewHolder(@NonNull View itemView, int textViewId) {
      super(itemView, textViewId);
      // Neutral tiles; the playing radio uses the accent colour
      backgroundColor = getTextViewColor(R.attr.barColor);
      currentBackgroundColor = getTextViewColor(R.attr.appAccent);
      textColor = getTextViewColor(android.R.attr.textColorPrimary);
      radioTextView.setOnLongClickListener(v -> ((Listener) listener).onLongClick(radio.getWebPageUri()));
      context = itemView.getContext();
    }

    @Override
    void setView(@NonNull Radio radio) {
      super.setView(radio);
      final boolean isCurrent = (radio == currentRadio);
      final float density = context.getResources().getDisplayMetrics().density;
      final GradientDrawable background = new GradientDrawable();
      background.setColor(isCurrent ? currentBackgroundColor : backgroundColor);
      background.setCornerRadius(5 * density);
      radioTextView.setBackground(background);
      radioTextView.setTextColor(isCurrent ? Color.WHITE : textColor);
      final boolean isTile = isTileLayout.getAsBoolean();
      // Tiles: centred under the logo. Rows: left-aligned, just after the logo.
      radioTextView.setGravity(isTile ? Gravity.CENTER : (Gravity.START | Gravity.CENTER_VERTICAL));
      radioTextView.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
      final int margin = context.getResources().getDimensionPixelSize(R.dimen.app_horizontal_margin);
      // Tiles fill their grid cell: same gap between tiles in both directions
      int tileWidth = context.getResources().getDimensionPixelSize(R.dimen.tile_size);
      if (isTile && (attachedRecyclerView != null) && (attachedRecyclerView.getLayoutManager() instanceof GridLayoutManager)) {
        final int innerWidth = attachedRecyclerView.getWidth() - attachedRecyclerView.getPaddingStart() - attachedRecyclerView.getPaddingEnd();
        final int spanCount = ((GridLayoutManager) attachedRecyclerView.getLayoutManager()).getSpanCount();
        if (innerWidth > 0) {
          tileWidth = (innerWidth / spanCount) - 2 * margin;
        }
      }
      final int verticalPadding = Math.round((isTile ? 10 : 2) * density);
      final int drawablePadding = Math.round(4 * density);
      radioTextView.setPadding(radioTextView.getPaddingLeft(), verticalPadding, radioTextView.getPaddingRight(), verticalPadding);
      radioTextView.setCompoundDrawablePadding(isTile ? drawablePadding : Math.round(8 * density));
      tileIconSize = Math.round(tileWidth * 0.55f);
      radioTextView.getLayoutParams().width = ViewGroup.LayoutParams.MATCH_PARENT;
      radioTextView.setMaxLines(isTile ? 3 : 2);
      radioTextView.getLayoutParams().height = isTile ?
        // Room for the logo, two lines of name and a smaller line for what's playing (kept on all tiles: even grid)
        (2 * verticalPadding + tileIconSize + drawablePadding + 2 * radioTextView.getLineHeight() +
          Math.round(radioTextView.getLineHeight() * TRACK_SIZE) + Math.round(2 * density)) :
        context.getResources().getDimensionPixelSize(R.dimen.row_height);
    }

    // Tiles: what's playing, smaller and dimmer, under the name
    @NonNull
    @Override
    CharSequence getDisplayText() {
      final String track = isTileLayout.getAsBoolean() ?
        NowPlayingFeeds.get(StationCatalog.get(context).getEntry(radio.getCatalogId())) : null;
      if (track == null) {
        return radio.getName();
      }
      final SpannableStringBuilder text = new SpannableStringBuilder(radio.getName()).append('\n');
      final int start = text.length();
      text.append(track);
      text.setSpan(new RelativeSizeSpan(TRACK_SIZE), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      text.setSpan(new ForegroundColorSpan(ColorUtils.setAlphaComponent(radioTextView.getCurrentTextColor(), 170)),
        start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      return text;
    }

    @Override
    int getIconWidth() {
      return isTileLayout.getAsBoolean() ? tileIconSize : super.getIconWidth();
    }

    @Override
    void setImage(@NonNull BitmapDrawable bitmapDrawable) {
      final boolean isTile = isTileLayout.getAsBoolean();
      radioTextView
        .setCompoundDrawablesRelativeWithIntrinsicBounds(
          isTile ? null : bitmapDrawable,
          isTile ? bitmapDrawable : null,
          null,
          null);
    }

    private int getDominantColor(@NonNull Bitmap bitmap) {
      return Radio.createScaledBitmap(bitmap, 1).getPixel(0, 0);
    }

    private int getTextViewColor(int color) {
      return UiUtils.getThemeAttributeColor(radioTextView.getContext(), color);
    }
  }
}