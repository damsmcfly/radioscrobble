/*
 * Copyright (c) 2026. damsmcfly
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

import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.StationCatalog;
import com.damsmcfly.radioscrobble.service.NowPlayingFeeds;

// Station row (layout row_station): logo | name, location, formats and genres.
// Shared by the search results and the radio list in row layout.
public final class StationRow {
  private StationRow() {
  }

  // Once per view: rounded logo
  public static void setUp(@NonNull View itemView) {
    final ImageView iconImageView = itemView.findViewById(R.id.row_station_icon);
    final GradientDrawable rounded = new GradientDrawable();
    rounded.setCornerRadius(5 * itemView.getResources().getDisplayMetrics().density);
    iconImageView.setBackground(rounded);
    iconImageView.setClipToOutline(true);
  }

  // Playing station: name in accent colour
  public static void bind(@NonNull View itemView, @NonNull Radio radio, boolean isPlaying) {
    final StationCatalog.Entry entry = StationCatalog.get(itemView.getContext()).getEntry(radio.getCatalogId());
    ((ImageView) itemView.findViewById(R.id.row_station_icon)).setImageBitmap(radio.getIcon());
    final TextView nameTextView = itemView.findViewById(R.id.row_station_name);
    nameTextView.setText(radio.getName());
    nameTextView.setTextColor(UiUtils.getThemeAttributeColor(itemView.getContext(),
      isPlaying ? R.attr.appAccent : android.R.attr.textColorPrimary));
    // What's playing, when the station has a now-playing feed
    bindNowPlaying(itemView.findViewById(R.id.row_station_now_playing), NowPlayingFeeds.getShown(radio, entry), false);
    setText(itemView.findViewById(R.id.row_station_location), (entry == null) ? null : entry.location);
    setText(itemView.findViewById(R.id.row_station_tags), (entry == null) ? null : entry.getTagsLabel());
  }

  // "♪ Artist - Title" in a pill, scrolling slowly when too long; white on the accent background
  public static void bindNowPlaying(@NonNull TextView view, @Nullable String track, boolean isOnAccent) {
    if (track == null) {
      view.setSelected(false);
      view.setVisibility(View.GONE);
      return;
    }
    final android.content.Context context = view.getContext();
    final int textColor = isOnAccent ? android.graphics.Color.WHITE :
      UiUtils.getThemeAttributeColor(context, android.R.attr.textColorPrimary);
    final int noteColor = isOnAccent ? android.graphics.Color.WHITE : UiUtils.getThemeAttributeColor(context, R.attr.appAccent);
    final android.text.SpannableString text = new android.text.SpannableString("♪ " + track);
    text.setSpan(new android.text.style.ForegroundColorSpan(noteColor), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    // Same text: kept, so the scrolling doesn't restart
    if (!text.toString().contentEquals(view.getText())) {
      view.setText(text);
    }
    view.setTextColor(androidx.core.graphics.ColorUtils.setAlphaComponent(textColor, 225));
    final GradientDrawable pill = new GradientDrawable();
    pill.setCornerRadius(100 * context.getResources().getDisplayMetrics().density);
    pill.setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(textColor, isOnAccent ? 0x40 : 0x24));
    view.setBackground(pill);
    view.setVisibility(View.VISIBLE);
    // Marquee runs on the selected view
    view.setSelected(true);
  }

  private static void setText(@NonNull TextView textView, @Nullable String text) {
    textView.setText(text);
    textView.setVisibility(((text == null) || text.isEmpty()) ? View.GONE : View.VISIBLE);
  }
}
