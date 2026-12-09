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

/**
 * A raster paint operation. Elements are drawn in order into the paint layer,
 * in source-relative coordinates where the image occupies {@code (x, y, width, height)}.
 */
public interface PaintElement {
  void render (Canvas c, int x, int y, int width, int height);
  boolean compareElement (PaintElement other);
}
