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

import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.View;

/**
 * Pressed feedback for the paint editor's dark controls, bounded to the control's shape.
 */
public final class PaintRipple {
  private static final int COLOR = 0x33ffffff;

  private PaintRipple () { }

  /** Circle centered in the view. */
  public static void setOval (View view) {
    view.setBackground(create(GradientDrawable.OVAL, 0f));
  }

  /** Rectangle with {@code radius} corners; zero gives square corners. */
  public static void setRect (View view, float radius) {
    view.setBackground(create(GradientDrawable.RECTANGLE, radius));
  }

  /** Rounded rectangle ripple over {@code content}, for example an outlined pill. */
  public static void setRect (View view, float radius, Drawable content) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      GradientDrawable mask = new GradientDrawable();
      mask.setColor(0xffffffff);
      mask.setCornerRadius(radius);
      view.setBackground(new RippleDrawable(ColorStateList.valueOf(COLOR), content, mask));
    } else {
      view.setBackground(content);
    }
  }

  private static Drawable create (int shape, float radius) {
    GradientDrawable mask = new GradientDrawable();
    mask.setShape(shape);
    mask.setColor(0xffffffff);
    if (shape == GradientDrawable.RECTANGLE && radius > 0f) {
      mask.setCornerRadius(radius);
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      return new RippleDrawable(ColorStateList.valueOf(COLOR), null, mask);
    }
    GradientDrawable pressed = new GradientDrawable();
    pressed.setShape(shape);
    pressed.setColor(COLOR);
    if (shape == GradientDrawable.RECTANGLE && radius > 0f) {
      pressed.setCornerRadius(radius);
    }
    StateListDrawable states = new StateListDrawable();
    states.addState(new int[] {android.R.attr.state_pressed}, pressed);
    states.addState(new int[0], new ColorDrawable(0));
    return states;
  }
}
