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
 *
 * File created on 08/12/2016
 */
package org.thunderdog.challegram.filegen;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;

import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.BuildConfig;
import org.thunderdog.challegram.Log;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.config.Config;
import org.thunderdog.challegram.loader.ImageGalleryFile;
import org.thunderdog.challegram.loader.ImageReader;
import org.thunderdog.challegram.mediaview.crop.CropState;
import org.thunderdog.challegram.mediaview.crop.CropStateParser;
import org.thunderdog.challegram.mediaview.data.FiltersState;
import org.thunderdog.challegram.mediaview.paint.PaintState;

import java.io.InputStream;

import me.vkryl.core.MathUtils;
import me.vkryl.core.StringUtils;

public class PhotoGenerationInfo extends GenerationInfo {
  public static final int SIZE_LIMIT = 1280;

  private int rotation; // 0, 90, 180 or 270
  private boolean isFiltered;
  private CropState cropState;
  private PaintState paintState;
  private int resolutionLimit;
  private boolean allowTransparency;
  private boolean paintStateMissing;
  private final boolean animated;

  private int layerEnd = Integer.MAX_VALUE;
  private @Nullable Matrix paintMatrix;
  private int paintX, paintY, paintWidth, paintHeight;

  public PhotoGenerationInfo (long generationId, String originalPath, String destinationPath, String conversion) {
    super(generationId, originalPath, destinationPath, conversion, false);
    this.animated = conversion.startsWith(GenerationInfo.TYPE_ANIMATED_PHOTO);
    parseConversion(conversion.substring(animated ? GenerationInfo.TYPE_ANIMATED_PHOTO.length() : GenerationInfo.TYPE_PHOTO.length()));
  }

  /** Limits {@link #process} to the layers below {@code layerEnd}; the rest are drawn with {@link #drawLayers}. */
  public void setLayerLimit (int layerEnd) {
    this.layerEnd = layerEnd;
  }

  /**
   * Draws layers onto a bitmap returned by {@link #process}, in its coordinates.
   *
   * @throws PaintState.RenderException when a layer cannot be rendered
   */
  public void drawLayers (Canvas c, int layerStart, int layerEnd) {
    if (paintState == null || paintMatrix == null) {
      throw new PaintState.RenderException("Layers are not positioned");
    }
    int saveCount = c.save();
    c.concat(paintMatrix);
    paintState.drawLayers(c, paintX, paintY, paintWidth, paintHeight, layerStart, layerEnd, true);
    c.restoreToCount(saveCount);
  }

  public boolean isEdited () {
    return isFiltered || (paintState != null && !paintState.isEmpty()) || (cropState != null && !cropState.isEmpty());
  }

  private void parseConversion (String conversion) {
    String[] args = conversion.split(",", -1);
    rotation = StringUtils.parseInt(args[0]);
    if (args.length > 1) {
      isFiltered = !args[1].isEmpty();
    }
    if (args.length > 2) {
      cropState = CropStateParser.parse(args[2]);
    }
    if (args.length > 3) {
      for (int i = 3; i < args.length; i++) {
        String arg = args[i];
        int j = arg.indexOf(':');
        String type = j == -1 ? arg : arg.substring(0, j);
        String data = j != -1 && arg.length() > 1 ? arg.substring(j + 1) : null;
        switch (type) {
          case "p": {
            paintState = PaintState.parse(data);
            // Never fall back to the unedited image: drawings may hide private content.
            paintStateMissing = !StringUtils.isEmpty(data) && paintState == null;
            if (paintState != null) {
              // The parsed state can be the one shown on screen, where animated layers change frames.
              paintState = new PaintState(paintState);
            }
            break;
          }
          case "l": {
            resolutionLimit = StringUtils.parseInt(data);
            break;
          }
          case "t": {
            allowTransparency = true;
            break;
          }
        }
      }
    }
  }

  public int getResolutionLimit () {
    return resolutionLimit;
  }

  public boolean getAllowTransparency () {
    return allowTransparency;
  }

  public boolean isFiltered () {
    return isFiltered;
  }

  public CropState getCropState () {
    return cropState != null && !cropState.isEmpty() ? cropState : null;
  }

