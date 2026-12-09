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
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.customview.widget.ExploreByTouchHelper;

import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.mediaview.paint.BrushStroke;
import org.thunderdog.challegram.mediaview.paint.MediaEntity;
import org.thunderdog.challegram.mediaview.paint.PaintBrush;
import org.thunderdog.challegram.mediaview.paint.PaintElement;
import org.thunderdog.challegram.mediaview.paint.PaintEntity;
import org.thunderdog.challegram.mediaview.paint.PaintState;
import org.thunderdog.challegram.mediaview.paint.ShapeDrawing;
import org.thunderdog.challegram.mediaview.paint.ShapeRecognizer;
import org.thunderdog.challegram.mediaview.paint.TextEntity;
import org.thunderdog.challegram.tool.Screen;

import java.util.List;

/**
 * Interactive paint surface. Lives inside the editor's transformed content layout, so touch
 * coordinates are already in image space: the painted image occupies (0, 0, width, height).
 */
public class PaintCanvasView extends SimpleDrawingView {
  public interface Callback {
    void onSelectionChanged (PaintCanvasView view, @Nullable Object selection);
    /** The already selected layer or shape was tapped or long-pressed. */
    void onSelectionActivated (PaintCanvasView view, Object selection, boolean longPress);
    void onTextTapped (PaintCanvasView view, TextEntity entity, int offset);
    void onTextEditingOutsideTap (PaintCanvasView view);
    void onDrawingStateChanged (PaintCanvasView view, boolean isDrawing);
    void onColorPicked (PaintCanvasView view, int color, boolean isFinal);
  }

  private static final int GESTURE_NONE = 0;
  private static final int GESTURE_DRAW = 1;
  private static final int GESTURE_MOVE = 2;
  private static final int GESTURE_HANDLE = 3;
  private static final int GESTURE_PICK_COLOR = 4;
  private static final int GESTURE_IGNORE = 5;
  private static final int GESTURE_TEXT = 6;

  private static final long DWELL_DELAY = 650;
  private static final long LONG_PRESS_DELAY = 450;

  private @Nullable Callback callback;

  private boolean drawingEnabled = true;
  private int brush = PaintBrush.PEN;
  private int color = PaintBrush.COLOR_RED;
  private float strokeWidth = PaintBrush.weightToWidth(PaintBrush.PEN, .25f);
  private boolean pickingColor;

  private @Nullable Object selection;
  private @Nullable TextEntity editingText;
  private int caretOffset = -1;
  private boolean caretVisible;

  private int gesture = GESTURE_NONE;
  private BrushStroke currentStroke;
  private float downX, downY, lastX, lastY;
  private long downTime;
  private boolean movedBeyondSlop;
  private boolean selectedOnDown;

  private PaintEntity entitySnapshot;
  private ShapeDrawing shapeSnapshot;
  private int activeHandle = -1;

  private boolean multiTouch;
  private float startDistance, startAngle, startScale, startRotation;
  private float startCenterX, startCenterY, startFocusX, startFocusY;
  private float startHalfWidth, startHalfHeight;

  private boolean guideVertical, guideHorizontal;

  private float pickX, pickY;
  private int pickedColor;

  private final Paint outlinePaint, handlePaint, handleStrokePaint, guidePaint, caretPaint, loupePaint;
  private final PaintAccessibilityHelper accessibilityHelper;

  public PaintCanvasView (Context context) {
    super(context);
    outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    outlinePaint.setStyle(Paint.Style.STROKE);
    outlinePaint.setColor(0xffffffff);
    handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    handlePaint.setColor(0xff3d9af5);
    handleStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    handleStrokePaint.setStyle(Paint.Style.STROKE);
    handleStrokePaint.setColor(0xffffffff);
    guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    guidePaint.setColor(0x99ffffff);
    caretPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    loupePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    accessibilityHelper = new PaintAccessibilityHelper(this);
    ViewCompat.setAccessibilityDelegate(this, accessibilityHelper);
  }

  public void setCallback (@Nullable Callback callback) {
    this.callback = callback;
  }

  public void setDrawingEnabled (boolean enabled) {
    this.drawingEnabled = enabled;
  }

  public void setBrush (int brush, int color, float strokeWidth) {
    this.brush = brush;
    this.color = color;
    this.strokeWidth = strokeWidth;
  }

  public void setPickingColor (boolean pickingColor) {
    if (this.pickingColor != pickingColor) {
      this.pickingColor = pickingColor;
      invalidate();
    }
  }

  public boolean isPickingColor () {
    return pickingColor;
  }

  public boolean isBusy () {
    return gesture != GESTURE_NONE && gesture != GESTURE_IGNORE;
  }

  @Override
  public void setPaintState (PaintState state) {
    if (this.state != state) {
      cancelGesture();
      selection = null;
      editingText = null;
    }
    super.setPaintState(state);
    accessibilityHelper.invalidateRoot();
  }

