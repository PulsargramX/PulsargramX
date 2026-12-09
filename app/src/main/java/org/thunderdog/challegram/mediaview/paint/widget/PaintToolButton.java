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
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;

import org.thunderdog.challegram.mediaview.paint.PaintBrush;
import org.thunderdog.challegram.mediaview.paint.ShapeDrawing;
import org.thunderdog.challegram.mediaview.paint.TextEntity;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.Views;

import me.vkryl.core.ColorUtils;

/**
 * Compact editor button. Tool glyphs are drawn here so they follow the current color and
 * selection without extra assets.
 */
public class PaintToolButton extends View {
  public static final int KIND_BRUSH = 0;
  public static final int KIND_COLOR = 1;
  public static final int KIND_SHAPE = 2;
  public static final int KIND_ICON = 3;
  public static final int KIND_ALIGN = 4;
  public static final int KIND_TEXT_STYLE = 5;

  private int kind = KIND_ICON;
  private int value;
  private int color = 0xffffffff;
  private boolean selectedState;
  private @Nullable Drawable icon;

  private final Paint strokePaint, fillPaint;
  private final Path path = new Path();
  private final RectF rect = new RectF();

  public PaintToolButton (Context context) {
    super(context);
    strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    strokePaint.setStyle(Paint.Style.STROKE);
    strokePaint.setStrokeCap(Paint.Cap.ROUND);
    strokePaint.setStrokeJoin(Paint.Join.ROUND);
    strokePaint.setColor(0xffffffff);
    fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    fillPaint.setColor(0xffffffff);
    Views.setClickable(this);
    PaintRipple.setOval(this);
  }

  public void setBrush (int brush) {
    this.kind = KIND_BRUSH;
    this.value = brush;
    invalidate();
  }

  public void setColorButton (int color) {
    this.kind = KIND_COLOR;
    this.color = color;
    invalidate();
  }

  public void setShape (int shape) {
    this.kind = KIND_SHAPE;
    this.value = shape;
    invalidate();
  }

  public void setIcon (@DrawableRes int icon) {
    this.kind = KIND_ICON;
    this.icon = Drawables.get(getResources(), icon);
    invalidate();
  }

  public void setAlign (int align) {
    this.kind = KIND_ALIGN;
    this.value = align;
    invalidate();
  }

  public void setTextStyle (int style) {
    this.kind = KIND_TEXT_STYLE;
    this.value = style;
    invalidate();
  }

  public void setColor (int color) {
    if (this.color != color) {
      this.color = color;
      invalidate();
    }
  }

  public void setSelectedState (boolean selected) {
    if (this.selectedState != selected) {
      this.selectedState = selected;
      invalidate();
    }
  }

  public boolean isSelectedState () {
    return selectedState;
  }

  @Override
  public void onInitializeAccessibilityNodeInfo (AccessibilityNodeInfo info) {
    super.onInitializeAccessibilityNodeInfo(info);
    info.setClassName(Button.class.getName());
    if (kind == KIND_BRUSH) {
      info.setCheckable(true);
      info.setChecked(selectedState);
    }
  }

  @Override
  protected void onDraw (Canvas c) {
    final float cx = getMeasuredWidth() / 2f, cy = getMeasuredHeight() / 2f;
    final float alpha = isEnabled() ? 1f : .4f;
    if (selectedState) {
      fillPaint.setColor(ColorUtils.alphaColor(alpha, 0x33ffffff));
      c.drawCircle(cx, cy, Screen.dp(19f), fillPaint);
    }
    int white = ColorUtils.alphaColor(alpha, 0xffffffff);
    switch (kind) {
      case KIND_BRUSH:
        drawBrush(c, cx, cy, white);
        break;
      case KIND_COLOR:
        drawColor(c, cx, cy, alpha);
        break;
      case KIND_SHAPE:
        drawShape(c, value, cx, cy, Screen.dp(9f), white, strokePaint, path);
        break;
      case KIND_ALIGN:
        drawAlign(c, cx, cy, white);
        break;
      case KIND_TEXT_STYLE:
        drawTextStyle(c, cx, cy, white);
        break;
      case KIND_ICON:
        if (icon != null) {
          Paint paint = Paints.getPorterDuffPaint(white);
          Drawables.draw(c, icon, cx - icon.getMinimumWidth() / 2f, cy - icon.getMinimumHeight() / 2f, paint);
        }
        break;
    }
  }

