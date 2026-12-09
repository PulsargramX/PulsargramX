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

import androidx.annotation.Nullable;

/**
 * Recognizes a circle, rectangle, star or arrow in a freehand stroke
 * when the user holds the finger still at the end of it.
 */
public final class ShapeRecognizer {
  private ShapeRecognizer () { }

  private static final int MIN_POINTS = 6;
  private static final float MAX_CLOSED_ERROR = .14f;
  private static final float MAX_LINE_DEVIATION = .07f;

  /**
   * @param uprightRotation rotation, in degrees, under which a layer looks upright on screen.
   */
  @Nullable
  public static ShapeDrawing recognize (BrushStroke stroke, int width, int height, float uprightRotation) {
    final int count = stroke.getPointCount();
    if (count < MIN_POINTS || width <= 0 || height <= 0) {
      return null;
    }
    float base = BrushStroke.getBase(width, height);
    float[] xs = new float[count], ys = new float[count];
    float sumX = 0, sumY = 0;
    for (int i = 0; i < count; i++) {
      xs[i] = stroke.getX(i) * width;
      ys[i] = stroke.getY(i) * height;
      sumX += xs[i];
      sumY += ys[i];
    }
    float centroidX = sumX / count, centroidY = sumY / count;

    // Rotate into the screen-aligned frame, so rectangles drawn on screen are recognized axis-aligned.
    double rad = Math.toRadians(-uprightRotation);
    float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
    float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
    float length = 0f;
    for (int i = 0; i < count; i++) {
      float dx = xs[i] - centroidX, dy = ys[i] - centroidY;
      float rx = dx * cos - dy * sin, ry = dx * sin + dy * cos;
      if (i > 0) {
        length += (float) Math.hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1]);
      }
      xs[i] = rx;
      ys[i] = ry;
      minX = Math.min(minX, rx);
      maxX = Math.max(maxX, rx);
      minY = Math.min(minY, ry);
      maxY = Math.max(maxY, ry);
    }
    float boxWidth = maxX - minX, boxHeight = maxY - minY;
    float diagonal = (float) Math.hypot(boxWidth, boxHeight);
    if (diagonal < base * .04f) {
      return null;
    }
    float gap = (float) Math.hypot(xs[count - 1] - xs[0], ys[count - 1] - ys[0]);

    if (gap > diagonal * .3f) {
      if (stroke.brush != PaintBrush.ARROW) {
        return null;
      }
      // Open stroke: a straight arrow if every point stays close to the start-end line.
      float lx = xs[count - 1] - xs[0], ly = ys[count - 1] - ys[0];
      float lineLength = (float) Math.hypot(lx, ly);
      float maxDeviation = 0f;
      for (int i = 1; i < count - 1; i++) {
        float deviation = Math.abs((xs[i] - xs[0]) * ly - (ys[i] - ys[0]) * lx) / lineLength;
        maxDeviation = Math.max(maxDeviation, deviation);
      }
      if (maxDeviation > lineLength * MAX_LINE_DEVIATION) {
        return null;
      }
      float startX = stroke.getX(0) * width, startY = stroke.getY(0) * height;
      float endX = stroke.getX(count - 1) * width, endY = stroke.getY(count - 1) * height;
      float angle = (float) Math.toDegrees(Math.atan2(endY - startY, endX - startX));
      return new ShapeDrawing(ShapeDrawing.ARROW, stroke.color, false, stroke.width,
        (startX + endX) / 2f / width, (startY + endY) / 2f / height,
        lineLength / 2f / base, stroke.width * 2f, angle);
    }
    if (length < diagonal * 1.5f) {
      return null;
    }

    float cx = (minX + maxX) / 2f, cy = (minY + maxY) / 2f;
    float halfW = Math.max(1f, boxWidth / 2f), halfH = Math.max(1f, boxHeight / 2f);

    float ellipseError = 0f, rectError = 0f;
    float minRadius = Float.MAX_VALUE, maxRadius = 0f;
    for (int i = 0; i < count; i++) {
      float nx = (xs[i] - cx) / halfW, ny = (ys[i] - cy) / halfH;
      float radius = (float) Math.hypot(nx, ny);
      ellipseError += Math.abs(radius - 1f);
      minRadius = Math.min(minRadius, radius);
      maxRadius = Math.max(maxRadius, radius);
      float edge = Math.min(Math.min(Math.abs(nx - 1f), Math.abs(nx + 1f)), Math.min(Math.abs(ny - 1f), Math.abs(ny + 1f)));
      rectError += edge;
    }
    ellipseError /= count;
    rectError /= count;

    int shape;
    if (isStar(xs, ys, count, cx, cy, halfW, halfH)) {
      shape = ShapeDrawing.STAR;
    } else if (ellipseError <= MAX_CLOSED_ERROR && ellipseError <= rectError) {
      shape = ShapeDrawing.CIRCLE;
    } else if (rectError <= MAX_CLOSED_ERROR) {
      shape = ShapeDrawing.RECTANGLE;
    } else {
      return null;
    }

    // Back to image space.
    float backCos = (float) Math.cos(-rad), backSin = (float) Math.sin(-rad);
    float centerX = centroidX + cx * backCos - cy * backSin;
    float centerY = centroidY + cx * backSin + cy * backCos;
    float halfWidth = halfW / base, halfHeight = halfH / base;
    if (shape == ShapeDrawing.STAR) {
      float half = Math.max(halfWidth, halfHeight);
      halfWidth = halfHeight = half;
    }
    return new ShapeDrawing(shape, stroke.color, false, stroke.width, centerX / width, centerY / height, halfWidth, halfHeight, uprightRotation);
  }

  private static boolean isStar (float[] xs, float[] ys, int count, float cx, float cy, float halfW, float halfH) {
    if (count < 15) {
      return false;
    }
    float[] radii = new float[count];
    float max = 0f, min = Float.MAX_VALUE;
    for (int i = 0; i < count; i++) {
      radii[i] = (float) Math.hypot((xs[i] - cx) / halfW, (ys[i] - cy) / halfH);
      max = Math.max(max, radii[i]);
      min = Math.min(min, radii[i]);
    }
    if (min > max * .65f) {
      return false;
    }
    // Count alternations between the outer and inner radius bands.
    float high = min + (max - min) * .7f, low = min + (max - min) * .35f;
    int peaks = 0;
    int stateBand = 0;
    for (int i = 0; i < count; i++) {
      if (radii[i] >= high && stateBand != 1) {
        if (stateBand == -1 || stateBand == 0) {
          peaks++;
        }
        stateBand = 1;
      } else if (radii[i] <= low) {
        stateBand = -1;
      }
    }
    return peaks >= 4 && peaks <= 6;
  }
}
