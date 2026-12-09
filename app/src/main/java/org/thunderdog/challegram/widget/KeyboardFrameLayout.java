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
 * File created on 12/06/2024
 */

package org.thunderdog.challegram.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.animation.PathInterpolatorCompat;

import org.thunderdog.challegram.tool.Keyboard;
import org.thunderdog.challegram.tool.UI;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.BitwiseUtils;
import me.vkryl.core.lambda.RunnableFloat;

public class KeyboardFrameLayout extends FrameLayoutFix implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener, FactorAnimator.Target {

  private static final int FLAG_VISIBLE = 1;
  private static final int FLAG_HIDE_BY_DETACH_VIEW = 1 << 1;
  private int flags;

  public final @NonNull KeyboardFrameLayoutContent contentView;
  private ViewGroup parentViewForAttachedMode;
  private ViewGroup parentViewForDetachedMode;
  private ViewGroup parentViewForFreezeRender;


    public KeyboardFrameLayout (@NonNull Context context) {
    super(context);

    contentView = new KeyboardFrameLayoutContent(context);
    contentView.setKeyboardView(this);
    addContentViewToSelf();
  }

  public void setParentView (ViewGroup parentViewForAttachedMode, ViewGroup parentViewForDetachedMode, ViewGroup parentViewForFreezeRender) {
    this.parentViewForAttachedMode = parentViewForAttachedMode;
    this.parentViewForDetachedMode = parentViewForDetachedMode;

    if (this.parentViewForFreezeRender != parentViewForFreezeRender) {
      if (this.parentViewForFreezeRender != null) {
        this.parentViewForFreezeRender.removeOnAttachStateChangeListener(this);
        onViewDetachedFromWindow(this.parentViewForFreezeRender);
      }
      this.parentViewForFreezeRender = parentViewForFreezeRender;
      parentViewForFreezeRender.addOnAttachStateChangeListener(this);
      if (ViewCompat.isAttachedToWindow(parentViewForFreezeRender)) {
        onViewAttachedToWindow(parentViewForFreezeRender);
      }
    }
  }

  @Override
  public void onViewAttachedToWindow (View view) {
    view.getViewTreeObserver().addOnPreDrawListener(this);
  }

  @Override
  public void onViewDetachedFromWindow (View view) {
    cancelKeyboardTransition();
    // The emoji panel itself can detach while restoring the IME. Observe the
    // chat/share parent, but release its window listener when that parent leaves.
    ViewTreeObserver observer = view.getViewTreeObserver();
    if (observer.isAlive()) {
      observer.removeOnPreDrawListener(this);
    }
  }

  public void useHideByDetachView () {
    this.flags = BitwiseUtils.setFlag(flags, FLAG_HIDE_BY_DETACH_VIEW, true);
  }

  public void rebuildLayout () {
    // Nothing to do?
  }

  // Matches the system IME inset animation, so the panel moves like the keyboard.
  private static final long ANIMATION_DURATION_MS = 285L;
  private static final android.view.animation.Interpolator ANIMATION_INTERPOLATOR =
    PathInterpolatorCompat.create(.2f, 0f, 0f, 1f);
  private static final int FULL_HEIGHT = -1;

  private @Nullable ValueAnimator heightAnimator;
  private float heightFactor;
  private int animationFromHeight, animationToHeight;

  public void setVisible (boolean visible) {
    setVisible(visible, false);
  }

  public void setVisible (boolean visible, boolean animated) {
    final boolean oldVisible = BitwiseUtils.hasFlag(flags, FLAG_VISIBLE);
    if (oldVisible != visible) {
      // A reversed animation continues from the height currently on screen.
      final int currentHeight = heightAnimator != null ? getMeasuredHeight() : -1;
      cancelHeightAnimation();
      if (!visible) {
        cancelKeyboardTransition();
      }
      flags = BitwiseUtils.setFlag(flags, FLAG_VISIBLE, visible);
      if (animated && canAnimateHeight(visible, currentHeight)) {
        // The navigation bar inset moves between the parent's padding and this frame,
        // so the frame starts or ends at that inset instead of zero.
        if (visible) {
          startHeightAnimation(Math.max(extraBottomInset, currentHeight), FULL_HEIGHT);
        } else {
          int height = currentHeight != -1 ? currentHeight : getMeasuredHeight();
          startHeightAnimation(Math.max(0, height - extraBottomInset), 0);
        }
      } else {
        setVisibleImpl(visible);
      }
      requestLayout();
    }
  }

