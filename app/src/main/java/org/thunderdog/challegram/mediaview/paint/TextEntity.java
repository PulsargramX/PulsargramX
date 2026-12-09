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
import android.graphics.Color;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.ReplacementSpan;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.thunderdog.challegram.R;
import org.thunderdog.challegram.tool.Fonts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import me.vkryl.core.StringUtils;
import me.vkryl.core.util.Blob;

/**
 * Multiline text layer. Layout depends only on stored values and the image size,
 * so the editor preview and generated files use the same line breaks and metrics.
 */
public final class TextEntity extends PaintEntity {
  public static final int STYLE_PLAIN = 0;
  public static final int STYLE_FILLED = 1;
  public static final int STYLE_TRANSLUCENT = 2;
  public static final int STYLE_OUTLINE = 3;
  public static final int STYLE_COUNT = 4;

  public static final int ALIGN_START = 0;
  public static final int ALIGN_CENTER = 1;
  public static final int ALIGN_END = 2;
  public static final int ALIGN_COUNT = 3;

  public static final int FONT_SANS = 0;
  public static final int FONT_SERIF = 1;
  public static final int FONT_MONO = 2;
  public static final int FONT_ITALIC = 3;
  public static final int FONT_CONDENSED = 4;
  public static final int FONT_COUNT = 5;

  public static final float DEFAULT_FONT_SIZE = .06f;
  public static final float DEFAULT_MAX_WIDTH = .8f;

  public String text;
  public int font;
  public int align;
  public int style;
  public int color;
  public float fontSize;
  public float maxWidth;
  private List<CustomEmoji> customEmoji = Collections.emptyList();

  /** Custom emoji drawn over {@code length} characters of the text, usually its base emoji. */
  public static final class CustomEmoji {
    public final int offset, length;
    public final long customEmojiId;
    public final MediaEntity image;

    public CustomEmoji (int offset, int length, long customEmojiId, MediaEntity image) {
      this.offset = offset;
      this.length = length;
      this.customEmojiId = customEmojiId;
      this.image = image;
    }

    CustomEmoji copy () {
      return new CustomEmoji(offset, length, customEmojiId, (MediaEntity) image.copy());
    }

    boolean compare (CustomEmoji b) {
      return b.offset == offset && b.length == length && b.customEmojiId == customEmojiId && b.image.compareContent(image);
    }
  }

  public List<CustomEmoji> getCustomEmoji () {
    return customEmoji;
  }

  /** Sets custom emoji; ranges outside the text or overlapping others are dropped. */
  public void setCustomEmoji (@Nullable List<CustomEmoji> list) {
    this.customEmoji = sanitize(text, list);
    invalidateLayout();
  }

  /** Ranges of custom emoji whose images are still loading. Shown as placeholders, never saved. */
  private List<int[]> pendingCustomEmoji = Collections.emptyList();

  public void setPendingCustomEmoji (@Nullable List<int[]> ranges) {
    List<int[]> valid = new ArrayList<>();
    if (ranges != null) {
      int length = text != null ? text.length() : 0;
      for (int[] range : ranges) {
        if (range[0] >= 0 && range[1] > 0 && range[0] + range[1] <= length) {
          valid.add(range);
        }
      }
    }
    if (valid.isEmpty() && pendingCustomEmoji.isEmpty()) {
      return;
    }
    this.pendingCustomEmoji = valid.isEmpty() ? Collections.emptyList() : valid;
    invalidateLayout();
  }

  public boolean hasPendingCustomEmoji () {
    return !pendingCustomEmoji.isEmpty();
  }

  private static List<CustomEmoji> sanitize (String text, @Nullable List<CustomEmoji> list) {
    if (list == null || list.isEmpty()) {
      return Collections.emptyList();
    }
    List<CustomEmoji> sorted = new ArrayList<>(list);
    Collections.sort(sorted, (a, b) -> Integer.compare(a.offset, b.offset));
    List<CustomEmoji> result = new ArrayList<>(sorted.size());
    int end = 0;
    for (CustomEmoji emoji : sorted) {
      if (emoji.offset >= end && emoji.length > 0 && emoji.offset + emoji.length <= text.length()) {
        result.add(emoji);
        end = emoji.offset + emoji.length;
      }
    }
    return result.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(result);
  }