  private void drawColor (Canvas c, float cx, float cy, float alpha) {
    float outer = Screen.dp(12f);
    float ring = Screen.dp(2.5f);
    if (ringShader == null || ringShaderX != cx || ringShaderY != cy) {
      ringShader = new SweepGradient(cx, cy, new int[] {
        0xffff453a, 0xffffd60a, 0xff34c759, 0xff64d2ff, 0xff0a84ff, 0xffbf5af2, 0xffff2d92, 0xffff453a
      }, null);
      ringShaderX = cx;
      ringShaderY = cy;
    }
    strokePaint.setShader(ringShader);
    strokePaint.setAlpha((int) (255 * alpha));
    strokePaint.setStrokeWidth(ring);
    c.drawCircle(cx, cy, outer - ring / 2f, strokePaint);
    strokePaint.setShader(null);
    strokePaint.setAlpha(255);
    fillPaint.setColor(ColorUtils.alphaColor(alpha, color | 0xff000000));
    c.drawCircle(cx, cy, outer - ring - Screen.dp(2f), fillPaint);
  }

  private SweepGradient ringShader;
  private float ringShaderX, ringShaderY;

  private void drawBrush (Canvas c, float cx, float cy, int white) {
    final float r = Screen.dp(11f);
    strokePaint.setColor(white);
    strokePaint.setStrokeWidth(Screen.dp(1.75f));
    c.drawCircle(cx, cy, r, strokePaint);
    int accent = selectedState && PaintBrush.usesColor(value) ? (color | 0xff000000) : white;
    switch (value) {
      case PaintBrush.PEN: {
        // Nib
        path.reset();
        path.moveTo(cx, cy - Screen.dp(6f));
        path.lineTo(cx + Screen.dp(4f), cy + Screen.dp(4f));
        path.lineTo(cx - Screen.dp(4f), cy + Screen.dp(4f));
        path.close();
        strokePaint.setColor(white);
        c.drawPath(path, strokePaint);
        fillPaint.setColor(accent);
        c.drawCircle(cx, cy - Screen.dp(5f), Screen.dp(1.5f), fillPaint);
        c.drawLine(cx - Screen.dp(4f), cy + Screen.dp(4f), cx - Screen.dp(6f), cy + Screen.dp(9f), strokePaint);
        c.drawLine(cx + Screen.dp(4f), cy + Screen.dp(4f), cx + Screen.dp(6f), cy + Screen.dp(9f), strokePaint);
        break;
      }
      case PaintBrush.ARROW: {
        strokePaint.setColor(accent);
        c.drawLine(cx, cy + Screen.dp(6f), cx, cy - Screen.dp(6f), strokePaint);
        c.drawLine(cx, cy - Screen.dp(6f), cx - Screen.dp(4f), cy - Screen.dp(2f), strokePaint);
        c.drawLine(cx, cy - Screen.dp(6f), cx + Screen.dp(4f), cy - Screen.dp(2f), strokePaint);
        break;
      }
      case PaintBrush.MARKER: {
        strokePaint.setColor(white);
        rect.set(cx - Screen.dp(3.5f), cy - Screen.dp(2f), cx + Screen.dp(3.5f), cy + Screen.dp(8f));
        c.drawRect(rect, strokePaint);
        fillPaint.setColor(accent);
        rect.set(cx - Screen.dp(3.5f), cy - Screen.dp(7f), cx + Screen.dp(1.5f), cy - Screen.dp(3f));
        c.drawRect(rect, fillPaint);
        break;
      }
      case PaintBrush.NEON: {
        strokePaint.setColor(accent);
        for (int i = 0; i < 8; i++) {
          double angle = Math.PI * 2 * i / 8;
          float inner = Screen.dp(4.5f), outerR = Screen.dp(7f);
          c.drawLine(cx + (float) Math.cos(angle) * inner, cy + (float) Math.sin(angle) * inner,
            cx + (float) Math.cos(angle) * outerR, cy + (float) Math.sin(angle) * outerR, strokePaint);
        }
        fillPaint.setColor(accent);
        c.drawCircle(cx, cy, Screen.dp(2.5f), fillPaint);
        break;
      }
      case PaintBrush.BLUR: {
        fillPaint.setColor(white);
        float step = Screen.dp(4f);
        for (int i = -1; i <= 1; i++) {
          for (int j = -1; j <= 1; j++) {
            float radius = (i == 0 && j == 0) ? Screen.dp(1.75f) : Screen.dp(1.1f);
            c.drawCircle(cx + i * step, cy + j * step, radius, fillPaint);
          }
        }
        break;
      }
      case PaintBrush.ERASER: {
        strokePaint.setColor(white);
        c.save();
        c.rotate(-35f, cx, cy);
        rect.set(cx - Screen.dp(3.5f), cy - Screen.dp(7f), cx + Screen.dp(3.5f), cy + Screen.dp(7f));
        c.drawRoundRect(rect, Screen.dp(1.5f), Screen.dp(1.5f), strokePaint);
        c.drawLine(cx - Screen.dp(3.5f), cy + Screen.dp(2f), cx + Screen.dp(3.5f), cy + Screen.dp(2f), strokePaint);
        c.restore();
        break;
      }
    }
  }

