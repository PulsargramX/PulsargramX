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
package org.thunderdog.challegram.widget.emoji;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;

import androidx.annotation.StringRes;

import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.Views;

import me.vkryl.core.ColorUtils;
import me.vkryl.core.MathUtils;

/**
 * Search field revealed by pulling the emoji or sticker list down past its top,
 * the same way the hidden archive appears above the chat list.
 */
public class EmojiSearchBarView extends android.view.View {
  private static final float TEXT_SIZE = 15f;

  private final Drawable icon;
  private final RectF pillRect = new RectF();
  private @StringRes int hintRes;
  private String hint;
  private String ellipsizedHint;
  private int ellipsizedWidth = -1;
  private float revealFactor;

  public EmojiSearchBarView (Context context) {
    super(context);
    this.icon = Drawables.get(getResources(), R.drawable.baseline_search_24);
    Views.setClickable(this);
  }

  public static int getBarHeight () {
    return Screen.dp(48f);
  }

  private static int getPillHorizontalMargin () {
    return Screen.dp(8f);
  }

  private static int getPillTop () {
    return Screen.dp(8f);
  }

  private static int getPillBottom () {
    return Screen.dp(4f);
  }

  public void setHint (@StringRes int hintRes) {
    if (this.hintRes != hintRes) {
      this.hintRes = hintRes;
      updateHint();
    }
  }

  public void updateHint () {
    this.hint = hintRes != 0 ? Lang.getString(hintRes) : "";
    this.ellipsizedWidth = -1;
    setContentDescription(hint);
    invalidate();
  }

  /** Fades the field content in while the bar slides out from under the header. */
  public void setRevealFactor (float factor) {
    factor = MathUtils.clamp(factor);
    if (this.revealFactor != factor) {
      this.revealFactor = factor;
      invalidate();
    }
  }

  public static int getPillColor () {
    return ColorUtils.alphaColor(.07f, Theme.getColor(ColorId.text));
  }

  private static int getPressedPillColor () {
    return ColorUtils.alphaColor(.12f, Theme.getColor(ColorId.text));
  }

  @Override
  protected void drawableStateChanged () {
    super.drawableStateChanged();
    // The press highlight stays inside the pill, a ripple would paint the whole bar.
    invalidate();
  }

  @Override
  protected void onDraw (Canvas c) {
    final int width = getMeasuredWidth();
    final int height = getMeasuredHeight();
    if (width == 0 || height == 0) {
      return;
    }
    final float alpha = revealFactor;
    final int margin = getPillHorizontalMargin();
    pillRect.set(margin, getPillTop(), width - margin, height - getPillBottom());
    final float radius = pillRect.height() / 2f;
    c.drawRoundRect(pillRect, radius, radius, Paints.fillingPaint(ColorUtils.alphaColor(alpha, isPressed() ? getPressedPillColor() : getPillColor())));

    final boolean rtl = Lang.rtl();
    final int iconSize = Screen.dp(24f);
    final int iconPadding = Screen.dp(10f);
    final float iconCx = rtl ? pillRect.right - iconPadding - iconSize / 2f : pillRect.left + iconPadding + iconSize / 2f;
    final float cy = pillRect.centerY();
    Drawables.drawCentered(c, icon, iconCx, cy, Paints.getPorterDuffPaint(ColorUtils.alphaColor(alpha, Theme.getColor(ColorId.icon))));

    if (hint == null) {
      hint = hintRes != 0 ? Lang.getString(hintRes) : "";
    }
    final TextPaint paint = Paints.getRegularTextPaint(TEXT_SIZE, ColorUtils.alphaColor(alpha, Theme.getColor(ColorId.textLight)));
    final int textOffset = iconPadding + iconSize + Screen.dp(8f);
    final int availWidth = (int) (pillRect.width() - textOffset - iconPadding);
    if (availWidth <= 0) {
      return;
    }
    if (ellipsizedWidth != availWidth || ellipsizedHint == null) {
      ellipsizedWidth = availWidth;
      ellipsizedHint = TextUtils.ellipsize(hint, paint, availWidth, TextUtils.TruncateAt.END).toString();
    }
    final float textWidth = paint.measureText(ellipsizedHint);
    final float textX = rtl ? pillRect.right - textOffset - textWidth : pillRect.left + textOffset;
    final float textY = cy - (paint.descent() + paint.ascent()) / 2f;
    c.drawText(ellipsizedHint, textX, textY, paint);
  }
}