  public boolean hasCustomEmoji () {
    return !customEmoji.isEmpty();
  }

  @Override
  public boolean isAnimated () {
    for (CustomEmoji emoji : customEmoji) {
      if (emoji.image.isAnimated()) {
        return true;
      }
    }
    return false;
  }

  @Override
  public void collectMedia (List<MediaEntity> out, boolean animatedOnly) {
    for (CustomEmoji emoji : customEmoji) {
      emoji.image.collectMedia(out, animatedOnly);
    }
  }

  public TextEntity (String text, int font, int align, int style, int color, float fontSize, float maxWidth) {
    this.text = text != null ? text : "";
    this.font = font;
    this.align = align;
    this.style = style;
    this.color = color;
    this.fontSize = fontSize;
    this.maxWidth = maxWidth;
  }

  @Override
  public int getType () {
    return TYPE_TEXT;
  }

  @Override
  public PaintEntity copy () {
    TextEntity copy = new TextEntity(text, font, align, style, color, fontSize, maxWidth);
    copy.customEmoji = copyCustomEmoji(customEmoji);
    copyTransformTo(copy);
    return copy;
  }

  public void setContent (TextEntity from) {
    this.text = from.text;
    this.font = from.font;
    this.align = from.align;
    this.style = from.style;
    this.color = from.color;
    this.fontSize = from.fontSize;
    this.maxWidth = from.maxWidth;
    this.customEmoji = copyCustomEmoji(from.customEmoji);
    invalidateLayout();
  }

  private static List<CustomEmoji> copyCustomEmoji (List<CustomEmoji> list) {
    if (list.isEmpty()) {
      return Collections.emptyList();
    }
    List<CustomEmoji> copy = new ArrayList<>(list.size());
    for (CustomEmoji emoji : list) {
      copy.add(emoji.copy());
    }
    return Collections.unmodifiableList(copy);
  }

  /** Draws a custom emoji image in place of its characters, sized like a character of the font. */
  private static final class CustomEmojiSpan extends ReplacementSpan {
    private final MediaEntity image;
    private final RectF rect = new RectF();

    CustomEmojiSpan (MediaEntity image) {
      this.image = image;
    }

    private static float getEmojiSize (Paint paint) {
      return paint.getTextSize() * 1.17f;
    }

    private float getEmojiWidth (Paint paint) {
      return getEmojiSize(paint) * Math.max(.2f, Math.min(5f, image.aspectRatio));
    }

    @Override
    public int getSize (@NonNull Paint paint, CharSequence text, int start, int end, @Nullable Paint.FontMetricsInt fm) {
      if (fm != null) {
        paint.getFontMetricsInt(fm);
      }
      return (int) Math.ceil(getEmojiWidth(paint));
    }

    @Override
    public void draw (@NonNull Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, @NonNull Paint paint) {
      if (paint.getStyle() != Paint.Style.FILL) {
        // Outline pass of the outlined style: the image is drawn once, by the fill pass.
        return;
      }
      float height = getEmojiSize(paint);
      float width = getEmojiWidth(paint);
      float cy = (top + bottom) / 2f;
      rect.set(x, cy - height / 2f, x + width, cy + height / 2f);
      image.drawImage(c, rect, false);
    }
  }

  /** Stands in for a custom emoji while its image loads: a softly pulsing square in the text color. */
  private static final class PendingEmojiSpan extends ReplacementSpan {
    private static final long PULSE_DURATION_MS = 1200L;
    private final RectF rect = new RectF();

    @Override
    public int getSize (@NonNull Paint paint, CharSequence text, int start, int end, @Nullable Paint.FontMetricsInt fm) {
      if (fm != null) {
        paint.getFontMetricsInt(fm);
      }
      return (int) Math.ceil(CustomEmojiSpan.getEmojiSize(paint));
    }

