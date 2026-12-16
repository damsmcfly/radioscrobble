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


package com.watea.radio_upnp.activity;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.watea.radio_upnp.R;
import com.watea.radio_upnp.model.Radio;
import com.watea.radio_upnp.model.Radios;
import com.watea.radio_upnp.service.ListenHistory;
import com.watea.radio_upnp.service.TrackInfo;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Listens of all radios, newest first; a tap opens the now-playing card for that listen
public class HistoryFragment extends MainActivityFragment {
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final List<ListenHistory.Listen> listens = new ArrayList<>();
  private final Runnable onHistoryChanged = this::reload;
  @Nullable
  private RecyclerView.Adapter<RowHolder> adapter;
  @Nullable
  private TextView emptyTextView;

  // Time, plus the date when not today
  @NonNull
  static String formatTime(@NonNull Context context, long time) {
    final Date date = new Date(time);
    final String clock = DateFormat.getTimeFormat(context).format(date);
    return DateUtils.isToday(time) ? clock : clock + "  " + DateFormat.getDateFormat(context).format(date);
  }

  // Station logo if the station still exists
  @NonNull
  static Bitmap getRadioIcon(@NonNull Context context, @Nullable String radioId) {
    final Radio radio = (radioId == null) ? null : Radios.getInstance().getRadioFromId(radioId);
    return (radio == null) ? MainActivity.getDefaultIcon(context) : radio.getIcon();
  }

  @Override
  public void onResume() {
    super.onResume();
    ListenHistory.getInstance(requireContext()).addListener(onHistoryChanged);
    reload();
  }

  @Override
  public void onPause() {
    super.onPause();
    ListenHistory.getInstance(requireContext()).removeListener(onHistoryChanged);
  }

  @Override
  int getLayout() {
    return R.layout.content_history;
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
    return R.string.title_history;
  }

  @Override
  void onCreateView(@NonNull View view, @Nullable ViewGroup container) {
    final RecyclerView recyclerView = view.findViewById(R.id.history_recycler_view);
    emptyTextView = view.findViewById(R.id.history_empty_text_view);
    recyclerView.setLayoutManager(new LinearLayoutManager(view.getContext()));
    adapter = new RecyclerView.Adapter<RowHolder>() {
      @NonNull
      @Override
      public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new RowHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.row_playlist, parent, false));
      }

      @Override
      public void onBindViewHolder(@NonNull RowHolder holder, int position) {
        holder.bind(listens.get(position));
      }

      @Override
      public int getItemCount() {
        return listens.size();
      }
    };
    recyclerView.setAdapter(adapter);
  }

  private void reload() {
    if (getContext() == null) {
      return;
    }
    listens.clear();
    listens.addAll(ListenHistory.getInstance(getContext()).getListens());
    if (adapter != null) {
      adapter.notifyDataSetChanged();
    }
    if (emptyTextView != null) {
      emptyTextView.setVisibility(listens.isEmpty() ? View.VISIBLE : View.GONE);
    }
  }

  private class RowHolder extends RecyclerView.ViewHolder {
    @NonNull
    private final ImageView artworkImageView;
    @NonNull
    private final TextView informationTextView;
    @NonNull
    private final TextView albumTextView;
    @NonNull
    private final TextView dateTextView;
    @Nullable
    private ListenHistory.Listen listen;

    RowHolder(@NonNull View itemView) {
      super(itemView);
      artworkImageView = itemView.findViewById(R.id.row_playlist_artwork_image_view);
      informationTextView = itemView.findViewById(R.id.row_playlist_information_text_view);
      albumTextView = itemView.findViewById(R.id.row_playlist_album_text_view);
      dateTextView = itemView.findViewById(R.id.row_playlist_date_text_view);
      final GradientDrawable rounded = new GradientDrawable();
      rounded.setCornerRadius(5 * itemView.getResources().getDisplayMetrics().density);
      artworkImageView.setBackground(rounded);
      artworkImageView.setClipToOutline(true);
      itemView.setOnClickListener(v -> {
        if (listen != null) {
          getMainActivity().getPlayerController().getNowPlayingCard().showListen(listen);
        }
      });
      // Long press copies the track
      itemView.setOnLongClickListener(v -> {
        if (listen != null) {
          final ClipboardManager clipboard = (ClipboardManager) v.getContext().getSystemService(Context.CLIPBOARD_SERVICE);
          clipboard.setPrimaryClip(ClipData.newPlainText("", listen.information));
          tell(R.string.copied_to_clipboard);
        }
        return true;
      });
    }

    void bind(@NonNull ListenHistory.Listen listen) {
      this.listen = listen;
      final Context context = itemView.getContext();
      informationTextView.setText(listen.information);
      albumTextView.setText(listen.album);
      albumTextView.setVisibility((listen.album == null) ? View.GONE : View.VISIBLE);
      final String time = formatTime(context, listen.time);
      dateTextView.setText((listen.radioName == null) ? time : time + "  ·  " + listen.radioName);
      artworkImageView.setImageBitmap(getRadioIcon(context, listen.radioId));
      final String url = listen.thumbnailUrl;
      artworkImageView.setTag(url);
      if (url != null) {
        executor.execute(() -> {
          final Bitmap bitmap = TrackInfo.getBitmap(url);
          handler.post(() -> {
            // Row may have been reused meanwhile
            if ((bitmap != null) && url.equals(artworkImageView.getTag())) {
              artworkImageView.setImageBitmap(bitmap);
            }
          });
        });
      }
    }
  }
}
