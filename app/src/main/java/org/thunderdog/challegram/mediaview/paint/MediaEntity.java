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
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import androidx.annotation.Nullable;

import org.thunderdog.challegram.tool.Paints;

import java.util.ArrayList;
import java.util.List;

import me.vkryl.core.StringUtils;
import me.vkryl.core.util.Blob;

/**
 * Image layer backed by an app-managed asset: a sticker, an emoji, a GIF frame or a photo.
 */
public final class MediaEntity extends PaintEntity {
  public static final int KIND_STICKER = 0;
  public static final int KIND_EMOJI = 1;
  public static final int KIND_CUSTOM_EMOJI = 2;
  public static final int KIND_GIF = 3;
  public static final int KIND_PHOTO = 4;

  public static final int ANIMATION_NONE = 0;
  public static final int ANIMATION_LOTTIE = 1;
  public static final int ANIMATION_VIDEO = 2;

  public static final float DEFAULT_SIZE = .35f;

  public final int kind;
  public final String asset;
  /** Width divided by height. */
  public final float aspectRatio;
  /** Width as a fraction of the image's larger side, before {@link #scale}. */
  public final float size;
  /** TDLib file identifier of the sticker, or 0. Used only as sticker metadata for the sent photo. */
  public final int stickerFileId;
  public final long customEmojiId;
  /** True when the original media is animated. {@link #asset} always holds its first frame. */
  public final boolean sourceAnimated;
  public final String emoji;
  /** Stored copy of the animated original, or an empty string. */
  public final String animationAsset;
  public final int animationFormat;
  /** Length of one loop of {@link #animationAsset}. */
  public final int animationDurationMs;

  /** Frame drawn instead of {@link #asset} while rendering animated output. Never saved or copied. */
  private @Nullable Bitmap frameOverride;

  public MediaEntity (int kind, String asset, float aspectRatio, float size, int stickerFileId, long customEmojiId, boolean sourceAnimated, String emoji) {
    this(kind, asset, aspectRatio, size, stickerFileId, customEmojiId, sourceAnimated, emoji, null, ANIMATION_NONE, 0);
  }

  public MediaEntity (int kind, String asset, float aspectRatio, float size, int stickerFileId, long customEmojiId, boolean sourceAnimated, String emoji, @Nullable String animationAsset, int animationFormat, int animationDurationMs) {
    this.kind = kind;
    this.asset = asset;
    this.aspectRatio = aspectRatio;
    this.size = size;
    this.stickerFileId = stickerFileId;
    this.customEmojiId = customEmojiId;
    this.sourceAnimated = sourceAnimated;
    this.emoji = emoji != null ? emoji : "";
    boolean hasAnimation = !StringUtils.isEmpty(animationAsset) && animationFormat != ANIMATION_NONE && animationDurationMs > 0;
    this.animationAsset = hasAnimation ? animationAsset : "";
    this.animationFormat = hasAnimation ? animationFormat : ANIMATION_NONE;
    this.animationDurationMs = hasAnimation ? animationDurationMs : 0;
  }

  /** All assets this layer references. */
  public List<String> getAssetNames () {
    List<String> names = new ArrayList<>(2);
    names.add(asset);
    if (!animationAsset.isEmpty()) {
      names.add(animationAsset);
    }
    return names;
  }

  public void setFrameOverride (@Nullable Bitmap frame) {
    this.frameOverride = frame;
  }

  @Override
  public int getType () {
    return TYPE_MEDIA;
  }

  @Override
  public boolean supportsMirror () {
    return true;
  }

  @Override
  public boolean isAnimated () {
    return animationFormat != ANIMATION_NONE;
  }

  @Override
  public void collectMedia (List<MediaEntity> out, boolean animatedOnly) {
    if (!animatedOnly || isAnimated()) {
      out.add(this);
    }
  }

