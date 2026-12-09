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

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import org.thunderdog.challegram.Log;
import org.thunderdog.challegram.N;
import org.thunderdog.challegram.U;

import java.io.File;

import me.vkryl.core.StringUtils;

/**
 * Frames of an animated layer's original (Lottie, video or GIF), looped.
 * Not thread-safe; use from a single worker thread and {@link #close()} when done.
 */
public abstract class PaintLayerAnimation {
  /** Longest side of decoded Lottie frames. */
  public static final int LOTTIE_FRAME_SIZE = 512;
  private static final int MAX_MEASURED_FRAMES = 6000;

  protected final int durationMs;

  private PaintLayerAnimation (int durationMs) {
    this.durationMs = durationMs;
  }

  /**
   * Returns the frame shown {@code timeMs} after the start, looping the original.
   * The bitmap is reused by the next call. Times passed to consecutive calls must not decrease.
   *
   * @return null when the frame cannot be decoded
   */
  @Nullable
  public abstract Bitmap frameAt (long timeMs);

  public abstract void close ();

  /** Opens the original of {@code entity}, or returns null when it is missing or broken. */
  @Nullable
  @WorkerThread
  public static PaintLayerAnimation open (MediaEntity entity) {
    if (!entity.isAnimated()) {
      return null;
    }
    File file = PaintAssets.getFile(entity.animationAsset);
    if (file == null || !file.exists()) {
      return null;
    }
    String path = file.getPath();
    switch (entity.animationFormat) {
      case MediaEntity.ANIMATION_LOTTIE:
        return LottieAnimation.open(path, entity.animationDurationMs);
      case MediaEntity.ANIMATION_VIDEO:
        return VideoAnimation.open(path, entity.animationDurationMs);
    }
    return null;
  }

  /** Length of one loop in milliseconds, 0 for a single frame, or -1 when the file cannot be read. */
  @WorkerThread
  public static int measureLottieDurationMs (String path) {
    String json = U.gzipFileToString(path);
    if (StringUtils.isEmpty(json)) {
      return -1;
    }
    double[] metadata = new double[3];
    long ptr = N.createLottieDecoder(path, json, metadata, 0);
    if (ptr == 0) {
      return -1;
    }
    N.destroyLottieDecoder(ptr);
    long totalFrameCount = (long) metadata[0];
    double frameRate = metadata[1];
    if (totalFrameCount <= 0 || frameRate <= 0) {
      return -1;
    }
    if (totalFrameCount == 1) {
      return 0;
    }
    double durationMs = metadata[2] > 0 ? metadata[2] * 1000.0 : totalFrameCount / frameRate * 1000.0;
    return (int) Math.max(1, Math.round(durationMs));
  }

  /** Length of one loop in milliseconds, 0 for a single frame, or -1 when the file cannot be read. */
  @WorkerThread
  public static int measureVideoDurationMs (String path) {
    long[] metadata = new long[N.DECODER_METADATA_ARRAY_SIZE];
    long ptr = N.createDecoder(path, metadata, 0, 0);
    if (ptr == 0) {
      return -1;
    }
    try {
      if (metadata[0] <= 0 || metadata[1] <= 0 || N.getVideoFrame(ptr, null, metadata) == 0) {
        return -1;
      }
      final long firstTimestamp = metadata[3];
      long lastTimestamp = firstTimestamp;
      long lastDelay = 0;
      int frameCount = 1;
      while (frameCount < MAX_MEASURED_FRAMES) {
        int ret = N.getVideoFrame(ptr, null, metadata);
        if (ret == 0) {
          return -1;
        }
        if (ret == 2) {
          // Looped back to the first frame.
          break;
        }
        lastDelay = metadata[3] - lastTimestamp;
        lastTimestamp = metadata[3];
        frameCount++;
      }
      if (frameCount == 1) {
        return 0;
      }
      long frameDelay = lastDelay > 0 ? lastDelay : Math.max(1, (lastTimestamp - firstTimestamp) / (frameCount - 1));
      long duration = lastTimestamp - firstTimestamp + frameDelay;
      return duration > 0 && duration < Integer.MAX_VALUE ? (int) duration : -1;
    } finally {
      N.destroyDecoder(ptr);
    }
  }

  private static final class LottieAnimation extends PaintLayerAnimation {
    private final long ptr;
    private final Bitmap bitmap;
    private final long totalFrameCount;
    private final double frameRate;
    private long lastFrameNo = -1;

    private LottieAnimation (long ptr, Bitmap bitmap, long totalFrameCount, double frameRate, int durationMs) {
      super(durationMs);
      this.ptr = ptr;
      this.bitmap = bitmap;
      this.totalFrameCount = totalFrameCount;
      this.frameRate = frameRate;
    }

