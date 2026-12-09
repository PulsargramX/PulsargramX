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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.mediaview.paint.PaintBrush;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.Views;

import java.util.Locale;

/**
 * Color controls for the paint editor: preset swatches, a custom color built from hue, shade
 * and opacity, and an eyedropper that samples the photo.
 */
public class PaintColorPanel extends LinearLayout {
  public interface Listener {
    void onColorChanged (PaintColorPanel panel, int color, boolean isFinal);
    void onEyedropperRequested (PaintColorPanel panel);
  }

  private Listener listener;
  private int color = PaintBrush.COLOR_RED;
  private float hue, shade = .5f, opacity = 1f;

  private final LinearLayout swatchRow;
  private final GradientSlider hueSlider, shadeSlider, opacitySlider;

  public PaintColorPanel (Context context) {
    super(context);
    setOrientation(VERTICAL);
    int padding = Screen.dp(14f);
    setPadding(padding, Screen.dp(12f), padding, Screen.dp(6f));
    GradientDrawable background = new GradientDrawable();
    background.setColor(0xf2232326);
    background.setCornerRadius(Screen.dp(18f));
    setBackground(background);
    setClickable(true);

    swatchRow = new LinearLayout(context);
    swatchRow.setOrientation(HORIZONTAL);
    for (int swatchColor : PaintBrush.PALETTE) {
      SwatchView swatch = new SwatchView(context, swatchColor);
      swatch.setOnClickListener(v -> {
        setColorInternal(((SwatchView) v).swatchColor, true, true);
      });
      swatchRow.addView(swatch, new LayoutParams(0, Screen.dp(36f), 1f));
    }
    addView(swatchRow, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    hueSlider = new GradientSlider(context, GradientSlider.TYPE_HUE, Lang.getString(R.string.PaintColorHue));
    shadeSlider = new GradientSlider(context, GradientSlider.TYPE_SHADE, Lang.getString(R.string.PaintColorBrightness));
    opacitySlider = new GradientSlider(context, GradientSlider.TYPE_OPACITY, Lang.getString(R.string.PaintColorOpacity));
    for (GradientSlider slider : new GradientSlider[] {hueSlider, shadeSlider, opacitySlider}) {
      LayoutParams params = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(36f));
      params.topMargin = Screen.dp(4f);
      addView(slider, params);
    }

    TextView pickButton = new TextView(context);
    pickButton.setText(Lang.getString(R.string.PaintColorPick));
    pickButton.setTextColor(0xffffffff);
    pickButton.setTextSize(15f);
    pickButton.setGravity(Gravity.CENTER_VERTICAL | (Lang.rtl() ? Gravity.RIGHT : Gravity.LEFT));
    pickButton.setPadding(Screen.dp(4f), 0, Screen.dp(4f), 0);
    pickButton.setMinHeight(Screen.dp(44f));
    PaintRipple.setRect(pickButton, Screen.dp(10f));
    Views.setClickable(pickButton);
    pickButton.setOnClickListener(v -> {
      if (listener != null) {
        listener.onEyedropperRequested(this);
      }
    });
    LayoutParams params = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(44f));
    params.topMargin = Screen.dp(4f);
    addView(pickButton, params);
  }

  public void setListener (Listener listener) {
    this.listener = listener;
  }

  public void setColor (int color) {
    setColorInternal(color, false, false);
  }

  public int getColor () {
    return color;
  }

  private void setColorInternal (int color, boolean notify, boolean isFinal) {
    this.color = color;
    float[] hsv = new float[3];
    Color.colorToHSV(color, hsv);
    if (hsv[1] > .05f && hsv[2] > .05f) {
      hue = hsv[0];
    }
    if (hsv[2] < .999f) {
      shade = hsv[2] / 2f;
    } else {
      shade = .5f + (1f - hsv[1]) / 2f;
    }
    opacity = Color.alpha(color) / 255f;
    syncSliders();
    if (notify && listener != null) {
      listener.onColorChanged(this, color, isFinal);
    }
  }

  private void syncSliders () {
    hueSlider.setValue(hue / 360f);
    shadeSlider.setHue(hue);
    shadeSlider.setValue(shade);
    opacitySlider.setHue(hue);
    opacitySlider.setBaseColor(composeColor(1f));
    opacitySlider.setValue((opacity - .1f) / .9f);
    for (int i = 0; i < swatchRow.getChildCount(); i++) {
      SwatchView swatch = (SwatchView) swatchRow.getChildAt(i);
      swatch.setChecked((swatch.swatchColor | 0xff000000) == (color | 0xff000000));
    }
  }

  private int composeColor (float alpha) {
    int pure = Color.HSVToColor(new float[] {hue, 1f, 1f});
    int rgb;
    if (shade <= .5f) {
      rgb = blend(0xff000000, pure, shade * 2f);
    } else {
      rgb = blend(pure, 0xffffffff, (shade - .5f) * 2f);
    }
    return (Math.round(alpha * 255f) << 24) | (rgb & 0xffffff);
  }

  private static int blend (int from, int to, float factor) {
    factor = Math.max(0f, Math.min(1f, factor));
    int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * factor);
    int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * factor);
    int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * factor);
    return 0xff000000 | (r << 16) | (g << 8) | b;
  }

  private void onSliderChanged (GradientSlider slider, float value, boolean isFinal) {
    if (slider == hueSlider) {
      hue = value * 360f;
      if (shade > .9f || shade < .1f) {
        shade = .5f;
      }
    } else if (slider == shadeSlider) {
      shade = value;
    } else if (slider == opacitySlider) {
      opacity = .1f + value * .9f;
    }
    color = composeColor(opacity);
    syncSliders();
    if (listener != null) {
      listener.onColorChanged(this, color, isFinal);
    }
  }

  private static final class SwatchView extends View {
    final int swatchColor;
    private boolean checked;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    SwatchView (Context context, int color) {
      super(context);
      this.swatchColor = color;
      Views.setClickable(this);
      setContentDescription(String.format(Locale.US, "#%06X", color & 0xffffff));
    }

    void setChecked (boolean checked) {
      if (this.checked != checked) {
        this.checked = checked;
        invalidate();
      }
    }

    @Override
    public void onInitializeAccessibilityNodeInfo (AccessibilityNodeInfo info) {
      super.onInitializeAccessibilityNodeInfo(info);
      info.setCheckable(true);
      info.setChecked(checked);
    }

    @Override
    protected void onDraw (Canvas c) {
      float cx = getMeasuredWidth() / 2f, cy = getMeasuredHeight() / 2f;
      float radius = Math.min(Screen.dp(13f), Math.min(cx, cy) - Screen.dp(1f));
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(swatchColor);
      c.drawCircle(cx, cy, checked ? radius - Screen.dp(4f) : radius, paint);
      if (checked || swatchColor == 0xff000000) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Screen.dp(2f));
        paint.setColor(checked ? 0xffffffff : 0x66ffffff);
        c.drawCircle(cx, cy, radius - Screen.dp(1f), paint);
      }
    }
  }

  private final class GradientSlider extends View {
    static final int TYPE_HUE = 0;
    static final int TYPE_SHADE = 1;
    static final int TYPE_OPACITY = 2;

    private final int type;
    private float value;
    private float sliderHue;
    private int baseColor = 0xffff0000;
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint checkerPaint = new Paint();
    private final RectF bar = new RectF();
    private boolean dragging;

    GradientSlider (Context context, int type, String description) {
      super(context);
      this.type = type;
      setContentDescription(description);
      setFocusable(true);
      thumbPaint.setStyle(Paint.Style.STROKE);
      thumbPaint.setColor(0xffffffff);
      checkerPaint.setColor(0x33ffffff);
    }

    void setValue (float value) {
      value = Math.max(0f, Math.min(1f, value));
      if (this.value != value) {
        this.value = value;
        invalidate();
      }
    }

    void setHue (float hue) {
      if (this.sliderHue != hue) {
        this.sliderHue = hue;
        barPaint.setShader(null);
        invalidate();
      }
    }

    void setBaseColor (int color) {
      if (this.baseColor != color) {
        this.baseColor = color;
        barPaint.setShader(null);
        invalidate();
      }
    }

    @Override
    protected void onSizeChanged (int w, int h, int oldw, int oldh) {
      super.onSizeChanged(w, h, oldw, oldh);
      barPaint.setShader(null);
    }

    private void updateShader () {
      if (barPaint.getShader() != null) {
        return;
      }
      int[] colors;
      switch (type) {
        case TYPE_HUE:
          colors = new int[7];
          for (int i = 0; i < colors.length; i++) {
            colors[i] = Color.HSVToColor(new float[] {360f * i / (colors.length - 1), 1f, 1f});
          }
          break;
        case TYPE_SHADE:
          colors = new int[] {0xff000000, Color.HSVToColor(new float[] {sliderHue, 1f, 1f}), 0xffffffff};
          break;
        default:
          colors = new int[] {baseColor & 0x00ffffff, baseColor | 0xff000000};
          break;
      }
      barPaint.setShader(new LinearGradient(bar.left, 0, bar.right, 0, colors, null, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw (Canvas c) {
      float inset = Screen.dp(12f);
      float barHeight = Screen.dp(10f);
      float cy = getMeasuredHeight() / 2f;
      bar.set(inset, cy - barHeight / 2f, getMeasuredWidth() - inset, cy + barHeight / 2f);
      if (type == TYPE_OPACITY) {
        float cell = barHeight / 2f;
        c.save();
        c.clipRect(bar);
        for (float x = bar.left; x < bar.right; x += cell) {
          for (int row = 0; row < 2; row++) {
            if ((((int) ((x - bar.left) / cell)) + row) % 2 == 0) {
              c.drawRect(x, bar.top + row * cell, x + cell, bar.top + (row + 1) * cell, checkerPaint);
            }
          }
        }
        c.restore();
      }
      updateShader();
      c.drawRoundRect(bar, barHeight / 2f, barHeight / 2f, barPaint);
      float x = bar.left + bar.width() * value;
      thumbPaint.setStrokeWidth(Screen.dp(3f));
      c.drawCircle(x, cy, Screen.dp(dragging ? 10f : 8f), thumbPaint);
    }

    @SuppressWarnings("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent (MotionEvent e) {
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          dragging = true;
          getParent().requestDisallowInterceptTouchEvent(true);
          // fallthrough
        case MotionEvent.ACTION_MOVE:
          if (dragging) {
            setValue((e.getX() - bar.left) / Math.max(1f, bar.width()));
            onSliderChanged(this, value, false);
          }
          return true;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          if (dragging) {
            dragging = false;
            onSliderChanged(this, value, true);
            invalidate();
          }
          return true;
      }
      return false;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo (AccessibilityNodeInfo info) {
      super.onInitializeAccessibilityNodeInfo(info);
      info.setClassName(SeekBar.class.getName());
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.KITKAT) {
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 100f, value * 100f));
      }
      info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
      info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
    }

    @Override
    public boolean performAccessibilityAction (int action, Bundle arguments) {
      if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
        setValue(value + (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? .05f : -.05f));
        onSliderChanged(this, value, true);
        return true;
      }
      return super.performAccessibilityAction(action, arguments);
    }
  }
}