  @Override
  public PaintEntity copy () {
    MediaEntity copy = new MediaEntity(kind, asset, aspectRatio, size, stickerFileId, customEmojiId, sourceAnimated, emoji, animationAsset, animationFormat, animationDurationMs);
    copyTransformTo(copy);
    return copy;
  }

  @Override
  public float getContentWidth (float base) {
    return aspectRatio >= 1f ? size * base : size * base * aspectRatio;
  }

  @Override
  public float getContentHeight (float base) {
    return aspectRatio >= 1f ? size * base / aspectRatio : size * base;
  }

  private static final ThreadLocal<Paint> bitmapPaint = new ThreadLocal<>();

  @Override
  protected void drawContent (Canvas c, float base, boolean strict) {
    float w = getContentWidth(base), h = getContentHeight(base);
    drawImage(c, new RectF(-w / 2f, -h / 2f, w / 2f, h / 2f), strict);
  }

  /** Draws the current frame of this image into {@code dst}. */
  public void drawImage (Canvas c, RectF dst, boolean strict) {
    Bitmap bitmap = frameOverride != null && !frameOverride.isRecycled() ? frameOverride : PaintAssets.obtain(asset);
    if (bitmap == null) {
      if (strict) {
        throw new PaintState.RenderException("Missing layer asset");
      }
      float w = dst.width(), h = dst.height();
      c.drawRoundRect(dst, Math.min(w, h) * .1f, Math.min(w, h) * .1f, Paints.fillingPaint(0x40ffffff));
      return;
    }
    Paint paint = bitmapPaint.get();
    if (paint == null) {
      paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
      bitmapPaint.set(paint);
    }
    c.drawBitmap(bitmap, null, dst, paint);
  }

  @Override
  protected boolean compareContent (PaintEntity other) {
    MediaEntity b = (MediaEntity) other;
    return b.kind == kind && StringUtils.equalsOrBothEmpty(b.asset, asset) && b.aspectRatio == aspectRatio && b.size == size &&
      StringUtils.equalsOrBothEmpty(b.animationAsset, animationAsset) && b.animationFormat == animationFormat && b.animationDurationMs == animationDurationMs;
  }

  @Override
  protected void saveContent (Blob blob) {
    blob.writeVarint(kind);
    blob.writeString(asset);
    blob.writeFloat(aspectRatio);
    blob.writeFloat(size);
    blob.writeVarint(stickerFileId);
    blob.writeLong(customEmojiId);
    blob.writeBoolean(sourceAnimated);
    blob.writeString(emoji);
    blob.writeString(animationAsset);
    blob.writeVarint(animationFormat);
    blob.writeVarint(animationDurationMs);
  }

  static MediaEntity restoreContent (Blob blob, boolean hasAnimation) {
    int kind = blob.readVarint();
    String asset = blob.readString();
    float aspectRatio = blob.readFloat();
    float size = blob.readFloat();
    int stickerFileId = blob.readVarint();
    long customEmojiId = blob.readLong();
    boolean sourceAnimated = blob.readBoolean();
    String emoji = blob.readString();
    String animationAsset = null;
    int animationFormat = ANIMATION_NONE;
    int animationDurationMs = 0;
    if (hasAnimation) {
      animationAsset = blob.readString();
      animationFormat = blob.readVarint();
      animationDurationMs = blob.readVarint();
    }
    if (!PaintAssets.isValidName(asset) || !(aspectRatio > 0f) || Float.isInfinite(aspectRatio) || !(size > 0f)) {
      throw new IllegalArgumentException("Invalid media layer");
    }
    if (!StringUtils.isEmpty(animationAsset) && (!PaintAssets.isValidName(animationAsset) || animationFormat < ANIMATION_NONE || animationFormat > ANIMATION_VIDEO || animationDurationMs < 0)) {
      throw new IllegalArgumentException("Invalid animated layer");
    }
    return new MediaEntity(kind, asset, aspectRatio, size, stickerFileId, customEmojiId, sourceAnimated, emoji, animationAsset, animationFormat, animationDurationMs);
  }
}