  @Override
  public void onSimpleDrawingsChanged (PaintState state) {
    super.onSimpleDrawingsChanged(state);
    if (selection != null && !isPresent(selection)) {
      setSelection(null);
    }
    accessibilityHelper.invalidateRoot();
  }

  private boolean isPresent (Object item) {
    if (state == null) {
      return false;
    }
    if (item instanceof PaintEntity) {
      return state.getEntities().contains(item);
    }
    return item instanceof PaintElement && state.getDrawings().contains(item);
  }

  // Selection

  @Nullable
  public Object getSelection () {
    return selection;
  }

  public void setSelection (@Nullable Object selection) {
    if (this.selection != selection) {
      this.selection = selection;
      invalidate();
      if (callback != null) {
        callback.onSelectionChanged(this, selection);
      }
    }
  }

  public void setEditingText (@Nullable TextEntity entity) {
    this.editingText = entity;
    this.caretOffset = -1;
    removeCallbacks(caretBlink);
    if (entity != null) {
      caretVisible = true;
      postDelayed(caretBlink, 530);
    }
    invalidate();
  }

  @Nullable
  public TextEntity getEditingText () {
    return editingText;
  }

  public void setCaretOffset (int offset) {
    this.caretOffset = offset;
    caretVisible = true;
    removeCallbacks(caretBlink);
    if (editingText != null) {
      postDelayed(caretBlink, 530);
    }
    invalidate();
  }

  private final Runnable caretBlink = new Runnable() {
    @Override
    public void run () {
      if (editingText != null) {
        caretVisible = !caretVisible;
        invalidate();
        postDelayed(this, 530);
      }
    }
  };

  // Geometry helpers

  /** Product of view scales up to the window: image pixels to screen pixels. */
  public float getScreenScale () {
    float scale = 1f;
    View view = this;
    while (view != null) {
      scale *= Math.abs(view.getScaleX());
      ViewParent parent = view.getParent();
      view = parent instanceof View ? (View) parent : null;
    }
    return Math.max(scale, .01f);
  }

  /** Rotation, in degrees, under which content looks upright on screen. */
  public float getUprightRotation () {
    float rotation = 0f;
    View view = this;
    while (view != null) {
      rotation += view.getRotation();
      ViewParent parent = view.getParent();
      view = parent instanceof View ? (View) parent : null;
    }
    return normalizeAngle(-rotation);
  }

  private static float normalizeAngle (float angle) {
    angle %= 360f;
    if (angle >= 180f) {
      angle -= 360f;
    } else if (angle < -180f) {
      angle += 360f;
    }
    return angle;
  }

  private float px (float dp) {
    return Screen.dp(dp) / getScreenScale();
  }

  private float getBase () {
    return BrushStroke.getBase(getMeasuredWidth(), getMeasuredHeight());
  }

  /** Visible center of this view in its own coordinates, to place new layers. */
  public void getVisibleCenter (float[] out) {
    out[0] = getMeasuredWidth() / 2f;
    out[1] = getMeasuredHeight() / 2f;
  }

  // Hit testing

  @Nullable
  private PaintEntity findEntity (float x, float y) {
    if (state == null) {
      return null;
    }
    List<PaintEntity> entities = state.getEntities();
    float slop = px(6f);
    for (int i = entities.size() - 1; i >= 0; i--) {
      PaintEntity entity = entities.get(i);
      if (entity.hitTest(x, y, getMeasuredWidth(), getMeasuredHeight(), slop)) {
        return entity;
      }
    }
    return null;
  }

  @Nullable
  private ShapeDrawing findShape (float x, float y) {
    if (state == null) {
      return null;
    }
    List<PaintElement> drawings = state.getDrawings();
    float slop = px(10f);
    for (int i = drawings.size() - 1; i >= 0; i--) {
      PaintElement element = drawings.get(i);
      if (element instanceof ShapeDrawing && hitShape((ShapeDrawing) element, x, y, slop)) {
        return (ShapeDrawing) element;
      }
    }
    return null;
  }

  private void toShapeLocal (ShapeDrawing shape, float x, float y, float[] out) {
    float cx = shape.centerX * getMeasuredWidth(), cy = shape.centerY * getMeasuredHeight();
    double rad = Math.toRadians(-shape.rotation);
    float dx = x - cx, dy = y - cy;
    out[0] = (float) (dx * Math.cos(rad) - dy * Math.sin(rad));
    out[1] = (float) (dx * Math.sin(rad) + dy * Math.cos(rad));
  }

  private final float[] tmpPoint = new float[2];

  private boolean hitShape (ShapeDrawing shape, float x, float y, float slop) {
    float base = getBase();
    toShapeLocal(shape, x, y, tmpPoint);
    float hw = shape.halfWidth * base + slop, hh = Math.max(shape.halfHeight * base, shape.strokeWidth * base * 2f) + slop;
    return Math.abs(tmpPoint[0]) <= hw && Math.abs(tmpPoint[1]) <= hh;
  }

