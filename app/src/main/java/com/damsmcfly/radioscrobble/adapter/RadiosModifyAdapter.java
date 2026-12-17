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

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.Radios;

import java.util.List;
import java.util.function.ObjIntConsumer;

public class RadiosModifyAdapter extends RadiosDisplayAdapter<RadiosModifyAdapter.ViewHolder> {
  @NonNull
  private final NestedScrollView nestedScrollView;
  @NonNull
  private final Runnable onMove;
  @NonNull
  private final ObjIntConsumer<Radio> onRemove;
  // Favorites: edit and reorder. Whole list (alphabetical): edit only.
  private final boolean isReorderable;
  // Set while a drag moves a station: the move is shown by the drag itself
  private boolean isMoving = false;

  public RadiosModifyAdapter(
    @NonNull RecyclerView recyclerView,
    @NonNull Listener listener,
    @NonNull NestedScrollView nestedScrollView,
    @NonNull Runnable onMove,
    @NonNull ObjIntConsumer<Radio> onRemove) {
    // Same stations, same order as the list being edited
    super(Radios.getInstance()::getActuallySelectedRadios, R.layout.row_modify_radio, recyclerView, listener);
    isReorderable = Radios.isPreferred();
    this.nestedScrollView = nestedScrollView;
    this.onMove = onMove;
    this.onRemove = onRemove;
    // RecyclerView shall be defined for Adapter
    new ItemTouchHelper(new RadioItemTouchHelperCallback()).attachToRecyclerView(recyclerView);
  }

  @Override
  @NonNull
  public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    return new ViewHolder(getView(parent));
  }

  // Displayed list is a filtered or sorted copy: positions differ from the Radios ones
  @Override
  void onRadiosUpdate(@NonNull Runnable indexedUpdate) {
    onRadiosUpdate();
  }

  @Override
  void onRadiosUpdate() {
    if (isMoving || !Radios.isInit()) {
      return;
    }
    final List<Radio> oldRadios = getRadios();
    setRadios();
    final List<Radio> newRadios = getRadios();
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
        return oldRadios.get(oldItemPosition) == newRadios.get(newItemPosition);
      }

      @Override
      public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
        return true;
      }
    }).dispatchUpdatesTo(this);
    onCountChange();
  }

  public class ViewHolder extends RadiosDisplayAdapter<?>.ViewHolder {
    @NonNull
    private final ImageButton preferredImageButton;

    ViewHolder(@NonNull View itemView) {
      super(itemView, R.id.row_modify_radio_text_view);
      preferredImageButton = itemView.findViewById(R.id.row_radio_preferred_image_button);
      // Edit icon: same as tapping the row, opens the station's edit page
      preferredImageButton.setOnClickListener(v -> listener.onClick(radio));
      // Drag handle only where the order can be changed
      itemView.findViewById(R.id.row_modify_radio_move_image_button).setVisibility(isReorderable ? View.VISIBLE : View.GONE);
    }

    @Override
    void setView(@NonNull Radio radio) {
      super.setView(radio);
      preferredImageButton.setContentDescription(radioTextView.getContext().getString(R.string.title_item_modify));
    }
  }

  private class RadioItemTouchHelperCallback extends ItemTouchHelper.Callback {
    private static final int DRAG_FLAGS = ItemTouchHelper.UP | ItemTouchHelper.DOWN;
    private static final int IDLE_FLAGS = ItemTouchHelper.START | ItemTouchHelper.END;
    private boolean isMoved;
    private final Paint swipePaint = new Paint();
    @Nullable
    private Drawable trash;

    @Override
    public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
      super.clearView(recyclerView, viewHolder);
      // Write once, after drag gesture is fully complete
      if (isMoved) {
        isMoved = false;
        Radios.getInstance().write();
      }
    }

    @Override
    public int getMovementFlags(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
      return makeMovementFlags(isReorderable ? DRAG_FLAGS : 0, IDLE_FLAGS);
    }

    @Override
    public boolean onMove(
      @NonNull RecyclerView recyclerView,
      @NonNull RecyclerView.ViewHolder viewHolder,
      @NonNull RecyclerView.ViewHolder targetViewHolder) {
      onMove.run();
      final int from = viewHolder.getAbsoluteAdapterPosition();
      final int to = targetViewHolder.getAbsoluteAdapterPosition();
      final List<Radio> radios = getRadios();
      if ((from < 0) || (to < 0) || (from >= radios.size()) || (to >= radios.size())) {
        return false;
      }
      // Favorites swap their places in the whole list
      final Radios allRadios = Radios.getInstance();
      isMoving = true;
      final boolean isSwapped = allRadios.swap(allRadios.indexOf(radios.get(from)), allRadios.indexOf(radios.get(to)));
      isMoving = false;
      if (isSwapped) {
        setRadios();
        notifyItemMoved(from, to);
        isMoved = true;
        return true;
      }
      return false;
    }

    @Override
    public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
      final Radio radio = getRadios().get(viewHolder.getAbsoluteAdapterPosition());
      final Radios allRadios = Radios.getInstance();
      // Index in the whole list, for Undo
      final int index = allRadios.indexOf(radio);
      onRemove.accept(allRadios.remove(index), index);
    }

    @Override
    public void onChildDraw(
      @NonNull Canvas c,
      @NonNull RecyclerView recyclerView,
      @NonNull RecyclerView.ViewHolder viewHolder,
      float dX,
      float dY,
      int actionState,
      boolean isCurrentlyActive) {
      // Swipe to delete: red background and bin, as in the history
      if ((actionState == ItemTouchHelper.ACTION_STATE_SWIPE) && (dX != 0)) {
        final View itemView = viewHolder.itemView;
        swipePaint.setColor(0xFFC62828);
        if (dX > 0) {
          c.drawRect(itemView.getLeft(), itemView.getTop(), itemView.getLeft() + dX, itemView.getBottom(), swipePaint);
        } else {
          c.drawRect(itemView.getRight() + dX, itemView.getTop(), itemView.getRight(), itemView.getBottom(), swipePaint);
        }
        if (trash == null) {
          trash = ContextCompat.getDrawable(itemView.getContext(), R.drawable.ic_delete_white_24dp);
        }
        if (trash != null) {
          final int size = trash.getIntrinsicWidth();
          final int margin = Math.round(20 * itemView.getResources().getDisplayMetrics().density);
          final int top = itemView.getTop() + (itemView.getHeight() - size) / 2;
          // Shown once the row has moved enough to uncover it
          if (Math.abs(dX) > margin) {
            final int left = (dX > 0) ? (itemView.getLeft() + margin) : (itemView.getRight() - margin - size);
            trash.setBounds(left, top, left + size, top + size);
            trash.draw(c);
          }
        }
      }
      super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive);
      if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
        final Rect visible = new Rect();
        nestedScrollView.getGlobalVisibleRect(visible);
        final View itemView = viewHolder.itemView;
        final int[] location = new int[2];
        itemView.getLocationInWindow(location);
        final int itemHeight = itemView.getHeight();
        final int step = itemHeight / 6;
        if ((dY < 0) && (location[1] < visible.top + itemHeight)) {
          nestedScrollView.smoothScrollBy(0, -step);
        } else if ((dY > 0) && (location[1] + itemHeight > visible.bottom - nestedScrollView.getPaddingBottom() - itemHeight)) {
          nestedScrollView.smoothScrollBy(0, step);
        }
      }
    }
  }
}