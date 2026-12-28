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

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.damsmcfly.radioscrobble.R;

// Ringing alarm: handle in the middle, slide left to snooze, right to dismiss.
// Released before the end, the handle springs back and nothing happens.
public class AlarmSlider extends View {
  // Share of the travel that confirms the action
  private static final float CONFIRM = 0.85f;
  private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint trackStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint subLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint chevronPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF trackRect = new RectF();
  @Nullable
  private final Drawable icon;
  private final float density;
  @NonNull
  private String snoozeLabel = "";
  @NonNull
  private String snoozeSubLabel = "";
  @NonNull
  private String dismissLabel = "";
  // Handle offset from the centre, in px
  private float offset = 0;
  private float touchStartX;
  private boolean isDragging = false;
  private boolean isDone = false;
  @Nullable
  private Listener listener;
  @Nullable
  private ValueAnimator animator;

  public AlarmSlider(@NonNull Context context, @Nullable AttributeSet attrs) {
    super(context, attrs);
    density = getResources().getDisplayMetrics().density;
    trackPaint.setColor(0x22FFFFFF);
    trackStrokePaint.setColor(0x3DFFFFFF);
    trackStrokePaint.setStyle(Paint.Style.STROKE);
    trackStrokePaint.setStrokeWidth(density);
    handlePaint.setColor(UiUtils.getThemeAttributeColor(context, R.attr.appAccent));
    labelPaint.setColor(0xEBFFFFFF);
    labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    labelPaint.setTextSize(sp(18));
    subLabelPaint.setColor(0x99FFFFFF);
    subLabelPaint.setTextSize(sp(13));
    chevronPaint.setColor(0x82FFFFFF);
    chevronPaint.setTextSize(sp(28));
    icon = ContextCompat.getDrawable(context, R.drawable.ic_alarm_white_24dp);
    setContentDescription(context.getString(R.string.alarm_slider_hint));
  }

  public void setLabels(@NonNull String snoozeLabel, @NonNull String snoozeSubLabel, @NonNull String dismissLabel) {
    this.snoozeLabel = snoozeLabel;
    this.snoozeSubLabel = snoozeSubLabel;
    this.dismissLabel = dismissLabel;
    invalidate();
  }

  public void setListener(@Nullable Listener listener) {
    this.listener = listener;
  }

  private float sp(float value) {
    return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, getResources().getDisplayMetrics());
  }

  private float getRadius() {
    return getHeight() / 2f - 6 * density;
  }

  // Handle travel from the centre to either end
  private float getTravel() {
    return getWidth() / 2f - getHeight() / 2f;
  }

  @Override
  protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
    final int height = Math.round(88 * density);
    setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(height, heightMeasureSpec));
  }

  @Override
  protected void onDraw(@NonNull Canvas canvas) {
    super.onDraw(canvas);
    final float height = getHeight();
    final float half = height / 2f;
    trackRect.set(density, density, getWidth() - density, height - density);
    canvas.drawRoundRect(trackRect, half, half, trackPaint);
    canvas.drawRoundRect(trackRect, half, half, trackStrokePaint);
    // Labels fade as the handle covers them
    final float progress = Math.min(1, Math.abs(offset) / Math.max(1, getTravel()));
    final int snoozeAlpha = Math.round(255 * ((offset < 0) ? (1 - progress) : 1));
    final int dismissAlpha = Math.round(255 * ((offset > 0) ? (1 - progress) : 1));
    final float textY = half - (labelPaint.descent() + labelPaint.ascent()) / 2;
    // Snooze, on the left
    final float left = 22 * density;
    chevronPaint.setAlpha(Math.round(130 * snoozeAlpha / 255f));
    canvas.drawText("‹", left, half - (chevronPaint.descent() + chevronPaint.ascent()) / 2, chevronPaint);
    labelPaint.setAlpha(Math.round(235 * snoozeAlpha / 255f));
    subLabelPaint.setAlpha(Math.round(153 * snoozeAlpha / 255f));
    final float snoozeX = left + 28 * density;
    if (snoozeSubLabel.isEmpty()) {
      canvas.drawText(snoozeLabel, snoozeX, textY, labelPaint);
    } else {
      canvas.drawText(snoozeLabel, snoozeX, textY - 8 * density, labelPaint);
      canvas.drawText(snoozeSubLabel, snoozeX, textY + 12 * density, subLabelPaint);
    }
    // Dismiss, on the right
    final float right = getWidth() - 22 * density;
    chevronPaint.setAlpha(Math.round(130 * dismissAlpha / 255f));
    final float chevronWidth = chevronPaint.measureText("›");
    canvas.drawText("›", right - chevronWidth, half - (chevronPaint.descent() + chevronPaint.ascent()) / 2, chevronPaint);
    labelPaint.setAlpha(Math.round(235 * dismissAlpha / 255f));
    canvas.drawText(dismissLabel, right - chevronWidth - 8 * density - labelPaint.measureText(dismissLabel), textY, labelPaint);
    // Handle
    final float cx = getWidth() / 2f + offset;
    final float radius = getRadius();
    canvas.drawCircle(cx, half, radius, handlePaint);
    if (icon != null) {
      final int size = Math.round(radius);
      icon.setBounds(Math.round(cx - size / 2f), Math.round(half - size / 2f), Math.round(cx + size / 2f), Math.round(half + size / 2f));
      icon.draw(canvas);
    }
  }

  @SuppressLint("ClickableViewAccessibility")
  @Override
  public boolean onTouchEvent(@NonNull MotionEvent event) {
    if (isDone) {
      return false;
    }
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        // Only the handle can be grabbed
        if (Math.abs(event.getX() - (getWidth() / 2f + offset)) > getRadius() * 1.4f) {
          return false;
        }
        if (animator != null) {
          animator.cancel();
        }
        getParent().requestDisallowInterceptTouchEvent(true);
        touchStartX = event.getX() - offset;
        isDragging = true;
        return true;
      case MotionEvent.ACTION_MOVE:
        if (isDragging) {
          final float travel = getTravel();
          offset = Math.max(-travel, Math.min(travel, event.getX() - touchStartX));
          invalidate();
        }
        return true;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        if (!isDragging) {
          return false;
        }
        isDragging = false;
        final float travel = getTravel();
        if ((event.getActionMasked() == MotionEvent.ACTION_UP) && (Math.abs(offset) >= travel * CONFIRM)) {
          confirm(offset < 0);
        } else {
          springBack();
        }
        return true;
      default:
        return super.onTouchEvent(event);
    }
  }

  private void confirm(boolean isSnooze) {
    isDone = true;
    offset = isSnooze ? -getTravel() : getTravel();
    invalidate();
    performHapticFeedback((android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) ?
      HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.LONG_PRESS);
    if (listener != null) {
      if (isSnooze) {
        listener.onSnooze();
      } else {
        listener.onDismiss();
      }
    }
  }

  private void springBack() {
    animator = ValueAnimator.ofFloat(offset, 0);
    animator.setDuration(260);
    animator.setInterpolator(new OvershootInterpolator(1.4f));
    animator.addUpdateListener(animation -> {
      offset = (float) animation.getAnimatedValue();
      invalidate();
    });
    animator.start();
  }

  public interface Listener {
    void onSnooze();

    void onDismiss();
  }
}