  public PaintState getPaintState () {
    return paintState != null && !paintState.isEmpty() ? paintState : null;
  }

  /** True when the conversion references drawings or layers that can no longer be read. */
  public boolean isPaintStateMissing () {
    return paintStateMissing;
  }

  public boolean needSpecialProcessing (boolean needRotate) {
    if (cropState != null && cropState.getFlags() != 0) {
      return true;
    }
    if (paintState != null && !paintState.isEmpty()) {
      return true;
    }
    if (cropState != null) {
      int rotation = (needRotate ? this.rotation : 0) + cropState.getRotateBy();
      return rotation != 0 || cropState.getDegreesAroundCenter() != 0 || regionDecoderState == REGION_ERROR;
    } else {
      return needRotate && rotation != 0;
    }
  }

  private static final int REGION_OK = 1;
  private static final int REGION_ERROR = 2;

  private int regionDecoderState;
  private double left, top, right, bottom;
  private int originalWidth, originalHeight;
  private Rect regionRect;

  public Bitmap readImage (InputStream is, BitmapFactory.Options opts, String filePath) throws Throwable {
    originalWidth = opts.outWidth;
    originalHeight = opts.outHeight;

    if (cropState != null && !cropState.isRegionEmpty()) {
      // TODO move this part of code to somewhere common & reuse in ImageReceiver & CropState
      // First, normalize region area
      left = cropState.getLeft();
      right = cropState.getRight();
      top = cropState.getTop();
      bottom = cropState.getBottom();

      int rotateArea = -MathUtils.modulo(rotation + cropState.getRotateBy(), 360);
      while (rotateArea != 0) {
        if (left != 0.0 || top != 0.0 || right != 1.0 || bottom != 1.0) {
          double prevLeft = left;
          double prevTop = top;
          double prevRight = right;
          double prevBottom = bottom;

          if (rotateArea < 0) {
            bottom = 1.0 - prevLeft;
            right = prevBottom;
            top = 1.0 - prevRight;
            left = prevTop;
            rotateArea += 90;
          } else {
            bottom = prevRight;
            left = 1.0 - prevBottom;
            top = prevLeft;
            right = 1.0 - prevTop;
            rotateArea -= 90;
          }
        } else {
          rotateArea += 90 * -Math.signum(rotateArea);
        }
      }

      Bitmap bitmapRegion = null;
      Rect regionRect = null;
      if (Config.CROP_USE_REGION_READER && opts.inSampleSize > 1 && cropState.getDegreesAroundCenter() == 0) { // TODO BitmapRegionDecoder support for getDegreesAroundCenter() != 0
        BitmapRegionDecoder decoder = null;
        try {
          regionRect = new Rect();

          regionRect.left = (int) Math.ceil(left * (double) originalWidth);
          regionRect.right = (int) Math.floor(right * (double) originalWidth);
          regionRect.top = (int) Math.ceil(top * (double) originalHeight);
          regionRect.bottom = (int) Math.floor(bottom * (double) originalHeight);

          BitmapFactory.Options regionOptions = new BitmapFactory.Options();
          regionOptions.inSampleSize = ImageReader.calculateInSampleSize(regionRect.width(), regionRect.height(), PhotoGenerationInfo.SIZE_LIMIT, PhotoGenerationInfo.SIZE_LIMIT);

          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            decoder = BitmapRegionDecoder.newInstance(is);
          } else {
            decoder = BitmapRegionDecoder.newInstance(is, false);
          }
          if (decoder != null) {
            bitmapRegion = decoder.decodeRegion(regionRect, regionOptions);
          } else {
            Log.i("BitmapRegionDecoder.newInstance returned null");
          }
        } catch (Throwable t) {
          Log.i("BitmapRegionDecoder failed", t);
        }
        if (decoder != null) {
          try {
            decoder.recycle();
          } catch (Throwable ignored) { }
        }
      }
      regionDecoderState = bitmapRegion != null ? REGION_OK : REGION_ERROR;
      if (bitmapRegion != null) {
        this.regionRect = regionRect;
        return bitmapRegion;
      }
    }
    if (regionDecoderState == REGION_ERROR) {
      try (InputStream newIs = U.openInputStream(filePath)) {
        Bitmap result = null;
        try {
          result = BitmapFactory.decodeStream(newIs, null, opts);
        } catch (Throwable t) {
          Log.w("Cannot read bitmap", t);
        }
        return result;
      }
    } else {
      return BitmapFactory.decodeStream(is, null, opts);
    }
  }

  private void drawPaintState (Canvas c, @Nullable Matrix canvasMatrix, Bitmap source, boolean mirrorHorizontally, boolean mirrorVertically) {
    if (paintState != null) {
      paintMatrix = canvasMatrix != null ? new Matrix(canvasMatrix) : new Matrix();
      final int bitmapWidth = source.getWidth();
      final int bitmapHeight = source.getHeight();
      // The source bitmap is drawn at (0, 0); with region decoding it is only a part of the image.
      PaintState.Source paintSource = new PaintState.Source(source, 0, 0, bitmapWidth, bitmapHeight, mirrorHorizontally, mirrorVertically);
      if (regionDecoderState == REGION_OK) {
        float scaleX = (float) bitmapWidth / (float) regionRect.width();
        float scaleY = (float) bitmapHeight / (float) regionRect.height();
        int baseWidth = (int) ((float) originalWidth * scaleX);
        int baseHeight = (int) ((float) originalHeight * scaleY);

        int left = (int) ((float) regionRect.left * scaleX);
        int top = (int) ((float) regionRect.top * scaleY);

        setPaintBounds(-left, -top, baseWidth, baseHeight);
      } else {
        setPaintBounds(0, 0, bitmapWidth, bitmapHeight);
      }
      paintState.draw(c, paintX, paintY, paintWidth, paintHeight, paintSource, true, layerEnd);
    }
  }

  private void setPaintBounds (int x, int y, int width, int height) {
    this.paintX = x;
    this.paintY = y;
    this.paintWidth = width;
    this.paintHeight = height;
  }

  public Bitmap process (Bitmap source, boolean needRotate) {
    Matrix matrix = new Matrix();
    boolean matrixEmpty = true;

    int bitmapLeft = 0;
    int bitmapTop = 0;
    int bitmapRight = source.getWidth();
    int bitmapBottom = source.getHeight();
    int rotation = needRotate ? this.rotation : 0;
    boolean drawingComplete = false;
    boolean needMirrorHorizontal = false;
    boolean needMirrorVertical = false;

    if (cropState != null && !cropState.isEmpty()) {
      needMirrorHorizontal = cropState.needMirrorHorizontally();
      needMirrorVertical = cropState.needMirrorVertically();
      rotation = MathUtils.modulo(rotation + cropState.getRotateBy(), 360);
      if (regionDecoderState == REGION_ERROR) {
        Log.i("Region reader failed, cropping in-memory");
        int sourceWidth, sourceHeight;

        sourceWidth = source.getWidth();
        sourceHeight = source.getHeight();

        bitmapLeft = (int) Math.ceil(left * (double) sourceWidth);
        bitmapRight = (int) Math.floor(right * (double) sourceWidth);
        bitmapTop = (int) Math.ceil(top * (double) sourceHeight);
        bitmapBottom = (int) Math.floor(bottom * (double) sourceHeight);
      }

      final float preRotate = cropState.getDegreesAroundCenter();
      if (preRotate != 0f || (rotation != 0 && (needMirrorHorizontal || needMirrorVertical))) {
        float w = source.getWidth();
        float h = source.getHeight();

        double rad = Math.toRadians(preRotate);
        float sin = (float) Math.abs(Math.sin(rad));
        float cos = (float) Math.abs(Math.cos(rad));

        // W = w·|cos φ| + h·|sin φ|
        // H = w·|sin φ| + h·|cos φ|

        float W = w * cos + h * sin;
        float H = w * sin + h * cos;
        final float scale = Math.max(W / w, H / h);

        Bitmap rotated = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(rotated);
        Matrix canvasMatrix = new Matrix();
        if (preRotate != 0f) {
          c.rotate(preRotate, w / 2, h / 2);
          canvasMatrix.preRotate(preRotate, w / 2, h / 2);
        }
        if (scale != 1f) {
          c.scale(scale, scale, w / 2, h / 2);
          canvasMatrix.preScale(scale, scale, w / 2, h / 2);
        }
        final boolean sourceMirrorHorizontal = needMirrorHorizontal;
        final boolean sourceMirrorVertical = needMirrorVertical;
        if (needMirrorHorizontal || needMirrorVertical) {
          c.save();
          c.scale(needMirrorHorizontal ? -1 : 1, needMirrorVertical ? -1 : 1, w / 2f, h / 2f);
        }
        c.drawBitmap(source, 0, 0, null);
        if (needMirrorHorizontal || needMirrorVertical) {
          c.restore();
          needMirrorHorizontal = false;
          needMirrorVertical = false;
        }
        if (paintState != null) {
          drawPaintState(c, canvasMatrix, source, sourceMirrorHorizontal, sourceMirrorVertical);
          drawingComplete = true;
        }
        source.recycle();
        source = rotated;
      }
    }

    if (rotation != 0) {
      matrixEmpty = false;
      matrix.setRotate(rotation);
    }

    if (matrixEmpty) {
      matrix = null;
    }

    if (paintState != null && !paintState.isEmpty() && !drawingComplete) {
      Bitmap altered = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
      Canvas c = new Canvas(altered);
      final boolean sourceMirrorHorizontal = needMirrorHorizontal;
      final boolean sourceMirrorVertical = needMirrorVertical;
      if (needMirrorHorizontal || needMirrorVertical) {
        c.save();
        c.scale(needMirrorHorizontal ? -1 : 1, needMirrorVertical ? -1 : 1, source.getWidth() / 2f, source.getHeight() / 2f);
      }
      c.drawBitmap(source, 0, 0, null);
      if (needMirrorHorizontal || needMirrorVertical) {
        c.restore();
        needMirrorHorizontal = false;
        needMirrorVertical = false;
      }
      drawPaintState(c, null, source, sourceMirrorHorizontal, sourceMirrorVertical);
      source.recycle();
      source = altered;
      U.recycle(c);
    }

    if (needMirrorHorizontal || needMirrorVertical) {
      Matrix flipMatrix = new Matrix();
      flipMatrix.preScale(needMirrorHorizontal ? -1.0f : 1.0f, needMirrorVertical ? -1.0f : 1.0f);

      Bitmap flipped = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), flipMatrix, false);
      source.recycle();
      source = flipped;
    }

    final int width = bitmapRight - bitmapLeft;
    final int height = bitmapBottom - bitmapTop;
    if (paintMatrix != null) {
      // Same mapping as Bitmap.createBitmap below.
      paintMatrix.postTranslate(-bitmapLeft, -bitmapTop);
      if (matrix != null && !matrix.isIdentity()) {
        RectF bounds = new RectF(0, 0, width, height);
        matrix.mapRect(bounds);
        paintMatrix.postConcat(matrix);
        paintMatrix.postTranslate(-bounds.left, -bounds.top);
      }
    }
    return Bitmap.createBitmap(source, bitmapLeft, bitmapTop, width, height, matrix, false);
  }

  public static TdApi.InputFileGenerated newFile (String path, int rotation) {
    /*String visualPath = path;
    if (!Strings.isEmpty(path)) {
      String extension = U.getExtension(path);
      String mimeType = TGMimeType.mimeTypeForExtension(extension);
      if (Strings.isEmpty(mimeType) || !mimeType.startsWith("image/")) {
        visualPath = path + ".jpg";
      }
    }*/
    return new TdApi.InputFileGenerated(path, makeConversion(rotation, lastModified(path), null), 0);
  }

  public static String makeConversion (int rotation, long lastModified, boolean transparent, int resolutionLimit) {
    String parameters = null;
    if (transparent || resolutionLimit != 0) {
      StringBuilder b = new StringBuilder();
      if (transparent){
        b.append("t");
      }
      if (resolutionLimit != 0) {
        if (b.length() > 0)
          b.append(",");
        b.append("l:");
        b.append(resolutionLimit);
      }
      parameters = b.toString();
    }
    return makeConversion(rotation, lastModified, parameters);
  }

  public static TdApi.InputFileGenerated newFile (String path, int rotation, long lastModified, boolean transparent, int resolutionLimit) {
    return new TdApi.InputFileGenerated(path, makeConversion(rotation, lastModified, transparent, resolutionLimit), 0);
  }

  public static TdApi.InputFileGenerated newFile (ImageGalleryFile file) {
    String path = file.getTargetPath();
    return new TdApi.InputFileGenerated(path, makeConversion(file, lastModified(path)), 0);
  }

  /**
   * Appended to the photo path of animated photos. TDLib derives the file name, and so the MIME
   * type of the sent file, from the original path; without it the video is sent as a document.
   */
  private static final String ANIMATION_PATH_SUFFIX = ".mp4";

  /** The edited photo as a silent looping video. Use only when its paint state has animated layers. */
  public static TdApi.InputFileGenerated newAnimationFile (ImageGalleryFile file) {
    String path = file.getTargetPath();
    String conversion = makeConversion(file, lastModified(path));
    return new TdApi.InputFileGenerated(path + ANIMATION_PATH_SUFFIX, TYPE_ANIMATED_PHOTO + conversion.substring(TYPE_PHOTO.length()), 0);
  }

  /** Photo path of an animated photo from the original path of its generated file. */
  public static String toPhotoPath (String animationPath) {
    return animationPath.endsWith(ANIMATION_PATH_SUFFIX) ? animationPath.substring(0, animationPath.length() - ANIMATION_PATH_SUFFIX.length()) : animationPath;
  }

  /** Converts an animated photo conversion into the conversion of its still version. */
  public static String toStillConversion (String conversion) {
    return conversion.startsWith(TYPE_ANIMATED_PHOTO) ? TYPE_PHOTO + conversion.substring(TYPE_ANIMATED_PHOTO.length()) : conversion;
  }

  private static String makeConversion (int rotation, long lastModifiedTime, String parameters) {
    StringBuilder b = new StringBuilder(TYPE_PHOTO).append(rotation);
    if (lastModifiedTime != 0 || !StringUtils.isEmpty(parameters)) {
      b.append(",,,").append(lastModifiedTime);
      if (!StringUtils.isNumeric(parameters)) {
        b.append(",").append(parameters);
      }
    }
    return b.toString();
  }

  public static boolean isEmpty (ImageGalleryFile file) {
    return file != null && (file.getFiltersState() == null || file.getFiltersState().isEmpty()) && (file.getCropState() == null || file.getCropState().isEmpty()) && (file.getPaintState() == null || file.getPaintState().isEmpty());
  }

  public static String editResolutionLimit (String conversion, int limit) {
    PhotoGenerationInfo info = new PhotoGenerationInfo(-1, null, null, conversion);
    if (!info.isEdited() && limit == TdlibFileGenerationManager.SMALL_THUMB_RESOLUTION) {
      return ThumbGenerationInfo.makeConversion(ThumbGenerationInfo.TYPE_PHOTO, null, TdlibFileGenerationManager.SMALL_THUMB_RESOLUTION);
    }
    int remaining = 2;
    int fromIndex = 0;
    while ((fromIndex = conversion.indexOf(',', fromIndex)) != -1 && remaining > 0) {
      fromIndex++;
      remaining--;
    }
    StringBuilder b = new StringBuilder(conversion);
    for (int i = 0; i < remaining; i++) {
      b.append(',');
    }
    b.append(",l:").append(limit);
    return b.toString();
  }

  private static String makeConversion (ImageGalleryFile file, long lastModifiedTime) {
    StringBuilder b = new StringBuilder(TYPE_PHOTO);
    b.append(file.getRotation());

    FiltersState state = file.getFiltersState();
    b.append(',');
    if (state != null && !state.isEmpty()) {
      b.append(state.toString());
    }

    b.append(',');
    CropState cropState = file.getCropState();
    if (cropState != null && !cropState.isEmpty()) {
      b.append(CropStateParser.toParsableString(cropState));
    }

    PaintState paintState = file.getPaintState();
    if (paintState != null && !paintState.isEmpty()) {
      b.append(",p:");
      b.append(paintState.saveAndSerializeToString());
    }

    if (BuildConfig.DEBUG) {
      b.append(",").append(Math.round(Math.random() * Integer.MAX_VALUE));
    } else if (lastModifiedTime != 0) {
      b.append(",").append(lastModifiedTime);
    }

    return b.toString();
  }
}
