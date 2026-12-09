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
package org.thunderdog.challegram.filegen;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import org.thunderdog.challegram.U;
import org.thunderdog.challegram.loader.ImageReader;
import org.thunderdog.challegram.mediaview.paint.MediaEntity;
import org.thunderdog.challegram.mediaview.paint.PaintLayerAnimation;
import org.thunderdog.challegram.mediaview.paint.PaintState;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Renders an edited photo with animated layers into a silent looping MP4:
 * the photo and the layers below the first animated one are rendered once,
 * the remaining layers are drawn on every frame.
 */
public final class AnimatedPhotoGen {
  public static final int MAX_SIZE = 854;
  public static final int FRAME_RATE = 30;
  private static final int DECODE_SIZE = PhotoGenerationInfo.SIZE_LIMIT;

  private AnimatedPhotoGen () { }

  @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.JELLY_BEAN_MR2)
  public static boolean isSupported () {
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2;
  }

  /** True when {@code paintState} should be sent as an animation on this device. */
  public static boolean needAnimation (@Nullable PaintState paintState) {
    return isSupported() && paintState != null && paintState.hasAnimatedLayers() && paintState.getAnimationDurationMs() > 0;
  }

  private static int alignSize (float size) {
    return Math.max(1, Math.round(size / 16f)) * 16;
  }

  /** Video size for an edited photo of {@code width}×{@code height}. */
  public static void getOutputSize (int width, int height, int[] out) {
    float scale = Math.max(1f, (float) Math.max(width, height) / (float) MAX_SIZE);
    out[0] = alignSize(width / scale);
    out[1] = alignSize(height / scale);
  }

  private static int bitrate (int width, int height) {
    return Math.max(1_000_000, Math.min(4_000_000, Math.round(width * height * FRAME_RATE * .1f)));
  }

  /**
   * Generates the video at {@code info.getDestinationPath()}.
   *
   * @throws PaintState.RenderException when edits cannot be reproduced
   */
  @WorkerThread
  static void generate (PhotoGenerationInfo info, AtomicBoolean canceled) throws Throwable {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR2) {
      throw new IllegalStateException("Animated photos are not supported");
    }
    if (info.isPaintStateMissing()) {
      throw new PaintState.RenderException("Edited photo data is missing");
    }
    final PaintState paintState = info.getPaintState();
    final int firstAnimated = paintState != null ? paintState.getFirstAnimatedLayerIndex() : -1;
    final int durationMs = paintState != null ? paintState.getAnimationDurationMs() : 0;
    if (firstAnimated == -1 || durationMs <= 0) {
      throw new IllegalStateException("No animated layers");
    }

    Bitmap base = null;
    Bitmap frame = null;
    BitmapVideoEncoder encoder = null;
    List<MediaEntity> animatedLayers = new ArrayList<>();
    List<PaintLayerAnimation> animations = new ArrayList<>();
    boolean success = false;
    try {
      info.setLayerLimit(firstAnimated);
      base = renderBase(info);
      if (base == null) {
        throw new IllegalStateException("Unable to read the photo");
      }

      for (MediaEntity media : paintState.collectMedia(true, firstAnimated)) {
        PaintLayerAnimation animation = PaintLayerAnimation.open(media);
        if (animation == null) {
          throw new PaintState.RenderException("Animated layer is missing");
        }
        animatedLayers.add(media);
        animations.add(animation);
      }

      int[] size = new int[2];
      getOutputSize(base.getWidth(), base.getHeight(), size);
      final int width = size[0], height = size[1];
      frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
      Canvas c = new Canvas(frame);
      Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
      Rect frameRect = new Rect(0, 0, width, height);
      final float scaleX = (float) width / (float) base.getWidth();
      final float scaleY = (float) height / (float) base.getHeight();

      encoder = new BitmapVideoEncoder(info.getDestinationPath(), width, height, FRAME_RATE, bitrate(width, height));
      final int frameCount = Math.max(1, Math.round((float) durationMs * FRAME_RATE / 1000f));
      for (int i = 0; i < frameCount; i++) {
        if (canceled.get() || Thread.currentThread().isInterrupted()) {
          return;
        }
        final long timeMs = (long) i * 1000L / FRAME_RATE;
        for (int j = 0; j < animations.size(); j++) {
          Bitmap layerFrame = animations.get(j).frameAt(timeMs);
          if (layerFrame == null) {
            throw new PaintState.RenderException("Unable to decode an animated layer");
          }
          animatedLayers.get(j).setFrameOverride(layerFrame);
        }
        // Like photos, transparent areas become white.
        frame.eraseColor(0xffffffff);
        c.drawBitmap(base, null, frameRect, bitmapPaint);
        int saveCount = c.save();
        c.scale(scaleX, scaleY);
        info.drawLayers(c, firstAnimated, Integer.MAX_VALUE);
        c.restoreToCount(saveCount);
        encoder.encodeFrame(frame, (long) i * 1_000_000_000L / FRAME_RATE);
      }
      encoder.finish();
      success = true;
    } finally {
      for (MediaEntity media : animatedLayers) {
        media.setFrameOverride(null);
      }
      for (PaintLayerAnimation animation : animations) {
        animation.close();
      }
      if (encoder != null) {
        encoder.release();
      }
      U.recycle(frame);
      U.recycle(base);
      if (!success) {
        //noinspection ResultOfMethodCallIgnored
        new File(info.getDestinationPath()).delete();
      }
    }
  }

  /** The edited photo with drawings and the layers below the layer limit. */
  @Nullable
  private static Bitmap renderBase (PhotoGenerationInfo info) throws Throwable {
    final String path = info.getOriginalPath();
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inSampleSize = 1;
    if (!info.isFiltered()) {
      try (InputStream is = U.openInputStream(path)) {
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeStream(is, null, opts);
        opts.inSampleSize = ImageReader.ceilInSampleSize(opts.outWidth, opts.outHeight, DECODE_SIZE, DECODE_SIZE);
      }
    }
    opts.inJustDecodeBounds = false;
    opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
    Bitmap bitmap;
    try (InputStream is = U.openInputStream(path)) {
      bitmap = info.readImage(is, opts, path);
    }
    if (bitmap == null) {
      return null;
    }
    Bitmap processed = info.process(bitmap, true);
    if (processed != bitmap) {
      bitmap.recycle();
    }
    return processed;
  }
}