  /** Handle positions in image space for the current selection. */
  private int getHandles (float[] out) {
    if (selection instanceof PaintEntity) {
      PaintEntity entity = (PaintEntity) selection;
      float base = getBase();
      float hw = entity.getScaledWidth(base) / 2f + px(8f);
      float cx = entity.centerX * getMeasuredWidth(), cy = entity.centerY * getMeasuredHeight();
      double rad = Math.toRadians(entity.rotation);
      float dx = (float) Math.cos(rad) * hw, dy = (float) Math.sin(rad) * hw;
      out[0] = cx - dx;
      out[1] = cy - dy;
      out[2] = cx + dx;
      out[3] = cy + dy;
      return 2;
    }
    if (selection instanceof ShapeDrawing) {
      ShapeDrawing shape = (ShapeDrawing) selection;
      float base = getBase();
      float cx = shape.centerX * getMeasuredWidth(), cy = shape.centerY * getMeasuredHeight();
      double rad = Math.toRadians(shape.rotation);
      float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
      float hw = shape.halfWidth * base, hh = shape.halfHeight * base;
      if (shape.shape == ShapeDrawing.ARROW) {
        out[0] = cx - cos * hw;
        out[1] = cy - sin * hw;
        out[2] = cx + cos * hw;
        out[3] = cy + sin * hw;
        return 2;
      }
      float[][] corners = {{-hw, -hh}, {hw, -hh}, {hw, hh}, {-hw, hh}};
      for (int i = 0; i < 4; i++) {
        out[i * 2] = cx + corners[i][0] * cos - corners[i][1] * sin;
        out[i * 2 + 1] = cy + corners[i][0] * sin + corners[i][1] * cos;
      }
      return 4;
    }
    return 0;
  }

  private final float[] handles = new float[8];

  private int findHandle (float x, float y) {
    int count = getHandles(handles);
    float radius = px(22f);
    for (int i = 0; i < count; i++) {
      if (Math.hypot(handles[i * 2] - x, handles[i * 2 + 1] - y) <= radius) {
        return i;
      }
    }
    return -1;
  }

  // Touch handling

  private final Runnable dwellRunnable = this::onDwell;
  private final Runnable longPressRunnable = this::onLongPress;

  private void cancelGesture () {
    removeCallbacks(dwellRunnable);
    removeCallbacks(longPressRunnable);
    if (gesture == GESTURE_DRAW && currentStroke != null && state != null) {
      state.removeSimpleDrawing(currentStroke);
    }
    currentStroke = null;
    setGesture(GESTURE_NONE);
  }

  private void setGesture (int gesture) {
    if (this.gesture != gesture) {
      boolean wasDrawing = this.gesture == GESTURE_DRAW;
      this.gesture = gesture;
      boolean isDrawing = gesture == GESTURE_DRAW;
      if (wasDrawing != isDrawing && callback != null) {
        callback.onDrawingStateChanged(this, isDrawing);
      }
    }
  }

  /** Called when the enclosing view starts zooming and steals the gesture. */
  public void cancelDrawingByZoom () {
    if (gesture == GESTURE_DRAW && currentStroke != null && currentStroke.getPointCount() > 3) {
      finishStroke();
    } else {
      cancelGesture();
    }
  }

