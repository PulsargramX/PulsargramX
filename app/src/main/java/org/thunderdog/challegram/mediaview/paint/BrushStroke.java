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

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;

import androidx.annotation.Nullable;

import java.util.Arrays;

import me.vkryl.core.ColorUtils;
import me.vkryl.core.util.Blob;

/**
 * Freehand stroke. Points are normalized to the painted image size;
 * the width is a fraction of its larger side.
 */
public final class BrushStroke implements PaintElement {
  public final int brush;
  public final int color;
  public final float width;

  private float[] points;
  private int pointCount;

  private final Path path = new Path();
  private int pathX, pathY, pathWidth, pathHeight, pathPointCount = -1;

  public BrushStroke (int brush, int color, float width) {
    this.brush = brush;
    this.color = color;
    this.width = width;
    this.points = new float[64];
  }

  private BrushStroke (int brush, int color, float width, float[] points, int pointCount) {
    this.brush = brush;
    this.color = color;
    this.width = width;
    this.points = points;
    this.pointCount = pointCount;
  }

  public boolean isBlur () {
    return brush == PaintBrush.BLUR;
  }

  public boolean isEraser () {
    return brush == PaintBrush.ERASER;
  }

  public int getPointCount () {
    return pointCount;
  }

  public float getX (int index) {
    return points[index * 2];
  }

  public float getY (int index) {
    return points[index * 2 + 1];
  }

  public void addPoint (float x, float y) {
    if (pointCount * 2 + 2 > points.length) {
      points = Arrays.copyOf(points, points.length * 2);
    }
    points[pointCount * 2] = x;
    points[pointCount * 2 + 1] = y;
    pointCount++;
  }

  public void trim () {
    if (points.length != pointCount * 2) {
      points = Arrays.copyOf(points, pointCount * 2);
    }
  }

  public boolean isEmpty () {
    return pointCount == 0;
  }

  // Rendering

  private Path buildPath (int x, int y, int width, int height) {
    if (pathPointCount == pointCount && pathX == x && pathY == y && pathWidth == width && pathHeight == height) {
      return path;
    }
    path.reset();
    if (pointCount > 0) {
      float prevX = x + points[0] * width;
      float prevY = y + points[1] * height;
      path.moveTo(prevX, prevY);
      if (pointCount == 1) {
        // A dot: a tiny segment, so round caps produce a circle.
        path.lineTo(prevX + .1f, prevY);
      } else {
        for (int i = 1; i < pointCount; i++) {
          float px = x + points[i * 2] * width;
          float py = y + points[i * 2 + 1] * height;
          if (i == pointCount - 1) {
            path.quadTo(prevX, prevY, px, py);
          } else {
            path.quadTo(prevX, prevY, (prevX + px) / 2f, (prevY + py) / 2f);
          }
          prevX = px;
          prevY = py;
        }
      }
    }
    pathPointCount = pointCount;
    pathX = x;
    pathY = y;
    pathWidth = width;
    pathHeight = height;
    return path;
  }

  private static final ThreadLocal<Paint> strokePaint = new ThreadLocal<>();

  private static Paint strokePaint () {
    Paint paint = strokePaint.get();
    if (paint == null) {
      paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
      strokePaint.set(paint);
    }
    paint.reset();
    paint.setFlags(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);
    return paint;
  }

  public static float getBase (int width, int height) {
    return Math.max(1, Math.max(width, height));
  }

  @Override
  public void render (Canvas c, int x, int y, int width, int height) {
    if (pointCount == 0) {
      return;
    }
    final float base = getBase(width, height);
    final float strokeWidth = Math.max(1f, this.width * base);
    Path path = buildPath(x, y, width, height);
    Paint paint = strokePaint();
    switch (brush) {
      case PaintBrush.ERASER: {
        paint.setStrokeWidth(strokeWidth);
        paint.setColor(0xff000000);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawPath(path, paint);
        paint.setXfermode(null);
        break;
      }
      case PaintBrush.BLUR: {
        // Rendered by PaintState, which owns the blurred sample.
        break;
      }
      case PaintBrush.MARKER: {
        paint.setStrokeWidth(strokeWidth);
        paint.setStrokeCap(Paint.Cap.SQUARE);
        paint.setColor(ColorUtils.alphaColor(.5f * Color.alpha(color) / 255f, color));
        c.drawPath(path, paint);
        break;
      }
      case PaintBrush.NEON: {
        // Deterministic layered glow; the same passes are used for previews and output.
        paint.setColor(ColorUtils.alphaColor(.12f, color));
        paint.setStrokeWidth(strokeWidth * 2.4f);
        c.drawPath(path, paint);
        paint.setColor(ColorUtils.alphaColor(.22f, color));
        paint.setStrokeWidth(strokeWidth * 1.7f);
        c.drawPath(path, paint);
        paint.setColor(ColorUtils.alphaColor(.85f, color));
        paint.setStrokeWidth(strokeWidth);
        c.drawPath(path, paint);
        paint.setColor(ColorUtils.alphaColor(.9f, ColorUtils.fromToArgb(color, 0xffffffff, .75f)));
        paint.setStrokeWidth(strokeWidth * .4f);
        c.drawPath(path, paint);
        break;
      }
      case PaintBrush.ARROW: {
        paint.setStrokeWidth(strokeWidth);
        paint.setColor(color);
        c.drawPath(path, paint);
        drawArrowHead(c, paint, x, y, width, height, strokeWidth);
        break;
      }
      case PaintBrush.PEN:
      default: {
        paint.setStrokeWidth(strokeWidth);
        paint.setColor(color);
        c.drawPath(path, paint);
        break;
      }
    }
  }