  /** Draws a shape glyph; also used by the shape menu. */
  public static void drawShape (Canvas c, int shape, float cx, float cy, float radius, int color, Paint paint, Path path) {
    paint.setColor(color);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(Screen.dp(1.75f));
    float halfHeight = shape == ShapeDrawing.ARROW ? radius : radius * (shape == ShapeDrawing.BUBBLE ? .85f : 1f);
    ShapeDrawing.buildPath(path, shape, radius, halfHeight, Screen.dp(1.75f));
    c.save();
    c.translate(cx, cy);
    if (shape == ShapeDrawing.ARROW) {
      c.rotate(-45f);
    }
    c.drawPath(path, paint);
    c.restore();
  }

  private void drawAlign (Canvas c, float cx, float cy, int white) {
    strokePaint.setColor(white);
    strokePaint.setStrokeWidth(Screen.dp(1.75f));
    float full = Screen.dp(16f), half = Screen.dp(10f);
    float[] widths = {full, half, full, half};
    float top = cy - Screen.dp(6f);
    for (int i = 0; i < widths.length; i++) {
      float y = top + i * Screen.dp(4f);
      float w = widths[i];
      float left;
      switch (value) {
        case TextEntity.ALIGN_START:
          left = cx - full / 2f;
          break;
        case TextEntity.ALIGN_END:
          left = cx + full / 2f - w;
          break;
        default:
          left = cx - w / 2f;
          break;
      }
      c.drawLine(left, y, left + w, y, strokePaint);
    }
  }

  private Paint letterPaint;

  private void drawTextStyle (Canvas c, float cx, float cy, int white) {
    if (letterPaint == null) {
      letterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
      letterPaint.setTypeface(Typeface.DEFAULT_BOLD);
      letterPaint.setTextAlign(Paint.Align.CENTER);
      letterPaint.setTextSize(Screen.dp(14f));
    }
    float size = Screen.dp(10f);
    rect.set(cx - size, cy - size, cx + size, cy + size);
    float baseline = cy + Screen.dp(5f);
    switch (value) {
      case TextEntity.STYLE_FILLED: {
        fillPaint.setColor(white);
        c.drawRoundRect(rect, Screen.dp(4f), Screen.dp(4f), fillPaint);
        letterPaint.setStyle(Paint.Style.FILL);
        letterPaint.setColor(0xff000000);
        c.drawText("A", cx, baseline, letterPaint);
        break;
      }
      case TextEntity.STYLE_TRANSLUCENT: {
        fillPaint.setColor(ColorUtils.alphaColor(.35f, white));
        c.drawRoundRect(rect, Screen.dp(4f), Screen.dp(4f), fillPaint);
        letterPaint.setStyle(Paint.Style.FILL);
        letterPaint.setColor(white);
        c.drawText("A", cx, baseline, letterPaint);
        break;
      }
      case TextEntity.STYLE_OUTLINE: {
        letterPaint.setStyle(Paint.Style.STROKE);
        letterPaint.setStrokeWidth(Screen.dp(1.5f));
        letterPaint.setColor(white);
        c.drawText("A", cx, baseline, letterPaint);
        break;
      }
      default: {
        strokePaint.setColor(white);
        strokePaint.setStrokeWidth(Screen.dp(1.5f));
        c.drawRoundRect(rect, Screen.dp(4f), Screen.dp(4f), strokePaint);
        letterPaint.setStyle(Paint.Style.FILL);
        letterPaint.setColor(white);
        c.drawText("A", cx, baseline, letterPaint);
        break;
      }
    }
  }
}