  private boolean canAnimateHeight (boolean visible, int currentHeight) {
    if (BitwiseUtils.hasFlag(flags, FLAG_HIDE_BY_DETACH_VIEW) ||
      contentView.getParent() != this || !ViewCompat.isAttachedToWindow(this)) {
      return false;
    }
    return visible || currentHeight != -1 || (getVisibility() == VISIBLE && getMeasuredHeight() > 0);
  }

  private void startHeightAnimation (int fromHeight, int toHeight) {
    final boolean visible = toHeight != 0;
    animationFromHeight = fromHeight;
    animationToHeight = toHeight;
    heightFactor = 0f;
    if (visible) {
      setVisibleImpl(true);
    }
    ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
    animator.setDuration(ANIMATION_DURATION_MS);
    animator.setInterpolator(ANIMATION_INTERPOLATOR);
    animator.addUpdateListener(animation -> {
      heightFactor = (float) animation.getAnimatedValue();
      requestLayout();
    });
    animator.addListener(new AnimatorListenerAdapter() {
      @Override
      public void onAnimationEnd (Animator animation) {
        if (heightAnimator == animation) {
          heightAnimator = null;
          if (!visible) {
            setVisibleImpl(false);
          }
          requestLayout();
        }
      }
    });
    heightAnimator = animator;
    animator.start();
  }

  private void cancelHeightAnimation () {
    if (heightAnimator != null) {
      ValueAnimator animator = heightAnimator;
      heightAnimator = null;
      animator.cancel();
    }
  }

  private void setVisibleImpl (boolean visible) {
    if (BitwiseUtils.hasFlag(flags, FLAG_HIDE_BY_DETACH_VIEW)) {
      if (visible) {
        final ViewParent parent = getParent();
        if (parent != null) {
          ((ViewGroup) parent).removeView(this);
        }
        parentViewForAttachedMode.addView(this);
      } else {
        parentViewForAttachedMode.removeView(this);
        parentViewForAttachedMode.requestLayout();
      }
    } else {
      setVisibility(visible ? VISIBLE : GONE);
    }
  }

