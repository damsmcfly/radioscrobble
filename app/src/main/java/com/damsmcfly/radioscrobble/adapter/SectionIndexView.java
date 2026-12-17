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

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.radioscrobble.R;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

// Vertical A-Z strip: touching or sliding over a letter jumps to its section
public class SectionIndexView extends View {
  private static final float MAX_LETTER_HEIGHT_DP = 20;
  private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF backgroundRect = new RectF();
  private final int textColor;
  private final int selectedColor;
  private final float maxLetterHeight;
  private final float radius;
  @NonNull
  private List<String> sections = new ArrayList<>();
  @Nullable
  private Consumer<String> listener;
  private int selected = -1;

  public SectionIndexView(@NonNull Context context, @Nullable AttributeSet attrs) {
    super(context, attrs);
    final float density = getResources().getDisplayMetrics().density;
    maxLetterHeight = MAX_LETTER_HEIGHT_DP * density;
    radius = 5 * density;
    textColor = UiUtils.getThemeAttributeColor(context, android.R.attr.textColorSecondary);
    selectedColor = UiUtils.getThemeAttributeColor(context, R.attr.appAccent);
    textPaint.setTextAlign(Paint.Align.CENTER);
    textPaint.setTypeface(Typeface.DEFAULT_BOLD);
    textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11, getResources().getDisplayMetrics()));
    backgroundPaint.setColor(UiUtils.getThemeAttributeColor(context, R.attr.barButtonColor));
  }

  public void setSections(@NonNull List<String> sections) {
    if (!this.sections.equals(sections)) {
      this.sections = new ArrayList<>(sections);
      selected = -1;
      invalidate();
    }
  }

  public void setListener(@Nullable Consumer<String> listener) {
    this.listener = listener;
  }

  private float getStep() {
    final float available = getHeight() - getPaddingTop() - getPaddingBottom();
    return sections.isEmpty() ? 0 : Math.min(maxLetterHeight, available / sections.size());
  }

  // Letters are centred vertically
  private float getLettersTop() {
    final float available = getHeight() - getPaddingTop() - getPaddingBottom();
    return getPaddingTop() + (available - getStep() * sections.size()) / 2;
  }

  @Override
  protected void onDraw(@NonNull Canvas canvas) {
    super.onDraw(canvas);
    if (sections.isEmpty()) {
      return;
    }
    final float step = getStep();
    final float top = getLettersTop();
    final float x = getWidth() / 2f;
    if (selected >= 0) {
      backgroundRect.set(0, top - step / 4, getWidth(), top + step * sections.size() + step / 4);
      canvas.drawRoundRect(backgroundRect, radius, radius, backgroundPaint);
    }
    final float textOffset = (textPaint.ascent() + textPaint.descent()) / 2;
    for (int i = 0; i < sections.size(); i++) {
      textPaint.setColor((i == selected) ? selectedColor : textColor);
      canvas.drawText(sections.get(i), x, top + step * i + step / 2 - textOffset, textPaint);
    }
  }

  @SuppressLint("ClickableViewAccessibility")
  @Override
  public boolean onTouchEvent(@NonNull MotionEvent event) {
    if (sections.isEmpty()) {
      return false;
    }
    final float step = getStep();
    final float top = getLettersTop();
    final int index = (int) Math.floor((event.getY() - top) / step);
    if (event.getActionMasked() != MotionEvent.ACTION_MOVE) {
      Log.d("IndexDebug", "touch " + MotionEvent.actionToString(event.getActionMasked()) + " y=" + event.getY() +
        " index=" + index + " listener=" + (listener != null) + " shown=" + isShown());
    }
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        getParent().requestDisallowInterceptTouchEvent(true);
        // New gesture: always jumps, even to the letter of the previous one
        selected = -1;
        select(Math.max(0, Math.min(sections.size() - 1, index)));
        return true;
      case MotionEvent.ACTION_MOVE:
        select(Math.max(0, Math.min(sections.size() - 1, index)));
        return true;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        selected = -1;
        invalidate();
        return true;
      default:
        return super.onTouchEvent(event);
    }
  }

  private void select(int index) {
    Log.d("IndexDebug", "select " + index + " (was " + selected + ") listener=" + (listener != null));
    if (index != selected) {
      selected = index;
      performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
      invalidate();
      if (listener != null) {
        listener.accept(sections.get(index));
      }
    }
  }
}