    @Override
    public void draw (@NonNull Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, @NonNull Paint paint) {
      if (paint.getStyle() != Paint.Style.FILL) {
        return;
      }
      float size = CustomEmojiSpan.getEmojiSize(paint);
      float inset = size * .08f;
      float cy = (top + bottom) / 2f;
      rect.set(x + inset, cy - size / 2f + inset, x + size - inset, cy + size / 2f - inset);
      float phase = (SystemClock.uptimeMillis() % PULSE_DURATION_MS) / (float) PULSE_DURATION_MS;
      float pulse = .5f - .5f * (float) Math.cos(phase * Math.PI * 2);
      int color = paint.getColor();
      int alpha = paint.getAlpha();
      paint.setAlpha((int) (alpha * (.12f + .18f * pulse)));
      float radius = size * .22f;
      c.drawRoundRect(rect, radius, radius, paint);
      paint.setColor(color);
    }
  }

  private CharSequence buildLayoutText (String text) {
    if (customEmoji.isEmpty() && pendingCustomEmoji.isEmpty()) {
      return text;
    }
    SpannableString spannable = new SpannableString(text);
    for (int[] range : pendingCustomEmoji) {
      if (range[0] + range[1] <= text.length()) {
        spannable.setSpan(new PendingEmojiSpan(), range[0], range[0] + range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      }
    }
    for (CustomEmoji emoji : customEmoji) {
      if (emoji.offset + emoji.length <= text.length()) {
        spannable.setSpan(new CustomEmojiSpan(emoji.image), emoji.offset, emoji.offset + emoji.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      }
    }
    return spannable;
  }

  public boolean isBlank () {
    return StringUtils.isEmptyOrBlank(text);
  }

  public static @StringRes int getFontName (int font) {
    switch (font) {
      case FONT_SERIF:
        return R.string.PaintFontSerif;
      case FONT_MONO:
        return R.string.PaintFontMono;
      case FONT_ITALIC:
        return R.string.PaintFontItalic;
      case FONT_CONDENSED:
        return R.string.PaintFontCondensed;
    }
    return R.string.PaintFontSans;
  }

  public static @StringRes int getStyleName (int style) {
    switch (style) {
      case STYLE_FILLED:
        return R.string.PaintTextStyleFilled;
      case STYLE_TRANSLUCENT:
        return R.string.PaintTextStyleTranslucent;
      case STYLE_OUTLINE:
        return R.string.PaintTextStyleOutline;
    }
    return R.string.PaintTextStylePlain;
  }

  public static @StringRes int getAlignName (int align) {
    switch (align) {
      case ALIGN_START:
        return R.string.PaintTextAlignStart;
      case ALIGN_END:
        return R.string.PaintTextAlignEnd;
    }
    return R.string.PaintTextAlignCenter;
  }

  public static Typeface getTypeface (int font) {
    switch (font) {
      case FONT_SERIF:
        return Typeface.create(Typeface.SERIF, Typeface.BOLD);
      case FONT_MONO:
        return Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
      case FONT_ITALIC:
        return Typeface.create(Fonts.getRobotoMedium(), Typeface.ITALIC);
      case FONT_CONDENSED:
        return Typeface.create("sans-serif-condensed", Typeface.BOLD);
    }
    return Fonts.getRobotoMedium();
  }

  private static boolean isLight (int color) {
    double r = Color.red(color) / 255.0, g = Color.green(color) / 255.0, b = Color.blue(color) / 255.0;
    return 0.2126 * r + 0.7152 * g + 0.0722 * b > .6;
  }

  public int getTextColor () {
    if (style == STYLE_FILLED) {
      return isLight(color) ? 0xff000000 : 0xffffffff;
    }
    return color;
  }

  public int getBackgroundColor () {
    switch (style) {
      case STYLE_FILLED:
        return color;
      case STYLE_TRANSLUCENT:
        return isLight(color) ? 0x73000000 : 0x8cffffff;
    }
    return 0;
  }

  public int getOutlineColor () {
    return isLight(color) ? 0xff000000 : 0xffffffff;
  }

  // Layout

  private TextPaint layoutPaint;
  private StaticLayout layout;
  private float layoutFontPx;
  private String layoutText;
  private List<CustomEmoji> layoutCustomEmoji;
  private List<int[]> layoutPendingCustomEmoji;
  private int layoutFont = -1, layoutAlign = -1;
  private float layoutMaxWidth;

  public void invalidateLayout () {
    synchronized (this) {
      layout = null;
    }
  }

  private float getFontPx (float base) {
    return Math.max(1f, fontSize * base);
  }

  private float getPaddingHorizontal (float fontPx) {
    return fontPx * .35f;
  }

  private float getPaddingVertical (float fontPx) {
    return fontPx * .12f;
  }

  @SuppressWarnings("deprecation")
  private StaticLayout obtainLayout (float base) {
    float fontPx = getFontPx(base);
    float maxWidthPx = Math.max(fontPx, maxWidth * base);
    String text = StringUtils.isEmpty(this.text) ? "" : this.text;
    if (layout != null && layoutFontPx == fontPx && layoutMaxWidth == maxWidthPx && layoutFont == font && layoutAlign == align && StringUtils.equalsOrBothEmpty(layoutText, text) && layoutCustomEmoji == customEmoji && layoutPendingCustomEmoji == pendingCustomEmoji) {
      return layout;
    }
    if (layoutPaint == null) {
      layoutPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    }
    layoutPaint.setTypeface(getTypeface(font));
    layoutPaint.setTextSize(fontPx);
    CharSequence layoutSource = buildLayoutText(text);
    float desired = 0f;
    int lineStart = 0;
    while (lineStart <= text.length()) {
      int lineEnd = text.indexOf('\n', lineStart);
      if (lineEnd == -1) {
        lineEnd = text.length();
      }
      desired = Math.max(desired, Layout.getDesiredWidth(layoutSource, lineStart, lineEnd, layoutPaint));
      lineStart = lineEnd + 1;
    }
    int width = (int) Math.ceil(Math.min(maxWidthPx, Math.max(desired, fontPx * .5f)));
    Layout.Alignment alignment;
    switch (align) {
      case ALIGN_START:
        alignment = Layout.Alignment.ALIGN_NORMAL;
        break;
      case ALIGN_END:
        alignment = Layout.Alignment.ALIGN_OPPOSITE;
        break;
      default:
        alignment = Layout.Alignment.ALIGN_CENTER;
        break;
    }
    layout = new StaticLayout(layoutSource, layoutPaint, Math.max(1, width), alignment, 1f, 0f, false);
    layoutCustomEmoji = customEmoji;
    layoutPendingCustomEmoji = pendingCustomEmoji;
    layoutFontPx = fontPx;
    layoutMaxWidth = maxWidthPx;
    layoutText = text;
    layoutFont = font;
    layoutAlign = align;
    return layout;
  }

  @Override
  public float getContentWidth (float base) {
    synchronized (this) {
      StaticLayout layout = obtainLayout(base);
      return layout.getWidth() + getPaddingHorizontal(layoutFontPx) * 2f;
    }
  }

  @Override
  public float getContentHeight (float base) {
    synchronized (this) {
      StaticLayout layout = obtainLayout(base);
      return layout.getHeight() + getPaddingVertical(layoutFontPx) * 2f;
    }
  }

  /**
   * Maps a point in content coordinates (centered at 0, 0) to a text offset.
   */
  public int getOffsetForPosition (float x, float y, float base) {
    synchronized (this) {
      StaticLayout layout = obtainLayout(base);
      float left = -layout.getWidth() / 2f, top = -layout.getHeight() / 2f;
      int line = layout.getLineForVertical((int) (y - top));
      return layout.getOffsetForHorizontal(line, x - left);
    }
  }

  /** Writes the caret rectangle in content coordinates for {@code offset}. */
  public boolean getCaretRect (int offset, float base, RectF out) {
    synchronized (this) {
      StaticLayout layout = obtainLayout(base);
      offset = Math.max(0, Math.min(offset, layout.getText().length()));
      int line = layout.getLineForOffset(offset);
      float left = -layout.getWidth() / 2f, top = -layout.getHeight() / 2f;
      float x = layout.getPrimaryHorizontal(offset);
      float caretWidth = Math.max(2f, layoutFontPx * .06f);
      out.set(left + x - caretWidth / 2f, top + layout.getLineTop(line), left + x + caretWidth / 2f, top + layout.getLineBottom(line));
      return true;
    }
  }

  /**
   * One outline per block of non-empty lines. Edges of neighboring lines that almost line up are
   * merged, so aligned edges stay straight and only real steps get rounded corners.
   */
  private static Path buildBackgroundPath (StaticLayout layout, float left, float top, float padH, float padV, float radius) {
    final int lineCount = layout.getLineCount();
    float[] lineLeft = new float[lineCount], lineRight = new float[lineCount];
    float[] lineTop = new float[lineCount], lineBottom = new float[lineCount];
    boolean[] empty = new boolean[lineCount];
    for (int i = 0; i < lineCount; i++) {
      float l = layout.getLineLeft(i), r = layout.getLineRight(i);
      empty[i] = r - l <= 0f;
      lineLeft[i] = left + l - padH;
      lineRight[i] = left + r + padH;
      lineTop[i] = top + layout.getLineTop(i) - (i == 0 ? padV : 0);
      lineBottom[i] = top + layout.getLineBottom(i) + (i == lineCount - 1 ? padV : 0);
    }
    float merge = radius * 1.5f;
    for (int i = 1; i < lineCount; i++) {
      if (empty[i] || empty[i - 1]) {
        continue;
      }
      boolean changed = false;
      if (Math.abs(lineLeft[i] - lineLeft[i - 1]) < merge) {
        lineLeft[i] = lineLeft[i - 1] = Math.min(lineLeft[i], lineLeft[i - 1]);
        changed = true;
      }
      if (Math.abs(lineRight[i] - lineRight[i - 1]) < merge) {
        lineRight[i] = lineRight[i - 1] = Math.max(lineRight[i], lineRight[i - 1]);
        changed = true;
      }
      if (changed) {
        // A merged edge may now line up with lines further above.
        for (int j = i; j >= 1 && !empty[j - 1] && !empty[j]; j--) {
          if (Math.abs(lineLeft[j] - lineLeft[j - 1]) < merge) {
            lineLeft[j] = lineLeft[j - 1] = Math.min(lineLeft[j], lineLeft[j - 1]);
          }
          if (Math.abs(lineRight[j] - lineRight[j - 1]) < merge) {
            lineRight[j] = lineRight[j - 1] = Math.max(lineRight[j], lineRight[j - 1]);
          }
        }
      }
    }
    Path path = new Path();
    int i = 0;
    while (i < lineCount) {
      if (empty[i]) {
        i++;
        continue;
      }
      int start = i;
      while (i + 1 < lineCount && !empty[i + 1]) {
        i++;
      }
      int end = i;
      // Right edge downwards, then the left edge back up, skipping points that add no corner.
      float[] points = new float[(end - start + 1) * 8];
      int count = 0;
      for (int k = start; k <= end; k++) {
        points[count++] = lineRight[k];
        points[count++] = lineTop[k];
        points[count++] = lineRight[k];
        points[count++] = lineBottom[k];
      }
      for (int k = end; k >= start; k--) {
        points[count++] = lineLeft[k];
        points[count++] = lineBottom[k];
        points[count++] = lineLeft[k];
        points[count++] = lineTop[k];
      }
      // Drop repeated points first, then points in the middle of a straight edge.
      int n = 0;
      for (int k = 0; k < count / 2; k++) {
        float x = points[k * 2], y = points[k * 2 + 1];
        if (n > 0 && points[(n - 1) * 2] == x && points[(n - 1) * 2 + 1] == y) {
          continue;
        }
        points[n * 2] = x;
        points[n * 2 + 1] = y;
        n++;
      }
      if (n > 1 && points[0] == points[(n - 1) * 2] && points[1] == points[(n - 1) * 2 + 1]) {
        n--;
      }
      boolean first = true;
      for (int k = 0; k < n; k++) {
        float x = points[k * 2], y = points[k * 2 + 1];
        int prev = (k + n - 1) % n, next = (k + 1) % n;
        float px = points[prev * 2], py = points[prev * 2 + 1];
        float nx = points[next * 2], ny = points[next * 2 + 1];
        if ((x == px && x == nx) || (y == py && y == ny)) {
          continue;
        }
        if (first) {
          path.moveTo(x, y);
          first = false;
        } else {
          path.lineTo(x, y);
        }
      }
      path.close();
      i++;
    }
    return path;
  }

  private static final ThreadLocal<Paint> backgroundPaint = new ThreadLocal<>();

  @Override
  protected void drawContent (Canvas c, float base, boolean strict) {
    synchronized (this) {
      StaticLayout layout = obtainLayout(base);
      float fontPx = layoutFontPx;
      float padH = getPaddingHorizontal(fontPx), padV = getPaddingVertical(fontPx);
      float left = -layout.getWidth() / 2f, top = -layout.getHeight() / 2f;
      int backgroundColor = getBackgroundColor();
      if (Color.alpha(backgroundColor) != 0 && layout.getText().length() > 0) {
        Paint paint = backgroundPaint.get();
        if (paint == null) {
          paint = new Paint(Paint.ANTI_ALIAS_FLAG);
          paint.setStyle(Paint.Style.FILL);
          backgroundPaint.set(paint);
        }
        paint.setColor(backgroundColor);
        float radius = fontPx * .3f;
        paint.setPathEffect(new CornerPathEffect(radius));
        c.drawPath(buildBackgroundPath(layout, left, top, padH, padV, radius), paint);
        paint.setPathEffect(null);
      }
      c.save();
      c.translate(left, top);
      TextPaint textPaint = layout.getPaint();
      if (style == STYLE_OUTLINE) {
        textPaint.setStyle(Paint.Style.STROKE);
        textPaint.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setStrokeWidth(fontPx * .16f);
        textPaint.setColor(getOutlineColor());
        layout.draw(c);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setStrokeWidth(0f);
      }
      textPaint.setColor(getTextColor());
      layout.draw(c);
      c.restore();
    }
  }

  @Override
  protected boolean compareContent (PaintEntity other) {
    TextEntity b = (TextEntity) other;
    if (!(StringUtils.equalsOrBothEmpty(b.text, text) && b.font == font && b.align == align &&
      b.style == style && b.color == color && b.fontSize == fontSize && b.maxWidth == maxWidth) ||
      b.customEmoji.size() != customEmoji.size()) {
      return false;
    }
    for (int i = 0; i < customEmoji.size(); i++) {
      if (!customEmoji.get(i).compare(b.customEmoji.get(i))) {
        return false;
      }
    }
    return true;
  }

  @Override
  protected void saveContent (Blob blob) {
    blob.writeString(text);
    blob.writeVarint(font);
    blob.writeVarint(align);
    blob.writeVarint(style);
    blob.writeInt(color);
    blob.writeFloat(fontSize);
    blob.writeFloat(maxWidth);
    blob.writeVarint(customEmoji.size());
    for (CustomEmoji emoji : customEmoji) {
      blob.writeVarint(emoji.offset);
      blob.writeVarint(emoji.length);
      blob.writeLong(emoji.customEmojiId);
      emoji.image.saveContent(blob);
    }
  }

  private static final int MAX_CUSTOM_EMOJI = 1000;

  static TextEntity restoreContent (Blob blob, boolean hasCustomEmoji) {
    String text = blob.readString();
    int font = blob.readVarint();
    int align = blob.readVarint();
    int style = blob.readVarint();
    int color = blob.readInt();
    float fontSize = blob.readFloat();
    float maxWidth = blob.readFloat();
    List<CustomEmoji> customEmoji = null;
    if (hasCustomEmoji) {
      int count = blob.readVarint();
      if (count < 0 || count > MAX_CUSTOM_EMOJI) {
        throw new IllegalArgumentException("Invalid custom emoji count");
      }
      customEmoji = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        int offset = blob.readVarint();
        int length = blob.readVarint();
        long customEmojiId = blob.readLong();
        MediaEntity image = MediaEntity.restoreContent(blob, true);
        customEmoji.add(new CustomEmoji(offset, length, customEmojiId, image));
      }
    }
    if (font < 0 || font >= FONT_COUNT || align < 0 || align >= ALIGN_COUNT || style < 0 || style >= STYLE_COUNT || !(fontSize > 0f) || !(maxWidth > 0f)) {
      throw new IllegalArgumentException("Invalid text layer");
    }
    TextEntity entity = new TextEntity(text, font, align, style, color, fontSize, maxWidth);
    if (customEmoji != null) {
      List<CustomEmoji> valid = sanitize(entity.text, customEmoji);
      if (valid.size() != customEmoji.size()) {
        throw new IllegalArgumentException("Invalid custom emoji range");
      }
      entity.customEmoji = valid;
    }
    return entity;
  }
}
