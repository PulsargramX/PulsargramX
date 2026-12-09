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
import android.graphics.RectF;

import java.util.List;

import me.vkryl.core.util.Blob;

/**
 * A positioned layer above the paint layer.
 *
 * The center is normalized to the painted image size. Sizes are fractions of the image's
 * larger side, so a layer renders identically at every preview and output resolution.
 */
public abstract class PaintEntity {
  public static final int TYPE_TEXT = 1;
  public static final int TYPE_MEDIA = 2;

  public int id;
  public float centerX, centerY;
  public float scale = 1f;
  public float rotation;
  public boolean mirrored;

  protected PaintEntity () { }

  public abstract int getType ();

  /** Untransformed content width in pixels for the given base (image larger side). */
  public abstract float getContentWidth (float base);
  public abstract float getContentHeight (float base);

  /** Draws the content centered at (0, 0), before rotation is applied by the caller. */
  protected abstract void drawContent (Canvas c, float base, boolean strict);

  public abstract PaintEntity copy ();

  protected abstract boolean compareContent (PaintEntity other);

  protected abstract void saveContent (Blob blob);

  public boolean supportsMirror () {
    return false;
  }

  public boolean isAnimated () {
    return false;
  }

  /** Adds images this layer draws, such as custom emoji of a text layer, to {@code out}. */
  public void collectMedia (List<MediaEntity> out, boolean animatedOnly) { }

  public float getScaledWidth (float base) {
    return getContentWidth(base) * scale;
  }

  public float getScaledHeight (float base) {
    return getContentHeight(base) * scale;
  }

  public final void draw (Canvas c, int x, int y, int width, int height, boolean strict) {
    float base = BrushStroke.getBase(width, height);
    c.save();
    c.translate(x + centerX * width, y + centerY * height);
    if (rotation != 0f) {
      c.rotate(rotation);
    }
    if (scale != 1f) {
      c.scale(scale, scale);
    }
    if (mirrored && supportsMirror()) {
      c.scale(-1f, 1f);
    }
    drawContent(c, base, strict);
    c.restore();
  }

  /** Returns true if the point in image space (x, y within width × height) hits the layer. */
  public boolean hitTest (float px, float py, int width, int height, float slop) {
    float base = BrushStroke.getBase(width, height);
    float cx = centerX * width, cy = centerY * height;
    double rad = Math.toRadians(-rotation);
    float dx = px - cx, dy = py - cy;
    float lx = (float) (dx * Math.cos(rad) - dy * Math.sin(rad));
    float ly = (float) (dx * Math.sin(rad) + dy * Math.cos(rad));
    float hw = getScaledWidth(base) / 2f + slop;
    float hh = getScaledHeight(base) / 2f + slop;
    return Math.abs(lx) <= hw && Math.abs(ly) <= hh;
  }

  /** Bounds before rotation, centered at the layer center, in image space. */
  public void getBounds (RectF out, int width, int height) {
    float base = BrushStroke.getBase(width, height);
    float cx = centerX * width, cy = centerY * height;
    float hw = getScaledWidth(base) / 2f, hh = getScaledHeight(base) / 2f;
    out.set(cx - hw, cy - hh, cx + hw, cy + hh);
  }

  protected void copyTransformTo (PaintEntity target) {
    target.id = id;
    target.centerX = centerX;
    target.centerY = centerY;
    target.scale = scale;
    target.rotation = rotation;
    target.mirrored = mirrored;
  }

  public void setTransform (PaintEntity from) {
    this.centerX = from.centerX;
    this.centerY = from.centerY;
    this.scale = from.scale;
    this.rotation = from.rotation;
    this.mirrored = from.mirrored;
  }

  public final boolean compareEntity (PaintEntity other) {
    return other != null && other.getType() == getType() &&
      other.centerX == centerX && other.centerY == centerY &&
      other.scale == scale && other.rotation == rotation && other.mirrored == mirrored &&
      compareContent(other);
  }

  public final void save (Blob blob) {
    blob.writeVarint(getType());
    blob.writeVarint(id);
    blob.writeFloat(centerX);
    blob.writeFloat(centerY);
    blob.writeFloat(scale);
    blob.writeFloat(rotation);
    blob.writeBoolean(mirrored);
    saveContent(blob);
  }

  public static PaintEntity restore (Blob blob, int formatVersion) {
    int type = blob.readVarint();
    int id = blob.readVarint();
    float centerX = blob.readFloat();
    float centerY = blob.readFloat();
    float scale = blob.readFloat();
    float rotation = blob.readFloat();
    boolean mirrored = blob.readBoolean();
    PaintEntity entity;
    switch (type) {
      case TYPE_TEXT:
        entity = TextEntity.restoreContent(blob, formatVersion >= 4);
        break;
      case TYPE_MEDIA:
        entity = MediaEntity.restoreContent(blob, formatVersion >= 3);
        break;
      default:
        throw new IllegalArgumentException("Unknown layer type: " + type);
    }
    if (!(scale > 0f) || Float.isInfinite(scale)) {
      throw new IllegalArgumentException("Invalid layer scale");
    }
    entity.id = id;
    entity.centerX = centerX;
    entity.centerY = centerY;
    entity.scale = scale;
    entity.rotation = rotation;
    entity.mirrored = mirrored;
    return entity;
  }
}
