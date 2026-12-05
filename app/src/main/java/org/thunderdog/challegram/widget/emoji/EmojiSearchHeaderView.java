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

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.Build;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.navigation.HeaderButton;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.theme.ThemeDeprecated;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.Views;
import org.thunderdog.challegram.v.HeaderEditText;
import org.thunderdog.challegram.widget.ClearButton;
import org.thunderdog.challegram.widget.emoji.header.EmojiCategoriesRecyclerView;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.animator.BoolAnimator;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.BitwiseUtils;
import me.vkryl.core.ColorUtils;
import me.vkryl.core.StringUtils;
import me.vkryl.core.lambda.Destroyable;

/**
 * Header of the emoji panel while it searches: back button, query field,
 * emoji categories shown while the query is empty, and a clear button that
 * spins while results load.
 */
@SuppressLint("ViewConstructor")
public class EmojiSearchHeaderView extends FrameLayoutFix implements FactorAnimator.Target, Destroyable {
  public interface Callback {
    void onSearchBackPressed ();
    void onSearchQueryChanged (String query);
    void onSearchCategorySelected (@Nullable String emojis);
    void onSearchInputFocusChanged (boolean hasFocus);
    void onSearchSubmitted ();
  }

  private static final int CATEGORIES_VISIBILITY_ANIMATOR = 0;

  private final ViewController<?> context;
  private final Callback callback;
  private final View pillView;
  private final HeaderButton backButton;
  private final HeaderEditText editText;
  private final ClearButton clearButton;
  private EmojiCategoriesRecyclerView categoriesView;
  private TdApi.EmojiCategoryType categoryType;
  private final BoolAnimator categoriesVisible = new BoolAnimator(CATEGORIES_VISIBILITY_ANIMATOR, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 180L, true);
  private boolean ignoreTextChanges;
  private @StringRes int hintRes;

  public EmojiSearchHeaderView (Context context, ViewController<?> controller, @Nullable ViewController<?> themeProvider, Callback callback) {
    super(context);
    this.context = controller;
    this.callback = callback;

    final boolean rtl = Lang.rtl();
    final int buttonWidth = getButtonWidth();

    backButton = new HeaderButton(context);
    backButton.setId(R.id.btn_back);
    backButton.setImageResource(R.drawable.baseline_arrow_back_24);
    backButton.setThemeColorId(ColorId.icon);
    backButton.setButtonBackground(ThemeDeprecated.headerLightSelector());
    backButton.setOnClickListener(v -> callback.onSearchBackPressed());
    FrameLayoutFix.LayoutParams backParams = FrameLayoutFix.newParams(buttonWidth, ViewGroup.LayoutParams.MATCH_PARENT, rtl ? Gravity.RIGHT : Gravity.LEFT);
    // The arrow sits where the search icon of the bar was, inside the same pill.
    backParams.leftMargin = backParams.rightMargin = getPillMargin();
    backButton.setLayoutParams(backParams);

    pillView = new View(context) {
      private final RectF rect = new RectF();

      @Override
      protected void onDraw (Canvas c) {
        rect.set(0, 0, getMeasuredWidth(), getMeasuredHeight());
        final float radius = rect.height() / 2f;
        c.drawRoundRect(rect, radius, radius, Paints.fillingPaint(EmojiSearchBarView.getPillColor()));
      }
    };
    FrameLayoutFix.LayoutParams pillParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    pillParams.leftMargin = pillParams.rightMargin = getPillMargin();
    pillParams.topMargin = Screen.dp(6f);
    pillParams.bottomMargin = Screen.dp(5f);
    pillView.setLayoutParams(pillParams);

    editText = new HeaderEditText(context);
    editText.setBackgroundResource(R.drawable.transparent);
    editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
    editText.setSingleLine(true);
    editText.setMaxLines(1);
    editText.setPadding(0, 0, 0, 0);
    editText.setInputType(InputType.TYPE_CLASS_TEXT);
    editText.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    editText.setTextColor(Theme.getColor(ColorId.text));
    editText.setHintTextColor(Theme.getColor(ColorId.textPlaceholder));
    editText.checkRtl();
    FrameLayoutFix.LayoutParams params = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    params.leftMargin = rtl ? getClearButtonWidth() : getTextStart();
    params.rightMargin = rtl ? getTextStart() : getClearButtonWidth();
    editText.setLayoutParams(params);
    editText.addTextChangedListener(new TextWatcher() {
      @Override
      public void beforeTextChanged (CharSequence s, int start, int count, int after) { }

      @Override
      public void onTextChanged (CharSequence s, int start, int before, int count) { }

      @Override
      public void afterTextChanged (Editable s) {
        if (ignoreTextChanges) {
          return;
        }
        String query = s.toString();
        boolean isEmpty = StringUtils.isEmpty(query.trim());
        if (!isEmpty && categoriesView != null) {
          categoriesView.reset();
        }
        categoriesVisible.setValue(isEmpty, true);
        clearButton.setVisible(!query.isEmpty(), true);
        callback.onSearchQueryChanged(query);
      }
    });
    editText.setOnEditorActionListener((v, actionId, event) -> {
      if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE ||
        (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
        callback.onSearchSubmitted();
        return true;
      }
      return false;
    });
    editText.setOnFocusChangeListener((v, hasFocus) -> callback.onSearchInputFocusChanged(hasFocus));

    clearButton = new ClearButton(context);
    clearButton.setColorId(ColorId.icon);
    clearButton.setButtonBackground(ThemeDeprecated.headerLightSelector());
    clearButton.setOnClickListener(v -> clearQuery());
    FrameLayoutFix.LayoutParams clearParams = FrameLayoutFix.newParams(getClearButtonWidth() - getPillMargin(), ViewGroup.LayoutParams.MATCH_PARENT, rtl ? Gravity.LEFT : Gravity.RIGHT);
    clearParams.leftMargin = clearParams.rightMargin = getPillMargin();
    clearButton.setLayoutParams(clearParams);

    if (themeProvider != null) {
      themeProvider.addThemeInvalidateListener(pillView);
      themeProvider.addThemeInvalidateListener(backButton);
      themeProvider.addThemeInvalidateListener(clearButton);
      themeProvider.addThemeTextColorListener(editText, ColorId.text);
      themeProvider.addThemeHintTextColorListener(editText, ColorId.textPlaceholder);
    }

    addView(pillView);
    addView(editText);
    addView(backButton);
    addView(clearButton);
  }