  private void drawArrowHead (Canvas c, Paint paint, int x, int y, int width, int height, float strokeWidth) {
    if (pointCount < 2) {
      return;
    }
    float endX = x + points[(pointCount - 1) * 2] * width;
    float endY = y + points[(pointCount - 1) * 2 + 1] * height;
    // Take the direction from a point far enough from the tip to ignore jitter.
    float minDistance = strokeWidth * 3f;
    float fromX = endX, fromY = endY;
    for (int i = pointCount - 2; i >= 0; i--) {
      fromX = x + points[i * 2] * width;
      fromY = y + points[i * 2 + 1] * height;
      if (Math.hypot(endX - fromX, endY - fromY) >= minDistance) {
        break;
      }
    }
    float dx = endX - fromX, dy = endY - fromY;
    float length = (float) Math.hypot(dx, dy);
    if (length < 1f) {
      return;
    }
    dx /= length;
    dy /= length;
    float headLength = strokeWidth * 3.5f + 4f;
    double angle = Math.toRadians(32);
    float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
    float lx = -(dx * cos - dy * sin) * headLength;
    float ly = -(dx * sin + dy * cos) * headLength;
    float rx = -(dx * cos + dy * sin) * headLength;
    float ry = -(-dx * sin + dy * cos) * headLength;
    Path head = new Path();
    head.moveTo(endX + lx, endY + ly);
    head.lineTo(endX, endY);
    head.lineTo(endX + rx, endY + ry);
    c.drawPath(head, paint);
  }

  /** Reveals {@code sample} through this stroke. {@code sample} covers {@code (x, y, width, height)}. */
  public void renderBlur (Canvas c, int x, int y, int width, int height, @Nullable Bitmap sample) {
    if (pointCount == 0 || sample == null || sample.isRecycled()) {
      return;
    }
    final float base = getBase(width, height);
    Paint paint = strokePaint();
    paint.setStrokeWidth(Math.max(1f, this.width * base));
    paint.setColor(0xff000000);
    BitmapShader shader = new BitmapShader(sample, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
    Matrix matrix = new Matrix();
    matrix.setScale((float) width / sample.getWidth(), (float) height / sample.getHeight());
    matrix.postTranslate(x, y);
    shader.setLocalMatrix(matrix);
    paint.setShader(shader);
    c.drawPath(buildPath(x, y, width, height), paint);
    paint.setShader(null);
  }

  @Override
  public boolean compareElement (PaintElement other) {
    if (other == this) {
      return true;
    }
    if (!(other instanceof BrushStroke)) {
      return false;
    }
    BrushStroke b = (BrushStroke) other;
    if (b.brush != brush || b.color != color || b.width != width || b.pointCount != pointCount) {
      return false;
    }
    for (int i = 0; i < pointCount * 2; i++) {
      if (b.points[i] != points[i]) {
        return false;
      }
    }
    return true;
  }

  // Serialization

  public void save (Blob blob) {
    blob.writeVarint(brush);
    blob.writeInt(color);
    blob.writeFloat(width);
    blob.writeVarint(pointCount);
    for (int i = 0; i < pointCount * 2; i++) {
      blob.writeFloat(points[i]);
    }
  }

  public static BrushStroke restore (Blob blob) {
    int brush = blob.readVarint();
    int color = blob.readInt();
    float width = blob.readFloat();
    int pointCount = blob.readVarint();
    if (!PaintBrush.isValid(brush) || pointCount < 0 || pointCount > 1_000_000 || !(width > 0f && width < 1f)) {
      throw new IllegalArgumentException("Invalid stroke");
    }
    float[] points = new float[pointCount * 2];
    for (int i = 0; i < points.length; i++) {
      points[i] = blob.readFloat();
    }
    return new BrushStroke(brush, color, width, points, pointCount);
  }
}
