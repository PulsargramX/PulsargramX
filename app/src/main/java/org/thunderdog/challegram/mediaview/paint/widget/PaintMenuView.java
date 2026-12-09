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
package org.thunderdog.challegram.mediaview.paint.widget;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.Views;

/**
 * Small anchored card with labeled rows, used for shapes and fonts.
 */
public class PaintMenuView extends LinearLayout {
  public interface OnItemClickListener {
    void onItemClick (PaintMenuView menu, int id);
  }

  private @Nullable OnItemClickListener listener;

  public PaintMenuView (Context context) {
    super(context);
    setOrientation(VERTICAL);
    setPadding(0, Screen.dp(6f), 0, Screen.dp(6f));
    GradientDrawable background = new GradientDrawable();
    background.setColor(0xf2232326);
    background.setCornerRadius(Screen.dp(14f));
    setBackground(background);
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
      // Keeps row ripples inside the rounded card.
      setClipToOutline(true);
    }
    setClickable(true);
    setMinimumWidth(Screen.dp(196f));
  }

  public void setOnItemClickListener (@Nullable OnItemClickListener listener) {
    this.listener = listener;
  }

  public void clear () {
    removeAllViews();
  }

  private LinearLayout newRow (int id, boolean checked) {
    LinearLayout row = new LinearLayout(getContext()) {
      @Override
      public void onInitializeAccessibilityNodeInfo (AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (checked) {
          info.setCheckable(true);
          info.setChecked(true);
        }
      }
    };
    row.setOrientation(HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(Screen.dp(12f), 0, Screen.dp(12f), 0);
    row.setMinimumHeight(Screen.dp(44f));
    PaintRipple.setRect(row, 0f);
    Views.setClickable(row);
    row.setOnClickListener(v -> {
      if (listener != null) {
        listener.onItemClick(this, id);
      }
    });
    addView(row, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(44f)));
    return row;
  }

  private TextView newLabel (CharSequence text, @Nullable Typeface typeface) {
    TextView label = new TextView(getContext());
    label.setText(text);
    label.setTextColor(0xffffffff);
    label.setTextSize(15f);
    label.setSingleLine();
    label.setIncludeFontPadding(false);
    label.setEllipsize(TextUtils.TruncateAt.END);
    label.setGravity(Gravity.CENTER_VERTICAL | (Lang.rtl() ? Gravity.RIGHT : Gravity.LEFT));
    if (typeface != null) {
      label.setTypeface(typeface);
    }
    return label;
  }

  private void addCheck (LinearLayout row, boolean checked) {
    ImageView check = new ImageView(getContext());
    check.setScaleType(ImageView.ScaleType.CENTER);
    check.setImageResource(R.drawable.baseline_check_24);
    check.setColorFilter(0xff59b0ff);
    check.setVisibility(checked ? View.VISIBLE : View.INVISIBLE);
    check.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    row.addView(check, new LayoutParams(Screen.dp(24f), Screen.dp(24f)));
  }

  /** Adds a row with a drawn glyph. Configure the returned glyph, for example with {@link PaintToolButton#setShape}. */
  public PaintToolButton addItem (int id, CharSequence label, boolean checked) {
    LinearLayout row = newRow(id, checked);
    PaintToolButton glyph = new PaintToolButton(getContext());
    glyph.setClickable(false);
    glyph.setFocusable(false);
    glyph.setBackground(null);
    glyph.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    row.addView(glyph, new LayoutParams(Screen.dp(28f), Screen.dp(28f)));
    TextView text = newLabel(label, null);
    LayoutParams params = new LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
    params.leftMargin = params.rightMargin = Screen.dp(12f);
    row.addView(text, params);
    addCheck(row, checked);
    return glyph;
  }

  /** Adds a text-only row, optionally shown in {@code typeface}. */
  public void addTextItem (int id, CharSequence label, @Nullable Typeface typeface, boolean checked) {
    LinearLayout row = newRow(id, checked);
    TextView text = newLabel(label, typeface);
    LayoutParams params = new LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
    params.rightMargin = params.leftMargin = Screen.dp(4f);
    row.addView(text, params);
    addCheck(row, checked);
  }

  public void addSeparator () {
    View separator = new View(getContext());
    separator.setBackgroundColor(0x1fffffff);
    LayoutParams params = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Screen.dp(.5f)));
    params.topMargin = params.bottomMargin = Screen.dp(4f);
    addView(separator, params);
  }
}
