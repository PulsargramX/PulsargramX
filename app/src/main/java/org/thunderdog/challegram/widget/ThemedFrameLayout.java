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
package org.thunderdog.challegram.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.os.Build;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import org.thunderdog.challegram.theme.ThemeDelegate;
import org.thunderdog.challegram.theme.ThemeManager;

import me.vkryl.android.widget.FrameLayoutFix;

/**
 * Lays out and draws its children in a fixed theme, for example a dark panel over media.
 *
 * Children that read theme colors while drawing follow the theme. From Android 8, a child
 * invalidated on its own redraws through this view, so it is recorded in the same theme.
 */
public class ThemedFrameLayout extends FrameLayoutFix {
  private final @Nullable ThemeDelegate theme;

  public ThemedFrameLayout (@NonNull Context context, @Nullable ThemeDelegate theme) {
    super(context);
    this.theme = theme;
  }

  public @Nullable ThemeDelegate getTheme () {
    return theme;
  }

  /** Runs {@code act} in this view's theme, such as to create children with its colors. */
  public void runInTheme (@NonNull Runnable act) {
    ThemeDelegate previousTheme = ThemeManager.instance().beginScopedTheme(theme);
    try {
      act.run();
    } finally {
      ThemeManager.instance().endScopedTheme(previousTheme);
    }
  }

  @Override
  protected void onMeasure (int widthMeasureSpec, int heightMeasureSpec) {
    ThemeDelegate previousTheme = ThemeManager.instance().beginScopedTheme(theme);
    try {
      super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    } finally {
      ThemeManager.instance().endScopedTheme(previousTheme);
    }
  }

  @Override
  protected void onLayout (boolean changed, int left, int top, int right, int bottom) {
    ThemeDelegate previousTheme = ThemeManager.instance().beginScopedTheme(theme);
    try {
      super.onLayout(changed, left, top, right, bottom);
    } finally {
      ThemeManager.instance().endScopedTheme(previousTheme);
    }
  }

  @Override
  public void draw (Canvas canvas) {
    ThemeDelegate previousTheme = ThemeManager.instance().beginScopedTheme(theme);
    try {
      super.draw(canvas);
    } finally {
      ThemeManager.instance().endScopedTheme(previousTheme);
    }
  }

  @Override
  protected void dispatchDraw (Canvas canvas) {
    ThemeDelegate previousTheme = ThemeManager.instance().beginScopedTheme(theme);
    try {
      super.dispatchDraw(canvas);
    } finally {
      ThemeManager.instance().endScopedTheme(previousTheme);
    }
  }

  @RequiresApi(Build.VERSION_CODES.O)
  @Override
  public void onDescendantInvalidated (@NonNull View child, @NonNull View target) {
    super.onDescendantInvalidated(child, target);
    // Re-record this view, so the invalidated child is drawn from dispatchDraw in this theme.
    invalidate();
  }
}