    @Nullable
    static LottieAnimation open (String path, int durationMs) {
      String json = U.gzipFileToString(path);
      if (StringUtils.isEmpty(json)) {
        return null;
      }
      double[] metadata = new double[3];
      long ptr = N.createLottieDecoder(path, json, metadata, 0);
      if (ptr == 0) {
        return null;
      }
      long totalFrameCount = (long) metadata[0];
      double frameRate = metadata[1];
      int[] size = new int[2];
      N.getLottieSize(ptr, size);
      if (totalFrameCount <= 0 || frameRate <= 0 || size[0] <= 0 || size[1] <= 0) {
        N.destroyLottieDecoder(ptr);
        return null;
      }
      float ratio = Math.min(1f, (float) LOTTIE_FRAME_SIZE / (float) Math.max(size[0], size[1]));
      int width = Math.max(1, Math.round(size[0] * ratio));
      int height = Math.max(1, Math.round(size[1] * ratio));
      Bitmap bitmap;
      try {
        bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
      } catch (Throwable t) {
        Log.e("Unable to allocate a layer frame", t);
        N.destroyLottieDecoder(ptr);
        return null;
      }
      return new LottieAnimation(ptr, bitmap, totalFrameCount, frameRate, durationMs);
    }

    @Nullable
    @Override
    public Bitmap frameAt (long timeMs) {
      long local = durationMs > 0 ? timeMs % durationMs : 0;
      long frameNo = Math.min(totalFrameCount - 1, (long) ((double) local / 1000.0 * frameRate));
      if (frameNo != lastFrameNo) {
        bitmap.eraseColor(0);
        if (!N.getLottieFrame(ptr, bitmap, frameNo)) {
          lastFrameNo = -1;
          return null;
        }
        lastFrameNo = frameNo;
      }
      return bitmap;
    }

    @Override
    public void close () {
      N.destroyLottieDecoder(ptr);
      bitmap.recycle();
    }
  }

  private static final class VideoAnimation extends PaintLayerAnimation {
    private final long ptr;
    private final long[] metadata;
    private final Bitmap bitmap;
    private final int rotation;
    private @Nullable Bitmap rotated;
    private boolean rotatedValid;

    private long firstTimestamp;
    private int loopCount;
    private boolean hasPending;
    private long pendingTime;

    private VideoAnimation (long ptr, long[] metadata, Bitmap bitmap, int rotation, int durationMs) {
      super(durationMs);
      this.ptr = ptr;
      this.metadata = metadata;
      this.bitmap = bitmap;
      this.rotation = rotation;
    }

    @Nullable
    static VideoAnimation open (String path, int durationMs) {
      long[] metadata = new long[N.DECODER_METADATA_ARRAY_SIZE];
      long ptr = N.createDecoder(path, metadata, 0, 0);
      if (ptr == 0) {
        return null;
      }
      int width = (int) metadata[0];
      int height = (int) metadata[1];
      if (width <= 0 || height <= 0) {
        N.destroyDecoder(ptr);
        return null;
      }
      Bitmap bitmap;
      try {
        bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
      } catch (Throwable t) {
        Log.e("Unable to allocate a layer frame", t);
        N.destroyDecoder(ptr);
        return null;
      }
      VideoAnimation animation = new VideoAnimation(ptr, metadata, bitmap, U.getVideoRotation(path), durationMs);
      if (!animation.start()) {
        animation.close();
        return null;
      }
      return animation;
    }

    private boolean start () {
      if (N.getVideoFrame(ptr, bitmap, metadata) == 0 || N.isVideoBroken(ptr)) {
        return false;
      }
      firstTimestamp = metadata[3];
      decodeNext();
      return true;
    }

    /** Decodes the next frame without drawing it, so its time is known before it is shown. */
    private void decodeNext () {
      int ret = N.getVideoFrame(ptr, null, metadata);
      if (ret == 0) {
        hasPending = false;
        return;
      }
      if (ret == 2) {
        loopCount++;
      }
      hasPending = true;
      pendingTime = (long) loopCount * durationMs + Math.max(0, metadata[3] - firstTimestamp);
    }

    @Nullable
    @Override
    public Bitmap frameAt (long timeMs) {
      while (hasPending && pendingTime <= timeMs) {
        if (N.getVideoFrame(ptr, bitmap, metadata) == 0) {
          return null;
        }
        rotatedValid = false;
        decodeNext();
      }
      if (N.isVideoBroken(ptr)) {
        return null;
      }
      return rotation != 0 ? rotate() : bitmap;
    }

    @Nullable
    private Bitmap rotate () {
      if (rotatedValid && rotated != null) {
        return rotated;
      }
      boolean swap = U.isRotated(rotation);
      int width = swap ? bitmap.getHeight() : bitmap.getWidth();
      int height = swap ? bitmap.getWidth() : bitmap.getHeight();
      if (rotated == null) {
        try {
          rotated = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
          Log.e("Unable to allocate a layer frame", t);
          return null;
        }
      }
      rotated.eraseColor(0);
      Canvas c = new Canvas(rotated);
      c.translate(width / 2f, height / 2f);
      c.rotate(rotation);
      c.drawBitmap(bitmap, -bitmap.getWidth() / 2f, -bitmap.getHeight() / 2f, new Paint(Paint.FILTER_BITMAP_FLAG));
      rotatedValid = true;
      return rotated;
    }

    @Override
    public void close () {
      N.destroyDecoder(ptr);
      bitmap.recycle();
      if (rotated != null) {
        rotated.recycle();
      }
    }
  }
}
