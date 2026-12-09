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
import android.graphics.BitmapFactory;

import androidx.annotation.Nullable;
import androidx.collection.LruCache;

import org.thunderdog.challegram.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.SecureRandom;
import java.util.Locale;

import me.vkryl.core.FileUtils;
import me.vkryl.core.StringUtils;

/**
 * App-managed copies of layer images (stickers, emoji, GIF frames and picked photos)
 * and of animated layer originals.
 *
 * Layers reference assets by name, so queued uploads keep rendering the same pixels
 * after the picker, the provider grant or TDLib's cache are gone.
 */
public final class PaintAssets {
  private PaintAssets () { }

  /** Longest side of a stored asset. */
  public static final int MAX_ASSET_SIZE = 1600;
  private static final int CACHE_SIZE_BYTES = 32 * 1024 * 1024;

  private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(CACHE_SIZE_BYTES) {
    @Override
    protected int sizeOf (String key, Bitmap value) {
      return value.getByteCount();
    }
  };

  public static File getDirectory () {
    return new File(PaintState.getPaintsDir(), "assets");
  }

  public static boolean isValidName (String name) {
    if (StringUtils.isEmpty(name) || name.length() > 64) {
      return false;
    }
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '_')) {
        return false;
      }
    }
    return !name.startsWith(".");
  }

  @Nullable
  public static File getFile (String name) {
    return isValidName(name) ? new File(getDirectory(), name) : null;
  }

  public static boolean exists (String name) {
    File file = getFile(name);
    return file != null && file.exists() && file.length() > 0;
  }

  private static final SecureRandom random = new SecureRandom();

  /** Stores {@code bitmap} and returns the new asset name, or null on failure. Call off the UI thread. */
  @Nullable
  public static String store (Bitmap bitmap, boolean hasAlpha) {
    if (bitmap == null || bitmap.isRecycled() || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
      return null;
    }
    File dir = getDirectory();
    if (!FileUtils.createDirectory(dir)) {
      return null;
    }
    Bitmap scaled = bitmap;
    int maxSide = Math.max(bitmap.getWidth(), bitmap.getHeight());
    if (maxSide > MAX_ASSET_SIZE) {
      float ratio = (float) MAX_ASSET_SIZE / maxSide;
      scaled = Bitmap.createScaledBitmap(bitmap, Math.max(1, Math.round(bitmap.getWidth() * ratio)), Math.max(1, Math.round(bitmap.getHeight() * ratio)), true);
    }
    String name;
    File file;
    do {
      name = String.format(Locale.US, "%016x", random.nextLong()) + (hasAlpha ? ".png" : ".jpg");
      file = new File(dir, name);
    } while (file.exists());
    boolean ok = false;
    try (FileOutputStream out = new FileOutputStream(file)) {
      ok = scaled.compress(hasAlpha ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, hasAlpha ? 100 : 92, out);
    } catch (Throwable t) {
      Log.e("Unable to store paint asset", t);
    }
    if (scaled != bitmap) {
      scaled.recycle();
    }
    if (!ok) {
      FileUtils.delete(file, false);
      return null;
    }
    return name;
  }

  /** Largest original stored for an animated layer. */
  public static final long MAX_FILE_SIZE = 32L * 1024 * 1024;

  /**
   * Copies {@code path} and returns the new asset name, or null on failure. Call off the UI thread.
   *
   * @param extension lowercase letters and digits, without the dot
   */
  @Nullable
  public static String storeFile (String path, String extension) {
    File source = new File(path);
    long length = source.length();
    if (length <= 0 || length > MAX_FILE_SIZE) {
      return null;
    }
    File dir = getDirectory();
    if (!FileUtils.createDirectory(dir)) {
      return null;
    }
    String name;
    File file;
    do {
      name = String.format(Locale.US, "%016x", random.nextLong()) + "." + extension;
      file = new File(dir, name);
    } while (file.exists());
    if (!isValidName(name)) {
      return null;
    }
    boolean ok = false;
    try (FileInputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(file)) {
      byte[] buffer = new byte[64 * 1024];
      int read;
      long total = 0;
      while ((read = in.read(buffer)) != -1) {
        out.write(buffer, 0, read);
        total += read;
      }
      ok = total == length;
    } catch (Throwable t) {
      Log.e("Unable to store paint asset file", t);
    }
    if (!ok) {
      FileUtils.delete(file, false);
      return null;
    }
    return name;
  }

  public static void delete (String name) {
    File file = getFile(name);
    if (file != null) {
      synchronized (cache) {
        cache.remove(name);
      }
      FileUtils.delete(file, false);
    }
  }

  /**
   * Returns the decoded asset, loading it synchronously when needed.
   * Returns null when the asset is missing or cannot be decoded.
   */
  @Nullable
  public static Bitmap obtain (String name) {
    Bitmap bitmap;
    synchronized (cache) {
      bitmap = cache.get(name);
    }
    if (bitmap != null && !bitmap.isRecycled()) {
      return bitmap;
    }
    File file = getFile(name);
    if (file == null || !file.exists()) {
      return null;
    }
    try {
      BitmapFactory.Options opts = new BitmapFactory.Options();
      opts.inJustDecodeBounds = true;
      BitmapFactory.decodeFile(file.getPath(), opts);
      int sample = 1;
      while (Math.max(opts.outWidth, opts.outHeight) / (sample * 2) >= MAX_ASSET_SIZE) {
        sample *= 2;
      }
      opts = new BitmapFactory.Options();
      opts.inSampleSize = sample;
      opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
      bitmap = BitmapFactory.decodeFile(file.getPath(), opts);
    } catch (Throwable t) {
      Log.e("Unable to decode paint asset", t);
      bitmap = null;
    }
    if (bitmap != null) {
      synchronized (cache) {
        cache.put(name, bitmap);
      }
    }
    return bitmap;
  }
}
