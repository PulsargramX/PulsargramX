/*
 * This file is a part of Telegram X
 * Copyright © 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package org.thunderdog.challegram.mediaview.paint.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;

import androidx.annotation.NonNull;

import org.thunderdog.challegram.tool.Screen;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.animator.BoolAnimator;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.core.ColorUtils;

import java.util.Collections;

/**
 * Vertical brush size control tucked into the edge of the canvas. Touching it pulls it out, and
 * its head follows value changes smoothly. Also adjustable with accessibility scroll actions, so
 * it does not rely on the edge gesture alone.
 */
public class PaintSizeSlider extends View implements FactorAnimator.Target {
  public interface Listener {
    void onSizeChanged (PaintSizeSlider slider, float value, boolean isFinal);
  }

  private float value = .25f;
  private boolean dragging;
  private int color = 0xffffffff;
  private Listener listener;

  private final Paint trackPaint, thumbPaint;
  private final Path track = new Path();
  private final RectF arc = new RectF();

  private static final int ANIMATOR_SHOW = 0;
  private static final int ANIMATOR_VALUE = 1;
  private final BoolAnimator showAnimator = new BoolAnimator(ANIMATOR_SHOW, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 200L);
  private final FactorAnimator valueAnimator = new FactorAnimator(ANIMATOR_VALUE, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 220L, value);

  public PaintSizeSlider (Context context) {
    super(context);
    trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    trackPaint.setColor(0x40ffffff);
    trackPaint.setShadowLayer(Screen.dp(3f), 0, Screen.dp(1f), 0x26000000);
    thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    thumbPaint.setColor(0xffffffff);
    thumbPaint.setShadowLayer(Screen.dp(4f), 0, Screen.dp(2f), 0x50000000);
    setFocusable(true);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
  }

  public void setListener (Listener listener) {
    this.listener = listener;
  }

  public void setValue (float value) {
    setValue(value, false);
  }

  /** Sets the value; when animated, the head slides to it, such as after switching tools. */
  public void setValue (float value, boolean animated) {
    value = Math.max(0f, Math.min(1f, value));
    if (dragging) {
      animated = false;
    }
    if (animated && isShown()) {
      valueAnimator.animateTo(value);
    } else {
      valueAnimator.forceFactor(value);
      invalidate();
    }
    if (this.value != value) {
      this.value = value;
      if (!dragging) {
        updateGestureExclusion();
      }
    }
  }

  public float getValue () {
    return value;
  }

  public void setPreviewColor (int color) {
    if (this.color != color) {
      this.color = color;
      invalidate();
    }
  }

  private float getTrackTop () {
    return Screen.dp(16f);
  }

  private float getTrackBottom () {
    return getMeasuredHeight() - Screen.dp(16f);
  }

  private float getThumbY () {
    return getThumbY(value);
  }

  private float getThumbY (float value) {
    float top = getTrackTop() + Screen.dp(TRACK_TOP_RADIUS);
    float bottom = getTrackBottom() - Screen.dp(TRACK_BOTTOM_RADIUS) * 1.5f;
    return bottom - (bottom - top) * value;
  }

  private static final float PULL_DISTANCE = 32f;
  private static final float TRACK_TOP_RADIUS = 16f;
  private static final float TRACK_BOTTOM_RADIUS = 3f;
  private static final float TUCKED_WIDTH = 3f;

