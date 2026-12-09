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
package org.thunderdog.challegram.mediaview.paint;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;

import androidx.annotation.StringRes;

import org.thunderdog.challegram.R;

import me.vkryl.core.util.Blob;

/**
 * An editable vector shape that is part of the paint layer.
 * The center is normalized to the painted image size; half sizes and stroke width
 * are fractions of its larger side, so the shape keeps its proportions everywhere.
 */
public final class ShapeDrawing implements PaintElement {
  public static final int CIRCLE = 0;
  public static final int RECTANGLE = 1;
  public static final int STAR = 2;
  public static final int BUBBLE = 3;
  public static final int ARROW = 4;

  public static final int COUNT = 5;

  public final int shape;
  public int color;
  public boolean filled;
  public float strokeWidth;
  public float centerX, centerY;
  public float halfWidth, halfHeight;
  public float rotation;

  public ShapeDrawing (int shape, int color, boolean filled, float strokeWidth, float centerX, float centerY, float halfWidth, float halfHeight, float rotation) {
    this.shape = shape;
    this.color = color;
    this.filled = filled;
    this.strokeWidth = strokeWidth;
    this.centerX = centerX;
    this.centerY = centerY;
    this.halfWidth = halfWidth;
    this.halfHeight = halfHeight;
    this.rotation = rotation;
  }

  public ShapeDrawing copy () {
    return new ShapeDrawing(shape, color, filled, strokeWidth, centerX, centerY, halfWidth, halfHeight, rotation);
  }

  public void set (ShapeDrawing other) {
    this.color = other.color;
    this.filled = other.filled;
    this.strokeWidth = other.strokeWidth;
    this.centerX = other.centerX;
    this.centerY = other.centerY;
    this.halfWidth = other.halfWidth;
    this.halfHeight = other.halfHeight;
    this.rotation = other.rotation;
  }

  public static boolean isValid (int shape) {
    return shape >= 0 && shape < COUNT;
  }

  public boolean supportsFill () {
    return shape != ARROW;
  }

  public static @StringRes int getName (int shape) {
    switch (shape) {
      case RECTANGLE:
        return R.string.PaintShapeRectangle;
      case STAR:
        return R.string.PaintShapeStar;
      case BUBBLE:
        return R.string.PaintShapeBubble;
      case ARROW:
        return R.string.PaintShapeArrow;
    }
    return R.string.PaintShapeCircle;
  }

  /** Builds an outline for a shape with its center at (0, 0). */
  public static void buildPath (Path path, int shape, float halfWidth, float halfHeight, float strokeWidth) {
    path.reset();
    RectF rect = new RectF(-halfWidth, -halfHeight, halfWidth, halfHeight);
    switch (shape) {
      case CIRCLE: {
        path.addOval(rect, Path.Direction.CW);
        break;
      }
      case RECTANGLE: {
        float radius = Math.min(Math.min(halfWidth, halfHeight) * .15f, strokeWidth * 1.5f);
        path.addRoundRect(rect, radius, radius, Path.Direction.CW);
        break;
      }
      case STAR: {
        final int points = 5;
        final float innerRatio = .45f;
        for (int i = 0; i < points * 2; i++) {
          double angle = Math.PI * i / points - Math.PI / 2;
          float ratio = i % 2 == 0 ? 1f : innerRatio;
          float px = (float) Math.cos(angle) * halfWidth * ratio;
          float py = (float) Math.sin(angle) * halfHeight * ratio + halfHeight * .1f;
          if (i == 0) {
            path.moveTo(px, py);
          } else {
            path.lineTo(px, py);
          }
        }
        path.close();
        break;
      }
      case BUBBLE: {
        float bodyBottom = halfHeight * .55f;
        RectF body = new RectF(-halfWidth, -halfHeight, halfWidth, bodyBottom);
        float radius = Math.min(halfWidth, (bodyBottom + halfHeight) / 2f) * .45f;
        path.addRoundRect(body, radius, radius, Path.Direction.CW);
        Path tail = new Path();
        float tailLeft = -halfWidth * .55f;
        float tailRight = -halfWidth * .1f;
        tail.moveTo(tailLeft, bodyBottom - radius * .2f);
        tail.lineTo(tailLeft - halfWidth * .05f, halfHeight);
        tail.lineTo(tailRight, bodyBottom - radius * .2f);
        tail.close();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
          path.op(tail, Path.Op.UNION);
        } else {
          path.addPath(tail);
        }
        break;
      }
      case ARROW: {
        path.moveTo(-halfWidth, 0);
        path.lineTo(halfWidth, 0);
        float head = Math.min(halfWidth, strokeWidth * 3f + halfWidth * .12f);
        path.moveTo(halfWidth - head, -head * .75f);
        path.lineTo(halfWidth, 0);
        path.lineTo(halfWidth - head, head * .75f);
        break;
      }
    }
  }

  private final Path path = new Path();

  private static final ThreadLocal<Paint> shapePaint = new ThreadLocal<>();

  private static Paint shapePaint () {
    Paint paint = shapePaint.get();
    if (paint == null) {
      paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
      shapePaint.set(paint);
    }
    paint.setShader(null);
    paint.setXfermode(null);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);
    return paint;
  }

  @Override
  public void render (Canvas c, int x, int y, int width, int height) {
    float base = BrushStroke.getBase(width, height);
    float hw = halfWidth * base, hh = halfHeight * base, sw = Math.max(1f, strokeWidth * base);
    synchronized (path) {
      buildPath(path, shape, hw, hh, sw);
      Paint paint = shapePaint();
      paint.setColor(color);
      paint.setStrokeWidth(sw);
      paint.setStyle(filled && supportsFill() ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
      c.save();
      c.translate(x + centerX * width, y + centerY * height);
      c.rotate(rotation);
      c.drawPath(path, paint);
      c.restore();
    }
  }

  @Override
  public boolean compareElement (PaintElement other) {
    if (other == this) {
      return true;
    }
    if (!(other instanceof ShapeDrawing)) {
      return false;
    }
    ShapeDrawing b = (ShapeDrawing) other;
    return b.shape == shape && b.color == color && b.filled == filled && b.strokeWidth == strokeWidth &&
      b.centerX == centerX && b.centerY == centerY && b.halfWidth == halfWidth && b.halfHeight == halfHeight &&
      b.rotation == rotation;
  }

  public void save (Blob blob) {
    blob.writeVarint(shape);
    blob.writeInt(color);
    blob.writeBoolean(filled);
    blob.writeFloat(strokeWidth);
    blob.writeFloat(centerX);
    blob.writeFloat(centerY);
    blob.writeFloat(halfWidth);
    blob.writeFloat(halfHeight);
    blob.writeFloat(rotation);
  }

  public static ShapeDrawing restore (Blob blob) {
    int shape = blob.readVarint();
    if (!isValid(shape)) {
      throw new IllegalArgumentException("Invalid shape: " + shape);
    }
    return new ShapeDrawing(shape, blob.readInt(), blob.readBoolean(), blob.readFloat(), blob.readFloat(), blob.readFloat(), blob.readFloat(), blob.readFloat(), blob.readFloat());
  }
}
