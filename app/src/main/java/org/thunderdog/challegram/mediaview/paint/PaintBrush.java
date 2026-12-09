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

import androidx.annotation.StringRes;

import org.thunderdog.challegram.R;
import org.thunderdog.challegram.unsorted.Settings;

/**
 * Freehand brush kinds and their persistent defaults.
 *
 * Stroke widths are stored as a fraction of the larger side of the painted image,
 * so the same stroke renders identically in the editor, previews and generated files.
 */
public final class PaintBrush {
  private PaintBrush () { }

  public static final int PEN = 0;
  public static final int ARROW = 1;
  public static final int MARKER = 2;
  public static final int NEON = 3;
  public static final int BLUR = 4;
  public static final int ERASER = 5;

  public static final int COUNT = 6;

  public static final int COLOR_WHITE = 0xffffffff;
  public static final int COLOR_BLACK = 0xff000000;
  public static final int COLOR_RED = 0xffff453a;
  public static final int COLOR_ORANGE = 0xffff8a00;
  public static final int COLOR_YELLOW = 0xffffd60a;
  public static final int COLOR_GREEN = 0xff34c759;
  public static final int COLOR_CYAN = 0xff64d2ff;
  public static final int COLOR_BLUE = 0xff0a84ff;
  public static final int COLOR_PURPLE = 0xffbf5af2;
  public static final int COLOR_PINK = 0xffff2d92;

  public static final int[] PALETTE = {
    COLOR_WHITE, COLOR_BLACK, COLOR_RED, COLOR_ORANGE, COLOR_YELLOW,
    COLOR_GREEN, COLOR_CYAN, COLOR_BLUE, COLOR_PURPLE, COLOR_PINK
  };

  public static final float MIN_WIDTH = .004f;
  public static final float MAX_WIDTH = .07f;

  public static boolean isValid (int brush) {
    return brush >= 0 && brush < COUNT;
  }

  public static boolean usesColor (int brush) {
    return brush != BLUR && brush != ERASER;
  }

  public static float getDefaultWeight (int brush) {
    switch (brush) {
      case MARKER:
      case NEON:
        return .5f;
      case BLUR:
      case ERASER:
        return .75f;
    }
    return .25f;
  }

  public static int getDefaultColor (int brush) {
    switch (brush) {
      case ARROW:
        return COLOR_ORANGE;
      case MARKER:
        return COLOR_YELLOW;
      case NEON:
        return COLOR_GREEN;
    }
    return COLOR_RED;
  }

  /** Visual width multiplier, so brushes feel similar at the same slider position. */
  public static float getWidthScale (int brush) {
    switch (brush) {
      case MARKER:
        return 1.5f;
      case NEON:
        return 1.1f;
      case BLUR:
      case ERASER:
        return 1.75f;
    }
    return 1f;
  }

  public static float weightToWidth (int brush, float weight) {
    weight = Math.max(0f, Math.min(1f, weight));
    return (MIN_WIDTH + (MAX_WIDTH - MIN_WIDTH) * weight * weight) * getWidthScale(brush);
  }

  public static @StringRes int getName (int brush) {
    switch (brush) {
      case ARROW:
        return R.string.PaintBrushArrow;
      case MARKER:
        return R.string.PaintBrushMarker;
      case NEON:
        return R.string.PaintBrushNeon;
      case BLUR:
        return R.string.PaintBrushBlur;
      case ERASER:
        return R.string.PaintBrushEraser;
    }
    return R.string.PaintBrushPen;
  }

  // Remembered tool settings. Canvas content is never stored here.

  private static final String KEY_BRUSH = "paint_brush";
  private static final String KEY_COLOR_PREFIX = "paint_color_";
  private static final String KEY_WEIGHT_PREFIX = "paint_weight_";

  public static int restoreBrush () {
    int brush = Settings.instance().getInt(KEY_BRUSH, PEN);
    return isValid(brush) ? brush : PEN;
  }

  public static void saveBrush (int brush) {
    Settings.instance().putInt(KEY_BRUSH, brush);
  }

  public static int restoreColor (int brush) {
    return Settings.instance().getInt(KEY_COLOR_PREFIX + brush, getDefaultColor(brush));
  }

  public static void saveColor (int brush, int color) {
    Settings.instance().putInt(KEY_COLOR_PREFIX + brush, color);
  }

  public static float restoreWeight (int brush) {
    float weight = Settings.instance().pmc().getFloat(KEY_WEIGHT_PREFIX + brush, getDefaultWeight(brush));
    return Math.max(0f, Math.min(1f, weight));
  }

  public static void saveWeight (int brush, float weight) {
    Settings.instance().putFloat(KEY_WEIGHT_PREFIX + brush, weight);
  }
}