  @Override
  public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
    invalidate();
  }

  private float dragStartY, dragStartValue;

  private void setValueFromTouch (float y, boolean isFinal) {
    // Relative to where the finger went down, so grabbing near the head never makes it jump.
    float trackHeight = Math.max(1f, getTrackBottom() - getTrackTop());
    setValue(dragStartValue + (dragStartY - y) / trackHeight);
    if (listener != null) {
      listener.onSizeChanged(this, value, isFinal);
    }
  }

  @SuppressWarnings("ClickableViewAccessibility")
  @Override
  public boolean onTouchEvent (MotionEvent e) {
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN: {
        if (e.getX() > Screen.dp(PULL_DISTANCE) || e.getY() < getTrackTop() - Screen.dp(24f) || e.getY() > getTrackBottom() + Screen.dp(24f)) {
          return false;
        }
        dragging = true;
        showAnimator.setValue(true, true);
        dragStartY = e.getY();
        dragStartValue = value;
        getParent().requestDisallowInterceptTouchEvent(true);
        invalidate();
        return true;
      }
      case MotionEvent.ACTION_MOVE: {
        if (dragging) {
          setValueFromTouch(e.getY(), false);
        }
        return dragging;
      }
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL: {
        if (dragging) {
          dragging = false;
          showAnimator.setValue(false, true);
          setValueFromTouch(e.getY(), true);
          invalidate();
          updateGestureExclusion();
        }
        return true;
      }
    }
    return false;
  }

  // System back gesture

  @Override
  protected void onLayout (boolean changed, int left, int top, int right, int bottom) {
    super.onLayout(changed, left, top, right, bottom);
    updateGestureExclusion();
  }

  private final Rect exclusionRect = new Rect();
  private boolean gestureExclusionEnabled;

  /** Enables {@link #updateGestureExclusion()} while the editor is open; disabling clears it. */
  public void setGestureExclusionEnabled (boolean enabled) {
    if (this.gestureExclusionEnabled != enabled) {
      this.gestureExclusionEnabled = enabled;
      updateGestureExclusion();
    }
  }

  @Override
  protected void onDetachedFromWindow () {
    super.onDetachedFromWindow();
    clearGestureExclusion();
  }

  @Override
  protected void onVisibilityChanged (@NonNull View changedView, int visibility) {
    super.onVisibilityChanged(changedView, visibility);
    updateGestureExclusion();
  }

  private void clearGestureExclusion () {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !exclusionRect.isEmpty()) {
      exclusionRect.setEmpty();
      setSystemGestureExclusionRects(Collections.emptyList());
    }
  }

  /**
   * Keeps the edge back gesture away from a band around the slider head only, the way the
   * mainline editor does, so the rest of the screen edge still navigates back.
   * Applies only while the editor is open and the slider is shown.
   */
  private void updateGestureExclusion () {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
      return;
    }
    if (!gestureExclusionEnabled || !isAttachedToWindow() || !isShown() || getMeasuredHeight() == 0) {
      clearGestureExclusion();
      return;
    }
    int half = Screen.dp(90f);
    int center = (int) getThumbY();
    int top = Math.max(0, center - half);
    int bottom = Math.min(getMeasuredHeight(), center + half);
    if (exclusionRect.top != top || exclusionRect.bottom != bottom || exclusionRect.right != getMeasuredWidth()) {
      exclusionRect.set(0, top, getMeasuredWidth(), bottom);
      setSystemGestureExclusionRects(Collections.singletonList(new Rect(exclusionRect)));
    }
  }

  private static float lerp (float from, float to, float factor) {
    return from + (to - from) * factor;
  }

  @Override
  protected void onDraw (Canvas c) {
    // Tucked into the edge as a thin line with half of the head showing, like the mainline editor;
    // while held, it slides out and widens, and the head shows the size in the brush color.
    float show = showAnimator.getFloatValue();
    float shownValue = valueAnimator.getFactor();
    float x = Screen.dp(PULL_DISTANCE) * show;
    float top = getTrackTop(), bottom = getTrackBottom();
    float bigRadius = lerp(Screen.dp(TUCKED_WIDTH), Screen.dp(TRACK_TOP_RADIUS), show);
    float smallRadius = lerp(Screen.dp(TUCKED_WIDTH), Screen.dp(TRACK_BOTTOM_RADIUS), show);

    track.rewind();
    track.moveTo(x, top);
    arc.set(x - bigRadius, top, x + bigRadius, top + bigRadius * 2f);
    track.arcTo(arc, -90, 90);
    track.lineTo(x + smallRadius, bottom - smallRadius);
    arc.set(x - smallRadius, bottom - smallRadius * 2f, x + smallRadius, bottom);
    track.arcTo(arc, 0, 180);
    track.lineTo(x - bigRadius, top + bigRadius);
    arc.set(x - bigRadius, top, x + bigRadius, top + bigRadius * 2f);
    track.arcTo(arc, -180, 90);
    track.close();
    c.drawPath(track, trackPaint);

    float minRadius = Screen.dp(TRACK_BOTTOM_RADIUS) * 1.5f;
    float sizeRadius = lerp(minRadius, Screen.dp(TRACK_TOP_RADIUS), shownValue);
    float radius = lerp(Screen.dp(12f), sizeRadius, show);
    thumbPaint.setColor(ColorUtils.fromToArgb(0xffffffff, color | 0xff000000, show));
    c.drawCircle(x, getThumbY(shownValue), radius, thumbPaint);
  }

  // Accessibility

  @Override
  public void onInitializeAccessibilityNodeInfo (AccessibilityNodeInfo info) {
    super.onInitializeAccessibilityNodeInfo(info);
    info.setClassName(SeekBar.class.getName());
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.KITKAT) {
      info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 100f, value * 100f));
    }
    info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
    info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
  }

  @Override
  public boolean performAccessibilityAction (int action, Bundle arguments) {
    if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
      setValue(value + (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? .1f : -.1f));
      if (listener != null) {
        listener.onSizeChanged(this, value, true);
      }
      sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
      return true;
    }
    return super.performAccessibilityAction(action, arguments);
  }
}
