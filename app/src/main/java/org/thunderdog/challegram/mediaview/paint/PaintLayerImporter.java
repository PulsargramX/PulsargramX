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

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.Log;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.core.Background;
import org.thunderdog.challegram.emoji.Emoji;
import org.thunderdog.challegram.emoji.EmojiInfo;
import org.thunderdog.challegram.filegen.TdlibFileGenerationManager;
import org.thunderdog.challegram.loader.ImageReader;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.tool.UI;

import java.io.InputStream;

import me.vkryl.core.StringUtils;

/**
 * Turns stickers, emoji, GIFs and picked photos into stored assets for media layers.
 * Animated sources keep their first frame as the layer image and a copy of the original.
 */
public final class PaintLayerImporter {
  public interface Callback {
    /** Called on the UI thread; {@code entity} is null on failure. */
    void onLayerReady (@Nullable MediaEntity entity);
  }

  private static final int STICKER_SIZE = 512;
  private static final float EMOJI_SIZE = .22f;

  private PaintLayerImporter () { }

  private static void deliver (Callback callback, @Nullable MediaEntity entity) {
    UI.post(() -> callback.onLayerReady(entity));
  }

  private static void download (Tdlib tdlib, TdApi.File file, RunnablePath after) {
    if (file.local != null && file.local.isDownloadingCompleted && !StringUtils.isEmpty(file.local.path)) {
      Background.instance().post(() -> after.run(file.local.path));
      return;
    }
    tdlib.send(new TdApi.DownloadFile(file.id, 32, 0, 0, true), (result, error) -> {
      if (result != null && result.local != null && result.local.isDownloadingCompleted && !StringUtils.isEmpty(result.local.path)) {
        Background.instance().post(() -> after.run(result.local.path));
      } else {
        Background.instance().post(() -> after.run(null));
      }
    });
  }

  private interface RunnablePath {
    void run (@Nullable String path);
  }

  public static void importSticker (Tdlib tdlib, TdApi.Sticker sticker, boolean asEmoji, @Nullable String emoji, Callback callback) {
    long customEmojiId = sticker.fullType instanceof TdApi.StickerFullTypeCustomEmoji ? ((TdApi.StickerFullTypeCustomEmoji) sticker.fullType).customEmojiId : 0;
    final int kind;
    if (customEmojiId != 0) {
      kind = MediaEntity.KIND_CUSTOM_EMOJI;
    } else if (asEmoji) {
      kind = MediaEntity.KIND_EMOJI;
    } else {
      kind = MediaEntity.KIND_STICKER;
    }
    final boolean animated = sticker.format.getConstructor() != TdApi.StickerFormatWebp.CONSTRUCTOR;
    download(tdlib, sticker.sticker, path -> {
      Bitmap bitmap = null;
      if (path != null) {
        try {
          switch (sticker.format.getConstructor()) {
            case TdApi.StickerFormatTgs.CONSTRUCTOR:
              bitmap = ImageReader.decodeLottieFrame(path, STICKER_SIZE);
              break;
            case TdApi.StickerFormatWebm.CONSTRUCTOR:
              bitmap = ImageReader.decodeVideoFrame(path, STICKER_SIZE);
              break;
            default:
              bitmap = decodeBounded(path, STICKER_SIZE);
              break;
          }
        } catch (Throwable t) {
          Log.e("Unable to decode sticker for a layer", t);
        }
      }
      String asset = store(bitmap, true);
      if (asset == null) {
        deliver(callback, null);
        return;
      }
      AnimationSource source = null;
      if (animated && path != null) {
        boolean lottie = sticker.format.getConstructor() == TdApi.StickerFormatTgs.CONSTRUCTOR;
        source = storeAnimation(path, lottie ? "tgs" : "webm", lottie ? MediaEntity.ANIMATION_LOTTIE : MediaEntity.ANIMATION_VIDEO);
      }
      float size = kind == MediaEntity.KIND_STICKER ? MediaEntity.DEFAULT_SIZE : EMOJI_SIZE;
      int stickerFileId = kind == MediaEntity.KIND_STICKER ? sticker.sticker.id : 0;
      MediaEntity entity = newEntity(kind, asset, aspectRatio(bitmap), size, stickerFileId, customEmojiId, animated, emoji, source);
      U.recycle(bitmap);
      deliver(callback, entity);
    });
  }

  public static void importEmoji (Tdlib tdlib, String emoji, Callback callback) {
    tdlib.send(new TdApi.GetAnimatedEmoji(emoji), (result, error) -> {
      if (result != null && result.sticker != null) {
        importSticker(tdlib, result.sticker, true, emoji, entity -> {
          if (entity != null) {
            callback.onLayerReady(entity);
          } else {
            Background.instance().post(() -> importEmojiSprite(emoji, callback));
          }
        });
      } else {
        Background.instance().post(() -> importEmojiSprite(emoji, callback));
      }
    });
  }

