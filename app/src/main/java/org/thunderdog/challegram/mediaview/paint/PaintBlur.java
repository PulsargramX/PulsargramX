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

/**
 * Bounded, platform-independent blur for small sample bitmaps.
 *
 * Three box-blur passes approximate a Gaussian. Colors are blurred premultiplied,
 * so transparent pixels do not darken their neighbours.
 */
public final class PaintBlur {
  private PaintBlur () { }

  /**
   * Longest side of the blur sample. Fixed, so output and previews blur the same image area.
   * With {@link #RADIUS} the spread is about 2% of the image's long side.
   */
  public static final int SAMPLE_SIZE = 160;
  public static final int RADIUS = 3;
  private static final int MAX_PIXELS = 512 * 512;

  public static void blur (Bitmap bitmap, int radius) {
    int width = bitmap.getWidth(), height = bitmap.getHeight();
    if (radius <= 0 || width <= 0 || height <= 0 || width * height > MAX_PIXELS) {
      throw new IllegalArgumentException("Unsupported blur sample " + width + "x" + height);
    }
    int[] pixels = new int[width * height];
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
    blur(pixels, width, height, radius);
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
  }

  /** Blurs non-premultiplied ARGB pixels in place. */
  public static void blur (int[] pixels, int width, int height, int radius) {
    final int count = width * height;
    float[] a = new float[count], r = new float[count], g = new float[count], b = new float[count];
    for (int i = 0; i < count; i++) {
      int color = pixels[i];
      float alpha = ((color >>> 24) & 0xff) / 255f;
      a[i] = alpha;
      r[i] = ((color >> 16) & 0xff) * alpha;
      g[i] = ((color >> 8) & 0xff) * alpha;
      b[i] = (color & 0xff) * alpha;
    }
    float[] tmp = new float[Math.max(width, height)];
    for (int pass = 0; pass < 3; pass++) {
      for (float[] channel : new float[][] {a, r, g, b}) {
        boxHorizontal(channel, tmp, width, height, radius);
        boxVertical(channel, tmp, width, height, radius);
      }
    }
    for (int i = 0; i < count; i++) {
      float alpha = a[i];
      if (alpha <= 1f / 512f) {
        pixels[i] = 0;
        continue;
      }
      int ai = clamp(Math.round(alpha * 255f));
      int ri = clamp(Math.round(r[i] / alpha));
      int gi = clamp(Math.round(g[i] / alpha));
      int bi = clamp(Math.round(b[i] / alpha));
      pixels[i] = (ai << 24) | (ri << 16) | (gi << 8) | bi;
    }
  }

  private static int clamp (int value) {
    return value < 0 ? 0 : Math.min(value, 255);
  }

  private static void boxHorizontal (float[] data, float[] tmp, int width, int height, int radius) {
    final float div = radius * 2 + 1;
    for (int y = 0; y < height; y++) {
      int row = y * width;
      float sum = 0f;
      for (int i = -radius; i <= radius; i++) {
        sum += data[row + clampIndex(i, width)];
      }
      for (int x = 0; x < width; x++) {
        tmp[x] = sum / div;
        sum += data[row + clampIndex(x + radius + 1, width)] - data[row + clampIndex(x - radius, width)];
      }
      System.arraycopy(tmp, 0, data, row, width);
    }
  }

  private static void boxVertical (float[] data, float[] tmp, int width, int height, int radius) {
    final float div = radius * 2 + 1;
    for (int x = 0; x < width; x++) {
      float sum = 0f;
      for (int i = -radius; i <= radius; i++) {
        sum += data[clampIndex(i, height) * width + x];
      }
      for (int y = 0; y < height; y++) {
        tmp[y] = sum / div;
        sum += data[clampIndex(y + radius + 1, height) * width + x] - data[clampIndex(y - radius, height) * width + x];
      }
      for (int y = 0; y < height; y++) {
        data[y * width + x] = tmp[y];
      }
    }
  }

  private static int clampIndex (int index, int size) {
    return index < 0 ? 0 : Math.min(index, size - 1);
  }
}