  @SuppressWarnings("ClickableViewAccessibility")
  @Override
  public boolean onTouchEvent (MotionEvent e) {
    if (state == null || getMeasuredWidth() == 0 || getMeasuredHeight() == 0) {
      return false;
    }
    final float x = e.getX(), y = e.getY();
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN: {
        downX = lastX = x;
        downY = lastY = y;
        downTime = SystemClock.uptimeMillis();
        movedBeyondSlop = false;
        multiTouch = false;
        guideVertical = guideHorizontal = false;
        onDown(x, y);
        return gesture != GESTURE_NONE;
      }
      case MotionEvent.ACTION_POINTER_DOWN: {
        if (gesture == GESTURE_MOVE && e.getPointerCount() == 2) {
          startMultiTouch(e);
        }
        return true;
      }
      case MotionEvent.ACTION_POINTER_UP: {
        if (multiTouch) {
          multiTouch = false;
          // Continue moving with the remaining finger from its current position.
          int remaining = e.getActionIndex() == 0 ? 1 : 0;
          beginMove(e.getX(remaining), e.getY(remaining));
        }
        return true;
      }
      case MotionEvent.ACTION_MOVE: {
        if (!movedBeyondSlop && Math.hypot(x - downX, y - downY) > px(6f)) {
          movedBeyondSlop = true;
          removeCallbacks(longPressRunnable);
        }
        onMove(e);
        lastX = x;
        lastY = y;
        return true;
      }
      case MotionEvent.ACTION_UP: {
        onUp(x, y, false);
        return true;
      }
      case MotionEvent.ACTION_CANCEL: {
        onUp(x, y, true);
        return true;
      }
    }
    return gesture != GESTURE_NONE;
  }

  private void onDown (float x, float y) {
    removeCallbacks(longPressRunnable);
    if (pickingColor) {
      getParent().requestDisallowInterceptTouchEvent(true);
      setGesture(GESTURE_PICK_COLOR);
      updatePickedColor(x, y, false);
      return;
    }
    if (editingText != null) {
      if (editingText.hitTest(x, y, getMeasuredWidth(), getMeasuredHeight(), px(12f))) {
        getParent().requestDisallowInterceptTouchEvent(true);
        entitySnapshot = editingText.copy();
        setGesture(GESTURE_TEXT);
        beginMove(x, y);
      } else {
        setGesture(GESTURE_IGNORE);
        if (callback != null) {
          callback.onTextEditingOutsideTap(this);
        }
      }
      return;
    }
    int handle = selection != null ? findHandle(x, y) : -1;
    if (handle != -1) {
      getParent().requestDisallowInterceptTouchEvent(true);
      activeHandle = handle;
      snapshotSelection();
      beginMove(x, y);
      setGesture(GESTURE_HANDLE);
      return;
    }
    PaintEntity entity = findEntity(x, y);
    if (entity != null) {
      getParent().requestDisallowInterceptTouchEvent(true);
      selectedOnDown = selection == entity;
      setSelection(entity);
      snapshotSelection();
      beginMove(x, y);
      setGesture(GESTURE_MOVE);
      postDelayed(longPressRunnable, LONG_PRESS_DELAY);
      return;
    }
    if (selection instanceof ShapeDrawing && hitShape((ShapeDrawing) selection, x, y, px(10f))) {
      getParent().requestDisallowInterceptTouchEvent(true);
      selectedOnDown = true;
      snapshotSelection();
      beginMove(x, y);
      setGesture(GESTURE_MOVE);
      postDelayed(longPressRunnable, LONG_PRESS_DELAY);
      return;
    }
    if (selection != null) {
      setSelection(null);
    }
    if (!drawingEnabled) {
      setGesture(GESTURE_IGNORE);
      return;
    }
    currentStroke = new BrushStroke(brush, PaintBrush.usesColor(brush) ? color : 0xff000000, strokeWidth);
    currentStroke.addPoint(x / getMeasuredWidth(), y / getMeasuredHeight());
    state.addSimpleDrawing(currentStroke);
    setGesture(GESTURE_DRAW);
    postDelayed(dwellRunnable, DWELL_DELAY);
  }

  private void snapshotSelection () {
    entitySnapshot = selection instanceof PaintEntity ? ((PaintEntity) selection).copy() : null;
    shapeSnapshot = selection instanceof ShapeDrawing ? ((ShapeDrawing) selection).copy() : null;
  }

  private void beginMove (float x, float y) {
    startFocusX = x;
    startFocusY = y;
    Object target = gesture == GESTURE_TEXT || editingText != null ? editingText : selection;
    if (target instanceof PaintEntity) {
      PaintEntity entity = (PaintEntity) target;
      startCenterX = entity.centerX;
      startCenterY = entity.centerY;
      startScale = entity.scale;
      startRotation = entity.rotation;
    } else if (target instanceof ShapeDrawing) {
      ShapeDrawing shape = (ShapeDrawing) target;
      startCenterX = shape.centerX;
      startCenterY = shape.centerY;
      startRotation = shape.rotation;
      startHalfWidth = shape.halfWidth;
      startHalfHeight = shape.halfHeight;
      startScale = 1f;
    }
  }

  private void startMultiTouch (MotionEvent e) {
    multiTouch = true;
    removeCallbacks(longPressRunnable);
    movedBeyondSlop = true;
    float x0 = e.getX(0), y0 = e.getY(0), x1 = e.getX(1), y1 = e.getY(1);
    startDistance = Math.max(1f, (float) Math.hypot(x1 - x0, y1 - y0));
    startAngle = (float) Math.toDegrees(Math.atan2(y1 - y0, x1 - x0));
    beginMove((x0 + x1) / 2f, (y0 + y1) / 2f);
  }

  private void onMove (MotionEvent e) {
    switch (gesture) {
      case GESTURE_DRAW: {
        addStrokePoints(e);
        break;
      }
      case GESTURE_PICK_COLOR: {
        updatePickedColor(e.getX(), e.getY(), false);
        break;
      }
      case GESTURE_TEXT:
      case GESTURE_MOVE: {
        if (!movedBeyondSlop) {
          break;
        }
        Object target = gesture == GESTURE_TEXT ? editingText : selection;
        if (multiTouch && e.getPointerCount() >= 2) {
          float x0 = e.getX(0), y0 = e.getY(0), x1 = e.getX(1), y1 = e.getY(1);
          float distance = Math.max(1f, (float) Math.hypot(x1 - x0, y1 - y0));
          float angle = (float) Math.toDegrees(Math.atan2(y1 - y0, x1 - x0));
          float focusX = (x0 + x1) / 2f, focusY = (y0 + y1) / 2f;
          applyTransform(target, focusX - startFocusX, focusY - startFocusY, distance / startDistance, angle - startAngle);
        } else {
          applyTransform(target, e.getX() - startFocusX, e.getY() - startFocusY, 1f, 0f);
        }
        invalidate();
        break;
      }
      case GESTURE_HANDLE: {
        applyHandle(e.getX(), e.getY());
        invalidate();
        break;
      }
    }
  }

  private void applyTransform (Object target, float dx, float dy, float scale, float rotation) {
    final int width = getMeasuredWidth(), height = getMeasuredHeight();
    float cx = startCenterX + dx / width;
    float cy = startCenterY + dy / height;
    // Light snapping to the image center lines.
    float snap = px(8f);
    guideVertical = Math.abs(cx * width - width / 2f) < snap;
    guideHorizontal = Math.abs(cy * height - height / 2f) < snap;
    if (guideVertical) {
      cx = .5f;
    }
    if (guideHorizontal) {
      cy = .5f;
    }
    float newRotation = snapRotation(startRotation + rotation);
    if (target instanceof PaintEntity) {
      PaintEntity entity = (PaintEntity) target;
      entity.centerX = cx;
      entity.centerY = cy;
      entity.scale = clampScale(startScale * scale);
      entity.rotation = newRotation;
    } else if (target instanceof ShapeDrawing) {
      ShapeDrawing shape = (ShapeDrawing) target;
      shape.centerX = cx;
      shape.centerY = cy;
      shape.rotation = newRotation;
      shape.halfWidth = Math.max(.01f, startHalfWidth * scale);
      shape.halfHeight = Math.max(.005f, startHalfHeight * scale);
    }
  }

  private static float clampScale (float scale) {
    return Math.max(.1f, Math.min(scale, 20f));
  }

  private float snapRotation (float rotation) {
    float upright = getUprightRotation();
    for (int i = -4; i <= 4; i++) {
      float target = upright + i * 90f;
      if (Math.abs(rotation - target) < 4f) {
        return target;
      }
    }
    return rotation;
  }

  private void applyHandle (float x, float y) {
    final int width = getMeasuredWidth(), height = getMeasuredHeight();
    final float base = getBase();
    float cx = startCenterX * width, cy = startCenterY * height;
    if (selection instanceof PaintEntity) {
      PaintEntity entity = (PaintEntity) selection;
      float v0x = startFocusX - cx, v0y = startFocusY - cy;
      float v1x = x - cx, v1y = y - cy;
      float d0 = Math.max(1f, (float) Math.hypot(v0x, v0y));
      float d1 = (float) Math.hypot(v1x, v1y);
      float angle = (float) Math.toDegrees(Math.atan2(v1y, v1x) - Math.atan2(v0y, v0x));
      entity.scale = clampScale(startScale * d1 / d0);
      entity.rotation = snapRotation(startRotation + angle);
    } else if (selection instanceof ShapeDrawing) {
      ShapeDrawing shape = (ShapeDrawing) selection;
      double rad = Math.toRadians(startRotation);
      float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
      float hw = startHalfWidth * base, hh = startHalfHeight * base;
      if (shape.shape == ShapeDrawing.ARROW) {
        // Move one end, keep the other in place.
        float otherX = activeHandle == 0 ? cx + cos * hw : cx - cos * hw;
        float otherY = activeHandle == 0 ? cy + sin * hw : cy - sin * hw;
        float startX = activeHandle == 0 ? x : otherX, startY = activeHandle == 0 ? y : otherY;
        float endX = activeHandle == 0 ? otherX : x, endY = activeHandle == 0 ? otherY : y;
        float length = (float) Math.hypot(endX - startX, endY - startY);
        shape.centerX = (startX + endX) / 2f / width;
        shape.centerY = (startY + endY) / 2f / height;
        shape.halfWidth = Math.max(.01f, length / 2f / base);
        shape.rotation = (float) Math.toDegrees(Math.atan2(endY - startY, endX - startX));
      } else {
        float[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        float sx = corners[activeHandle][0], sy = corners[activeHandle][1];
        // Opposite corner in the shape's frame stays fixed.
        float ox = -sx * hw, oy = -sy * hh;
        float dx = x - cx, dy = y - cy;
        float fx = dx * cos + dy * sin, fy = -dx * sin + dy * cos;
        float minSize = px(12f);
        if ((fx - ox) * sx < minSize) {
          fx = ox + sx * minSize;
        }
        if ((fy - oy) * sy < minSize) {
          fy = oy + sy * minSize;
        }
        float ncx = (ox + fx) / 2f, ncy = (oy + fy) / 2f;
        shape.halfWidth = Math.abs(fx - ox) / 2f / base;
        shape.halfHeight = Math.abs(fy - oy) / 2f / base;
        shape.centerX = (cx + ncx * cos - ncy * sin) / width;
        shape.centerY = (cy + ncx * sin + ncy * cos) / height;
      }
    }
  }

  private void addStrokePoints (MotionEvent e) {
    if (currentStroke == null) {
      return;
    }
    final int width = getMeasuredWidth(), height = getMeasuredHeight();
    final float minDistance = px(1.5f);
    final int historySize = e.getHistorySize();
    boolean added = false;
    for (int i = 0; i <= historySize; i++) {
      float x = i < historySize ? e.getHistoricalX(i) : e.getX();
      float y = i < historySize ? e.getHistoricalY(i) : e.getY();
      int last = currentStroke.getPointCount() - 1;
      float lx = currentStroke.getX(last) * width, ly = currentStroke.getY(last) * height;
      if (Math.hypot(x - lx, y - ly) >= minDistance) {
        currentStroke.addPoint(x / width, y / height);
        added = true;
      }
    }
    if (added) {
      if (Math.hypot(e.getX() - dwellX, e.getY() - dwellY) > px(8f)) {
        dwellX = e.getX();
        dwellY = e.getY();
        removeCallbacks(dwellRunnable);
        postDelayed(dwellRunnable, DWELL_DELAY);
      }
      invalidate();
    }
  }

  private float dwellX, dwellY;

  private void onDwell () {
    if (gesture != GESTURE_DRAW || currentStroke == null || state == null) {
      return;
    }
    if (currentStroke.brush == PaintBrush.BLUR || currentStroke.brush == PaintBrush.ERASER) {
      return;
    }
    ShapeDrawing shape = ShapeRecognizer.recognize(currentStroke, getMeasuredWidth(), getMeasuredHeight(), getUprightRotation());
    if (shape == null) {
      return;
    }
    if (currentStroke.brush == PaintBrush.NEON || currentStroke.brush == PaintBrush.MARKER) {
      shape.strokeWidth = Math.max(shape.strokeWidth * .6f, .004f);
    }
    state.removeSimpleDrawing(currentStroke);
    currentStroke = null;
    state.addSimpleDrawing(shape);
    state.trackSimpleDrawingAction(shape);
    setGesture(GESTURE_IGNORE);
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    setSelection(shape);
  }

  private void onLongPress () {
    if ((gesture == GESTURE_MOVE) && !movedBeyondSlop && selection != null) {
      setGesture(GESTURE_IGNORE);
      performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
      if (callback != null) {
        callback.onSelectionActivated(this, selection, true);
      }
    }
  }

  private void finishStroke () {
    removeCallbacks(dwellRunnable);
    if (currentStroke != null && state != null) {
      currentStroke.trim();
      state.trackSimpleDrawingAction(currentStroke);
    }
    currentStroke = null;
    setGesture(GESTURE_NONE);
  }

  private void onUp (float x, float y, boolean cancelled) {
    removeCallbacks(longPressRunnable);
    removeCallbacks(dwellRunnable);
    final boolean isTap = !movedBeyondSlop && !cancelled && SystemClock.uptimeMillis() - downTime < 350;
    switch (gesture) {
      case GESTURE_DRAW: {
        if (cancelled) {
          cancelDrawingByZoom();
          return;
        }
        ShapeDrawing shape = isTap ? findShape(x, y) : null;
        if (shape != null) {
          // A tap on a shape selects it instead of leaving a dot.
          cancelGesture();
          setSelection(shape);
        } else {
          if (currentStroke != null) {
            currentStroke.addPoint(x / getMeasuredWidth(), y / getMeasuredHeight());
          }
          finishStroke();
        }
        break;
      }
      case GESTURE_PICK_COLOR: {
        updatePickedColor(x, y, !cancelled);
        setGesture(GESTURE_NONE);
        if (!cancelled) {
          setPickingColor(false);
        }
        break;
      }
      case GESTURE_TEXT: {
        if (isTap && editingText != null && callback != null) {
          callback.onTextTapped(this, editingText, getTextOffset(editingText, x, y));
        } else if (editingText != null && entitySnapshot != null && state != null) {
          state.trackEntityChange(editingText, entitySnapshot);
        }
        setGesture(GESTURE_NONE);
        break;
      }
      case GESTURE_MOVE:
      case GESTURE_HANDLE: {
        if (isTap && gesture == GESTURE_MOVE && selectedOnDown && selection != null && callback != null) {
          callback.onSelectionActivated(this, selection, false);
        } else {
          commitSelectionChange();
        }
        setGesture(GESTURE_NONE);
        break;
      }
      default: {
        setGesture(GESTURE_NONE);
        break;
      }
    }
    activeHandle = -1;
    multiTouch = false;
    guideVertical = guideHorizontal = false;
    invalidate();
  }

  private void commitSelectionChange () {
    if (state == null) {
      return;
    }
    if (selection instanceof PaintEntity && entitySnapshot != null) {
      state.trackEntityChange((PaintEntity) selection, entitySnapshot);
    } else if (selection instanceof ShapeDrawing && shapeSnapshot != null) {
      state.trackShapeChange((ShapeDrawing) selection, shapeSnapshot);
    }
    entitySnapshot = null;
    shapeSnapshot = null;
  }

  private int getTextOffset (TextEntity entity, float x, float y) {
    float cx = entity.centerX * getMeasuredWidth(), cy = entity.centerY * getMeasuredHeight();
    double rad = Math.toRadians(-entity.rotation);
    float dx = x - cx, dy = y - cy;
    float lx = (float) (dx * Math.cos(rad) - dy * Math.sin(rad)) / entity.scale;
    float ly = (float) (dx * Math.sin(rad) + dy * Math.cos(rad)) / entity.scale;
    return entity.getOffsetForPosition(lx, ly, getBase());
  }

  // Eyedropper

  private void updatePickedColor (float x, float y, boolean isFinal) {
    pickX = x;
    pickY = y;
    PaintState.Source source = getSource();
    int color = pickedColor;
    if (source != null && source.bitmap != null && !source.bitmap.isRecycled()) {
      Bitmap bitmap = source.bitmap;
      float nx = (x - source.left) / (source.right - source.left);
      float ny = (y - source.top) / (source.bottom - source.top);
      if (source.mirrorHorizontally) {
        nx = 1f - nx;
      }
      if (source.mirrorVertically) {
        ny = 1f - ny;
      }
      int bx = Math.max(0, Math.min(bitmap.getWidth() - 1, (int) (nx * bitmap.getWidth())));
      int by = Math.max(0, Math.min(bitmap.getHeight() - 1, (int) (ny * bitmap.getHeight())));
      try {
        color = bitmap.getPixel(bx, by) | 0xff000000;
      } catch (Throwable ignored) { }
    }
    pickedColor = color;
    invalidate();
    if (callback != null) {
      callback.onColorPicked(this, color, isFinal);
    }
  }

  // Drawing

  private final RectF rect = new RectF();

  @Override
  protected void onDraw (Canvas c) {
    super.onDraw(c);
    final float scale = getScreenScale();
    final int width = getMeasuredWidth(), height = getMeasuredHeight();
    final float base = getBase();

    if (guideVertical || guideHorizontal) {
      guidePaint.setStrokeWidth(Screen.dp(1f) / scale);
      if (guideVertical) {
        c.drawLine(width / 2f, 0, width / 2f, height, guidePaint);
      }
      if (guideHorizontal) {
        c.drawLine(0, height / 2f, width, height / 2f, guidePaint);
      }
    }

    Object outlined = editingText != null ? editingText : selection;
    if (outlined instanceof PaintEntity) {
      PaintEntity entity = (PaintEntity) outlined;
      float pad = Screen.dp(8f) / scale;
      float hw = entity.getScaledWidth(base) / 2f + pad, hh = entity.getScaledHeight(base) / 2f + pad;
      c.save();
      c.translate(entity.centerX * width, entity.centerY * height);
      c.rotate(entity.rotation);
      drawOutline(c, -hw, -hh, hw, hh, scale);
      if (editingText == entity && caretVisible && caretOffset >= 0) {
        c.scale(entity.scale, entity.scale);
        TextEntity text = (TextEntity) entity;
        if (text.getCaretRect(caretOffset, base, rect)) {
          caretPaint.setColor(text.style == TextEntity.STYLE_FILLED ? text.getTextColor() : 0xffffffff);
          c.drawRect(rect, caretPaint);
        }
      }
      c.restore();
    } else if (outlined instanceof ShapeDrawing) {
      ShapeDrawing shape = (ShapeDrawing) outlined;
      float pad = Screen.dp(6f) / scale + shape.strokeWidth * base / 2f;
      float hw = shape.halfWidth * base + pad;
      float hh = (shape.shape == ShapeDrawing.ARROW ? shape.strokeWidth * base * 2f : shape.halfHeight * base) + pad;
      c.save();
      c.translate(shape.centerX * width, shape.centerY * height);
      c.rotate(shape.rotation);
      drawOutline(c, -hw, -hh, hw, hh, scale);
      c.restore();
    }

    if (editingText == null) {
      int count = getHandles(handles);
      float radius = Screen.dp(6f) / scale;
      handleStrokePaint.setStrokeWidth(Screen.dp(2f) / scale);
      for (int i = 0; i < count; i++) {
        c.drawCircle(handles[i * 2], handles[i * 2 + 1], radius, handlePaint);
        c.drawCircle(handles[i * 2], handles[i * 2 + 1], radius, handleStrokePaint);
      }
    }

    if (gesture == GESTURE_PICK_COLOR) {
      float radius = Screen.dp(28f) / scale;
      float cy = pickY - radius - Screen.dp(24f) / scale;
      loupePaint.setStyle(Paint.Style.FILL);
      loupePaint.setColor(pickedColor);
      c.drawCircle(pickX, cy, radius, loupePaint);
      loupePaint.setStyle(Paint.Style.STROKE);
      loupePaint.setStrokeWidth(Screen.dp(3f) / scale);
      loupePaint.setColor(0xffffffff);
      c.drawCircle(pickX, cy, radius, loupePaint);
      c.drawCircle(pickX, pickY, Screen.dp(4f) / scale, loupePaint);
    }
  }

  private void drawOutline (Canvas c, float left, float top, float right, float bottom, float scale) {
    float strokeWidth = Screen.dp(1.5f) / scale;
    float dash = Screen.dp(6f) / scale;
    outlinePaint.setStrokeWidth(strokeWidth);
    outlinePaint.setPathEffect(new DashPathEffect(new float[] {dash, dash * .75f}, 0));
    outlinePaint.setShadowLayer(Screen.dp(1f) / scale, 0, 0, 0x66000000);
    rect.set(left, top, right, bottom);
    float radius = Screen.dp(8f) / scale;
    c.drawRoundRect(rect, radius, radius, outlinePaint);
  }

  // Accessibility: layers and shapes are virtual views with a click action.

  private static final class PaintAccessibilityHelper extends ExploreByTouchHelper {
    private final PaintCanvasView view;

    PaintAccessibilityHelper (PaintCanvasView view) {
      super(view);
      this.view = view;
    }

    private Object getItem (int virtualViewId) {
      if (view.state == null) {
        return null;
      }
      List<PaintEntity> entities = view.state.getEntities();
      if (virtualViewId >= 0 && virtualViewId < entities.size()) {
        return entities.get(virtualViewId);
      }
      int index = virtualViewId - entities.size();
      int shapeIndex = 0;
      for (PaintElement element : view.state.getDrawings()) {
        if (element instanceof ShapeDrawing) {
          if (shapeIndex == index) {
            return element;
          }
          shapeIndex++;
        }
      }
      return null;
    }

    @Override
    protected int getVirtualViewAt (float x, float y) {
      if (view.state == null) {
        return INVALID_ID;
      }
      PaintEntity entity = view.findEntity(x, y);
      if (entity != null) {
        return view.state.getEntities().indexOf(entity);
      }
      ShapeDrawing shape = view.findShape(x, y);
      if (shape != null) {
        int index = view.state.getEntities().size();
        for (PaintElement element : view.state.getDrawings()) {
          if (element == shape) {
            return index;
          }
          if (element instanceof ShapeDrawing) {
            index++;
          }
        }
      }
      return INVALID_ID;
    }

    @Override
    protected void getVisibleVirtualViews (List<Integer> virtualViewIds) {
      if (view.state == null) {
        return;
      }
      int count = view.state.getEntities().size();
      for (PaintElement element : view.state.getDrawings()) {
        if (element instanceof ShapeDrawing) {
          count++;
        }
      }
      for (int i = 0; i < count; i++) {
        virtualViewIds.add(i);
      }
    }

    @Override
    protected void onPopulateNodeForVirtualView (int virtualViewId, @NonNull AccessibilityNodeInfoCompat node) {
      Object item = getItem(virtualViewId);
      final int width = view.getMeasuredWidth(), height = view.getMeasuredHeight();
      android.graphics.Rect bounds = new android.graphics.Rect();
      if (item instanceof PaintEntity) {
        PaintEntity entity = (PaintEntity) item;
        RectF rect = new RectF();
        entity.getBounds(rect, width, height);
        rect.round(bounds);
        if (entity instanceof TextEntity) {
          node.setContentDescription(Lang.getString(R.string.PaintLayerText, ((TextEntity) entity).text));
        } else if (entity instanceof MediaEntity && ((MediaEntity) entity).kind == MediaEntity.KIND_PHOTO) {
          node.setContentDescription(Lang.getString(R.string.PaintLayerPhoto));
        } else {
          node.setContentDescription(Lang.getString(R.string.PaintLayerSticker));
        }
      } else if (item instanceof ShapeDrawing) {
        ShapeDrawing shape = (ShapeDrawing) item;
        float base = BrushStroke.getBase(width, height);
        float cx = shape.centerX * width, cy = shape.centerY * height;
        float r = Math.max(shape.halfWidth, shape.halfHeight) * base;
        bounds.set((int) (cx - r), (int) (cy - r), (int) (cx + r), (int) (cy + r));
        node.setContentDescription(Lang.getString(R.string.PaintLayerShape, Lang.getString(ShapeDrawing.getName(shape.shape))));
      } else {
        node.setContentDescription("");
      }
      if (bounds.isEmpty()) {
        bounds.set(0, 0, 1, 1);
      }
      node.setBoundsInParent(bounds);
      node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
    }

    @Override
    protected boolean onPerformActionForVirtualView (int virtualViewId, int action, @Nullable Bundle arguments) {
      if (action == AccessibilityNodeInfoCompat.ACTION_CLICK) {
        Object item = getItem(virtualViewId);
        if (item != null) {
          view.setSelection(item);
          if (view.callback != null) {
            view.callback.onSelectionActivated(view, item, true);
          }
          return true;
        }
      }
      return false;
    }
  }

  @Override
  public boolean dispatchHoverEvent (MotionEvent event) {
    return accessibilityHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event);
  }
}