  private static void importEmojiSprite (String emoji, Callback callback) {
    EmojiInfo info = Emoji.instance().getEmojiInfo(emoji);
    Bitmap bitmap = null;
    if (info != null) {
      try {
        int size = 160;
        bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bitmap);
        if (!Emoji.instance().draw(c, info, new Rect(0, 0, size, size))) {
          bitmap.recycle();
          bitmap = null;
        }
      } catch (Throwable t) {
        Log.e("Unable to draw emoji for a layer", t);
        U.recycle(bitmap);
        bitmap = null;
      }
    }
    String asset = store(bitmap, true);
    MediaEntity entity = asset != null ? new MediaEntity(MediaEntity.KIND_EMOJI, asset, 1f, EMOJI_SIZE, 0, 0, false, emoji) : null;
    U.recycle(bitmap);
    deliver(callback, entity);
  }

  public static void importAnimation (Tdlib tdlib, TdApi.Animation animation, Callback callback) {
    download(tdlib, animation.animation, path -> {
      Bitmap bitmap = null;
      if (path != null) {
        if ("image/gif".equals(animation.mimeType)) {
          bitmap = decodeBounded(path, PaintAssets.MAX_ASSET_SIZE);
        } else {
          bitmap = decodeVideoFirstFrame(path);
        }
      }
      String asset = store(bitmap, false);
      AnimationSource source = null;
      if (asset != null && path != null) {
        source = storeAnimation(path, "image/gif".equals(animation.mimeType) ? "gif" : "mp4", MediaEntity.ANIMATION_VIDEO);
      }
      MediaEntity entity = asset != null ? newEntity(MediaEntity.KIND_GIF, asset, aspectRatio(bitmap), MediaEntity.DEFAULT_SIZE * 1.4f, 0, 0, true, null, source) : null;
      U.recycle(bitmap);
      deliver(callback, entity);
    });
  }

  public static void importPhoto (ContentResolver resolver, Uri uri, Callback callback) {
    Background.instance().post(() -> {
      Bitmap bitmap = null;
      try {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        try (InputStream in = resolver.openInputStream(uri)) {
          BitmapFactory.decodeStream(in, null, opts);
        }
        if (opts.outWidth > 0 && opts.outHeight > 0) {
          int sample = 1;
          while (Math.max(opts.outWidth, opts.outHeight) / (sample * 2) >= PaintAssets.MAX_ASSET_SIZE) {
            sample *= 2;
          }
          BitmapFactory.Options decode = new BitmapFactory.Options();
          decode.inSampleSize = sample;
          decode.inPreferredConfig = Bitmap.Config.ARGB_8888;
          try (InputStream in = resolver.openInputStream(uri)) {
            bitmap = BitmapFactory.decodeStream(in, null, decode);
          }
          if (bitmap != null) {
            int rotation = U.getRotationForExifOrientation(U.getExifOrientation(uri.toString()));
            if (rotation != 0) {
              bitmap = TdlibFileGenerationManager.rotateBitmap(bitmap, rotation);
            }
          }
        }
      } catch (Throwable t) {
        Log.e("Unable to decode picked photo for a layer", t);
        U.recycle(bitmap);
        bitmap = null;
      }
      boolean hasAlpha = bitmap != null && bitmap.hasAlpha();
      String asset = store(bitmap, hasAlpha);
      MediaEntity entity = asset != null ? new MediaEntity(MediaEntity.KIND_PHOTO, asset, aspectRatio(bitmap), MediaEntity.DEFAULT_SIZE * 1.4f, 0, 0, false, null) : null;
      U.recycle(bitmap);
      deliver(callback, entity);
    });
  }

  private static final class AnimationSource {
    final String asset;
    final int format;
    final int durationMs;

    AnimationSource (String asset, int format, int durationMs) {
      this.asset = asset;
      this.format = format;
      this.durationMs = durationMs;
    }
  }

  /** Copies an animated original, or returns null when it has a single frame or cannot be read. */
  @Nullable
  private static AnimationSource storeAnimation (String path, String extension, int format) {
    int durationMs;
    try {
      durationMs = format == MediaEntity.ANIMATION_LOTTIE ?
        PaintLayerAnimation.measureLottieDurationMs(path) :
        PaintLayerAnimation.measureVideoDurationMs(path);
    } catch (Throwable t) {
      Log.e("Unable to read animated layer", t);
      return null;
    }
    if (durationMs <= 0) {
      return null;
    }
    String asset = PaintAssets.storeFile(path, extension);
    return asset != null ? new AnimationSource(asset, format, durationMs) : null;
  }

  private static MediaEntity newEntity (int kind, String asset, float aspectRatio, float size, int stickerFileId, long customEmojiId, boolean sourceAnimated, @Nullable String emoji, @Nullable AnimationSource source) {
    return new MediaEntity(kind, asset, aspectRatio, size, stickerFileId, customEmojiId, sourceAnimated, emoji,
      source != null ? source.asset : null,
      source != null ? source.format : MediaEntity.ANIMATION_NONE,
      source != null ? source.durationMs : 0
    );
  }

  @Nullable
  private static Bitmap decodeBounded (String path, int maxSize) {
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inJustDecodeBounds = true;
    ImageReader.decodeFile(path, opts);
    if (opts.outWidth <= 0 || opts.outHeight <= 0) {
      return null;
    }
    int sample = 1;
    while (Math.max(opts.outWidth, opts.outHeight) / (sample * 2) >= maxSize) {
      sample *= 2;
    }
    opts = new BitmapFactory.Options();
    opts.inSampleSize = sample;
    opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
    return ImageReader.decodeFile(path, opts);
  }

  @Nullable
  private static Bitmap decodeVideoFirstFrame (String path) {
    MediaMetadataRetriever retriever = new MediaMetadataRetriever();
    try {
      retriever.setDataSource(path);
      return retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
    } catch (Throwable t) {
      Log.e("Unable to read animation frame for a layer", t);
      return null;
    } finally {
      try {
        retriever.release();
      } catch (Throwable ignored) { }
    }
  }

  @Nullable
  private static String store (@Nullable Bitmap bitmap, boolean hasAlpha) {
    if (bitmap == null || bitmap.isRecycled() || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
      return null;
    }
    return PaintAssets.store(bitmap, hasAlpha);
  }

  private static float aspectRatio (@Nullable Bitmap bitmap) {
    return bitmap != null && bitmap.getHeight() > 0 ? (float) bitmap.getWidth() / (float) bitmap.getHeight() : 1f;
  }
}