  @Override
  protected void onMeasure (int widthMeasureSpec, int heightMeasureSpec) {
    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(getKeyboardHeight(), MeasureSpec.EXACTLY));
    if (heightAnimator != null) {
      // Keep the content at full size and let it slide behind the moving frame edge.
      int toHeight = animationToHeight == FULL_HEIGHT ? getMeasuredHeight() : animationToHeight;
      int height = Math.round(animationFromHeight + (toHeight - animationFromHeight) * heightFactor);
      setMeasuredDimension(getMeasuredWidth(), height);
    }
  }

  private static final int STATE_NONE = 0;
  private static final int STATE_AWAITING_SHOW = 1;
  private static final int STATE_AWAITING_HIDE = 2;
  private static final long KEYBOARD_TRANSITION_TIMEOUT_MS = 250L;

  private int keyboardState;
  private long keyboardTransitionDeadline;

  private void awaitKeyboardState (int state) {
    keyboardState = state;
    // A missing IME callback must not freeze the window for a refresh-rate-dependent frame count.
    keyboardTransitionDeadline = SystemClock.uptimeMillis() + KEYBOARD_TRANSITION_TIMEOUT_MS;
    UI.getContext(getContext()).getRootView().skipNextImeAnimation(KEYBOARD_TRANSITION_TIMEOUT_MS);
  }

  public void prepareKeyboardShow () {
    awaitKeyboardState(STATE_AWAITING_SHOW);
  }

  public void showKeyboard (android.widget.EditText input) {
    prepareKeyboardShow();
    Keyboard.show(input);
  }

  public void hideKeyboard (android.widget.EditText input) {
    awaitKeyboardState(STATE_AWAITING_HIDE);
    Keyboard.hide(input);
  }

  public void cancelKeyboardTransition () {
    keyboardState = STATE_NONE;
    keyboardTransitionDeadline = 0;
    requestLayout();
  }

  public void onKeyboardStateChanged (boolean visible) {
    if ((keyboardState == STATE_AWAITING_SHOW && visible) ||
        (keyboardState == STATE_AWAITING_HIDE && !visible)) {
      // The next draw follows layout, so there is no need to drop more frames after the callback.
      cancelKeyboardTransition();
    }
    contentView.setKeyboardVisible(visible);
    contentView.requestLayout();
  }

  @Override
  public boolean onPreDraw () {
    if (keyboardState == STATE_AWAITING_SHOW || keyboardState == STATE_AWAITING_HIDE) {
      if (SystemClock.uptimeMillis() >= keyboardTransitionDeadline) {
        cancelKeyboardTransition();
        return true;
      }
      return false;
    }

    return true;
  }



  /* * */

  private static final int ANIMATOR_ADDITIONAL_HEIGHT = 0;

  private final FactorAnimator offset = new FactorAnimator(ANIMATOR_ADDITIONAL_HEIGHT, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 1000L);
  private Runnable afterAnimationFinish;

  private RunnableFloat updateTranslationListener;

  public void setUpdateTranslationListener (RunnableFloat updateTranslationListener) {
    this.updateTranslationListener = updateTranslationListener;
  }

  public void requestAdditionalHeight (int height, @Nullable Runnable doAfter) {
    setContentAdditionalHeight(height, false);
    afterAnimationFinish = doAfter;
    offset.animateTo(height);
  }

  private void removeContentView () {
    final ViewParent parent = contentView.getParent();
    if (parent != null) {
      ((ViewGroup) parent).removeView(contentView);
    }
  }

  private void addContentViewToSelf () {
    removeContentView();

    contentView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    addView(contentView);
  }

  private int extraBottomInset, extraBottomInsetWithoutIme;

  public void setExtraBottomInset (int extraBottomInset, int extraBottomInsetWithoutIme) {
    if (this.extraBottomInset != extraBottomInset || this.extraBottomInsetWithoutIme != extraBottomInsetWithoutIme) {
      this.extraBottomInset = extraBottomInset;
      this.extraBottomInsetWithoutIme = extraBottomInsetWithoutIme;
      ViewGroup.LayoutParams layoutParams = contentView.getLayoutParams();
      if (layoutParams.height != ViewGroup.LayoutParams.MATCH_PARENT) {
        layoutParams.height = getKeyboardHeight();
        contentView.setLayoutParams(layoutParams);
      }
      contentView.emojiLayout.setExtraBottomInset(extraBottomInset, extraBottomInsetWithoutIme);
      requestLayout();
    }
  }

  private int getKeyboardHeight () {
    // The panel stays above the keyboard while its search field types, so it keeps a few rows,
    // shrinking and growing together with the keyboard.
    int keyboardHeight = contentView.emojiLayout.getSearchPanelHeight(Keyboard.getSize(), extraBottomInset - extraBottomInsetWithoutIme);
    return keyboardHeight + extraBottomInset;
  }

  private void addContentViewToParent () {
    removeContentView();

    if (parentViewForDetachedMode instanceof RelativeLayout) {
      RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, getKeyboardHeight());
      params.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
      contentView.setLayoutParams(params);
    } else {
      contentView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.BOTTOM));
    }

    parentViewForDetachedMode.addView(contentView);
  }

  private void setContentAdditionalHeight (int additionalHeight, boolean isFinal) {
    final int oldAdditionalHeight = contentView.getAdditionalHeight();

    if (additionalHeight != oldAdditionalHeight || isFinal) {
      if (additionalHeight > oldAdditionalHeight || isFinal) {
        contentView.setAdditionalHeight(additionalHeight);
        if (additionalHeight > 0) {
          addContentViewToParent();
          contentView.setAllowCustomHeight(true);
        } else {
          if (isFinal) {
            contentView.setAllowCustomHeight(false);
            addContentViewToSelf();
          }
        }
        contentView.requestLayout();
      }
      checkContentTranslationY();
    }
  }

  private void checkContentTranslationY () {
    final float offset = getLayoutTranslationOffset();
    contentView.setTranslationY(contentView.getAdditionalHeight() - offset);
    if (updateTranslationListener != null) {
      updateTranslationListener.runWithFloat(-offset);
    }
  }

  public float getLayoutTranslationOffset () {
    return offset.getFactor();
  }

  @Override
  public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
    if (id == ANIMATOR_ADDITIONAL_HEIGHT) {
      checkContentTranslationY();
    }
  }

  @Override
  public void onFactorChangeFinished (int id, float finalFactor, FactorAnimator callee) {
    if (id == ANIMATOR_ADDITIONAL_HEIGHT) {
      int height = (int) finalFactor;
      setContentAdditionalHeight(height, true);
      if (afterAnimationFinish != null) {
        afterAnimationFinish.run();
      }
    }
  }
}