  public static int getButtonWidth () {
    return Screen.dp(48f);
  }

  private static int getClearButtonWidth () {
    return Screen.dp(49f) + getPillMargin();
  }

  private static int getPillMargin () {
    return Screen.dp(8f);
  }

  private static int getTextStart () {
    return getPillMargin() + Screen.dp(44f);
  }

  public HeaderEditText getEditText () {
    return editText;
  }

  public void setIncognito (boolean incognito) {
    final int secrecyFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING : 0x1000000;
    final int imeOptions = editText.getImeOptions();
    final int newImeOptions = BitwiseUtils.setFlag(imeOptions, secrecyFlag, incognito);
    if (imeOptions != newImeOptions) {
      editText.setImeOptions(newImeOptions);
    }
  }

  /** Prepares the header for a new search: hint, emoji categories and an empty query. */
  public void prepare (@StringRes int hintRes, TdApi.EmojiCategoryType categoryType) {
    this.hintRes = hintRes;
    editText.setHint(Lang.getString(hintRes));
    backButton.setContentDescription(Lang.getString(R.string.Cancel));
    clearButton.setContentDescription(Lang.getString(R.string.Clear));
    if (categoriesView == null || this.categoryType == null || this.categoryType.getConstructor() != categoryType.getConstructor()) {
      if (categoriesView != null) {
        removeView(categoriesView);
        categoriesView.performDestroy();
      }
      this.categoryType = categoryType;
      categoriesView = new EmojiCategoriesRecyclerView(getContext());
      FrameLayoutFix.LayoutParams params = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT | Gravity.TOP);
      params.leftMargin = getTextStart();
      params.rightMargin = getPillMargin() + Screen.dp(10f);
      categoriesView.setLayoutParams(params);
      // The strip is drawn for a 48dp header, nudge it onto the pill's center line.
      categoriesView.setTranslationY(-Screen.dp(4f));
      categoriesView.setBackdropColor(() -> ColorUtils.compositeColor(Theme.getColor(ColorId.filling), EmojiSearchBarView.getPillColor()), Screen.dp(10f), Screen.dp(1f));
      categoriesView.init(context, categoryType, emojis -> {
        if (!StringUtils.isEmpty(editText.getText().toString())) {
          setText("");
        }
        callback.onSearchCategorySelected(emojis);
      });
      // Keep the clear button above the strip, so a typed query can always be cleared.
      addView(categoriesView, indexOfChild(clearButton));
    }
    categoriesView.setMinimalLeftPadding((int) U.measureText(editText.getHint() != null ? editText.getHint().toString() : "", Paints.getRegularTextPaint(16f)) + Screen.dp(12f));
    categoriesView.reset();
    categoriesView.scrollToPosition(0);
    setText("");
    categoriesVisible.setValue(true, false);
    applyCategoriesVisibility(1f);
    clearButton.setVisible(false, false);
    clearButton.setInProgress(false);
  }

  private void setText (String text) {
    ignoreTextChanges = true;
    editText.setText(text);
    ignoreTextChanges = false;
  }

  public void clearQuery () {
    if (!editText.getText().toString().isEmpty()) {
      editText.setText("");
    }
  }

  public String getQuery () {
    return editText.getText().toString();
  }

  public void setInProgress (boolean inProgress) {
    clearButton.setInProgress(inProgress && !editText.getText().toString().isEmpty());
  }

  private void applyCategoriesVisibility (float factor) {
    if (Lang.rtl()) {
      // The category strip only lays out from the right edge, where RTL keeps the query.
      factor = 0f;
    }
    if (categoriesView != null) {
      categoriesView.setAlpha(factor);
      categoriesView.setVisibility(factor > 0f ? View.VISIBLE : View.GONE);
    }
  }

  @Override
  public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
    if (id == CATEGORIES_VISIBILITY_ANIMATOR) {
      applyCategoriesVisibility(factor);
    }
  }

  @Override
  public boolean onTouchEvent (MotionEvent event) {
    super.onTouchEvent(event);
    return true;
  }

  @Override
  public void performDestroy () {
    if (categoriesView != null) {
      categoriesView.performDestroy();
    }
  }
}
