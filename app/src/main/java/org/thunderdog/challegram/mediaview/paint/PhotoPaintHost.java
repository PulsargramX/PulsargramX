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

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.SystemClock;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.component.sticker.TGStickerObj;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.data.ComplexMediaHolder;
import org.thunderdog.challegram.data.TD;
import org.thunderdog.challegram.emoji.CustomEmojiSurfaceProvider;
import org.thunderdog.challegram.emoji.Emoji;
import org.thunderdog.challegram.emoji.EmojiInfo;
import org.thunderdog.challegram.emoji.EmojiSpan;
import org.thunderdog.challegram.loader.ComplexReceiver;
import org.thunderdog.challegram.data.ComplexMediaItem;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.widget.EmojiEditText;
import org.thunderdog.challegram.filegen.AnimatedPhotoGen;
import org.thunderdog.challegram.mediaview.paint.widget.PaintCanvasView;
import org.thunderdog.challegram.mediaview.paint.widget.PaintColorPanel;
import org.thunderdog.challegram.mediaview.paint.widget.PaintMenuView;
import org.thunderdog.challegram.mediaview.paint.widget.PaintRipple;
import org.thunderdog.challegram.mediaview.paint.widget.PaintSizeSlider;
import org.thunderdog.challegram.mediaview.paint.widget.PaintToolButton;
import org.thunderdog.challegram.navigation.ActivityResultHandler;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.support.RippleSupport;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.theme.ThemeDelegate;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Keyboard;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.tool.Views;
import org.thunderdog.challegram.unsorted.Settings;
import org.thunderdog.challegram.util.OptionDelegate;
import org.thunderdog.challegram.widget.EmojiLayout;
import org.thunderdog.challegram.widget.ThemedFrameLayout;

import java.util.ArrayList;
import java.util.List;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.core.StringUtils;

/**
 * Controls of the photo paint editor: brushes, colors, shapes, text and media layers.
 * Placed above the media view; the canvas itself lives inside the media cell.
 */
public class PhotoPaintHost extends FrameLayout implements PaintCanvasView.Callback, PaintState.UndoStateListener, PaintState.SimpleDrawingChangeListener, PaintColorPanel.Listener, PaintSizeSlider.Listener, ActivityResultHandler {
  public interface Delegate {
    ViewController<?> getPaintController ();
    @Nullable ThemeDelegate getPaintTheme ();
    /** {@link #getBottomMode()} changed. */
    void onPaintBottomModeChanged (PhotoPaintHost host);
    /** Shifts the media vertically so the edited text stays above the keyboard. */
    void setPaintContentOffset (float offsetY, boolean animated);
    /** Current vertical shift of the media, including a running animation. */
    float getPaintContentOffset ();
  }

  private static final String KEY_TEXT_FONT = "paint_text_font";
  private static final String KEY_TEXT_STYLE = "paint_text_style";
  private static final String KEY_TEXT_ALIGN = "paint_text_align";
  private static final String KEY_TEXT_COLOR = "paint_text_color";
  private static final String KEY_SHAPE_FILL = "paint_shape_fill";

  private static final float TEXT_MIN_SIZE = .025f;
  private static final float TEXT_MAX_SIZE = .16f;

  private static final int MENU_SHAPE_BASE = 100;
  private static final int MENU_SHAPE_FILL = 200;
  private static final int MENU_LEGACY_FILL = 201;
  private static final int MENU_FONT_BASE = 300;

  private final Delegate delegate;

  private @Nullable PaintState state;
  private @Nullable PaintCanvasView canvas;

  private int brush;
  private int brushColor;
  private float brushWeight;

  // Views
  private final FrameLayout topBar;
  private final ImageView undoButton;
  private final TextView leftAction, rightAction;
  private final PaintSizeSlider sizeSlider;
  private final LinearLayout toolRow, textBar;
  private final PaintToolButton colorButton, plusButton;
  private final PaintToolButton[] brushButtons = new PaintToolButton[PaintBrush.COUNT];
  private final PaintToolButton textColorButton, alignButton, styleButton, emojiButton;
  private final TextView fontButton;
  private final View scrim;
  private final PaintColorPanel colorPanel;
  private final PaintMenuView menu;
  private final TextInput input;

  /** Hidden text input; custom emoji spans survive typing, pasting and the emoji picker. */
  private final class TextInput extends EmojiEditText implements CustomEmojiSurfaceProvider {
    private ComplexMediaHolder<EmojiSpan> mediaHolder;

    TextInput (Context context) {
      super(context);
    }

    private ComplexMediaHolder<EmojiSpan> mediaHolder () {
      if (mediaHolder == null) {
        mediaHolder = new ComplexMediaHolder<>(this);
      }
      return mediaHolder;
    }

    @Nullable
    Tdlib tdlib () {
      ViewController<?> controller = delegate.getPaintController();
      return controller != null ? controller.tdlib() : null;
    }

    @Override
    protected void onSelectionChanged (int selStart, int selEnd) {
      super.onSelectionChanged(selStart, selEnd);
      if (canvas != null && editingText != null) {
        canvas.setCaretOffset(selEnd);
      }
    }

    @Override
    public EmojiSpan onCreateNewSpan (CharSequence emojiCode, EmojiInfo info, long customEmojiId) {
      Tdlib tdlib = tdlib();
      return tdlib != null ? Emoji.instance().newCustomSpan(emojiCode, info, this, tdlib, customEmojiId) : null;
    }

    @Override
    public void onInvalidateSpan (EmojiSpan span, boolean requiresLayoutUpdate) {
      // The input is not shown; the canvas draws stored images instead.
    }

    @Override
    public ComplexReceiver provideComplexReceiverForSpan (EmojiSpan span) {
      return mediaHolder().receiver;
    }

    @Override
    public int getDuplicateMediaItemCount (EmojiSpan span, ComplexMediaItem mediaItem) {
      return mediaHolder().getMediaUsageCount(mediaItem);
    }

    @Override
    public long attachToReceivers (EmojiSpan span, ComplexMediaItem mediaItem) {
      return mediaHolder().attachMediaUsage(mediaItem, span);
    }

    @Override
    public void detachFromReceivers (EmojiSpan span, ComplexMediaItem mediaItem, long mediaKey) {
      mediaHolder().detachMediaUsage(mediaItem, span, mediaKey);
    }

    @Override
    public void performDestroy () {
      super.performDestroy();
      if (mediaHolder != null) {
        mediaHolder.performDestroy();
      }
    }
  }

  private @Nullable ThemedFrameLayout stickerSheet;
  private @Nullable EmojiLayout stickerLayout;
  private @Nullable EmojiLayout textEmojiLayout;
  private @Nullable ThemedFrameLayout textEmojiWrap;
  private boolean textEmojiShown;

  // Text editing
  private @Nullable TextEntity editingText;
  private @Nullable TextEntity editingSnapshot;
  private boolean editingIsNew;

  // Pending tracked changes from sliders and the color panel
  private @Nullable ShapeDrawing pendingShapeSnapshot;
  private @Nullable PaintEntity pendingEntitySnapshot;

  private final List<String> sessionAssets = new ArrayList<>();
  private int pickRequestCode;
  private int importsInProgress;

  public PhotoPaintHost (Context context, Delegate delegate) {
    super(context);
    this.delegate = delegate;

    // Top bar

    topBar = new FrameLayout(context);
    addView(topBar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(56f), Gravity.TOP));

    undoButton = new ImageView(context);
    undoButton.setScaleType(ImageView.ScaleType.CENTER);
    undoButton.setImageResource(R.drawable.baseline_undo_24);
    undoButton.setColorFilter(0xffffffff);
    undoButton.setContentDescription(Lang.getString(R.string.PaintUndo));
    PaintRipple.setOval(undoButton);
    Views.setClickable(undoButton);
    undoButton.setOnClickListener(v -> undo());
    topBar.addView(undoButton, new LayoutParams(Screen.dp(56f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT));

    leftAction = newTopAction(context, Gravity.LEFT);
    leftAction.setText(Lang.getString(R.string.PaintTextClear));
    leftAction.setOnClickListener(v -> clearEditingText());
    leftAction.setVisibility(View.GONE);

    rightAction = newTopAction(context, Gravity.RIGHT);
    rightAction.setText(Lang.getString(R.string.PaintClearAll));
    rightAction.setOnClickListener(v -> {
      if (editingText != null) {
        finishTextEditing();
      } else {
        clearAll();
      }
    });

    // Size slider

    sizeSlider = new PaintSizeSlider(context);
    sizeSlider.setListener(this);
    sizeSlider.setContentDescription(Lang.getString(R.string.PaintBrushSize));
    LayoutParams params = new LayoutParams(Screen.dp(56f), Screen.dp(260f), Gravity.CENTER_VERTICAL | Gravity.LEFT);
    addView(sizeSlider, params);

    // Tool row

    toolRow = newPill(context);
    colorButton = new PaintToolButton(context);
    colorButton.setColorButton(PaintBrush.COLOR_RED);
    colorButton.setContentDescription(Lang.getString(R.string.PaintColor));
    colorButton.setOnClickListener(v -> toggleColorPanel());
    toolRow.addView(colorButton, newToolParams());
    for (int i = 0; i < PaintBrush.COUNT; i++) {
      final int brushId = i;
      PaintToolButton button = new PaintToolButton(context);
      button.setBrush(brushId);
      button.setContentDescription(Lang.getString(PaintBrush.getName(brushId)));
      button.setOnClickListener(v -> setBrush(brushId, true));
      brushButtons[i] = button;
      toolRow.addView(button, newToolParams());
    }
    plusButton = new PaintToolButton(context);
    plusButton.setIcon(R.drawable.baseline_add_24);
    plusButton.setContentDescription(Lang.getString(R.string.PaintAddShape));
    plusButton.setOnClickListener(v -> toggleShapeMenu());
    toolRow.addView(plusButton, newToolParams());
    addView(toolRow, newPillParams());

    // Text bar

    textBar = newPill(context);
    textColorButton = new PaintToolButton(context);
    textColorButton.setColorButton(PaintBrush.COLOR_WHITE);
    textColorButton.setContentDescription(Lang.getString(R.string.PaintColor));
    textColorButton.setOnClickListener(v -> toggleColorPanel());
    textBar.addView(textColorButton, newToolParams());
    alignButton = new PaintToolButton(context);
    alignButton.setAlign(TextEntity.ALIGN_CENTER);
    alignButton.setOnClickListener(v -> cycleTextAlign());
    textBar.addView(alignButton, newToolParams());
    styleButton = new PaintToolButton(context);
    styleButton.setTextStyle(TextEntity.STYLE_PLAIN);
    styleButton.setOnClickListener(v -> cycleTextStyle());
    textBar.addView(styleButton, newToolParams());
    emojiButton = new PaintToolButton(context);
    emojiButton.setIcon(R.drawable.baseline_emoticon_outline_24);
    emojiButton.setContentDescription(Lang.getString(R.string.PaintTextEmoji));
    emojiButton.setOnClickListener(v -> toggleTextEmoji());
    textBar.addView(emojiButton, newToolParams());
    fontButton = new TextView(context);
    fontButton.setTextColor(0xffffffff);
    fontButton.setTextSize(14f);
    fontButton.setGravity(Gravity.CENTER);
    fontButton.setIncludeFontPadding(false);
    fontButton.setSingleLine();
    fontButton.setEllipsize(TextUtils.TruncateAt.END);
    fontButton.setPadding(Screen.dp(12f), 0, Screen.dp(12f), 0);
    GradientDrawable fontBackground = new GradientDrawable();
    fontBackground.setStroke(Screen.dp(1.5f), 0x99ffffff);
    fontBackground.setCornerRadius(Screen.dp(14f));
    PaintRipple.setRect(fontButton, Screen.dp(14f), fontBackground);
    Views.setClickable(fontButton);
    fontButton.setOnClickListener(v -> toggleFontMenu());
    LinearLayout.LayoutParams fontParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(30f));
    fontParams.leftMargin = fontParams.rightMargin = Screen.dp(6f);
    fontParams.gravity = Gravity.CENTER_VERTICAL;
    textBar.addView(fontButton, fontParams);
    textBar.setVisibility(View.GONE);
    addView(textBar, newPillParams());

    // Hidden text input

    input = new TextInput(context);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
    input.setBackground(null);
    input.setTextColor(0);
    input.setCursorVisible(false);
    input.setAlpha(0f);
    input.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    input.addTextChangedListener(new TextWatcher() {
      @Override
      public void beforeTextChanged (CharSequence s, int start, int count, int after) { }

      @Override
      public void onTextChanged (CharSequence s, int start, int before, int count) { }

      @Override
      public void afterTextChanged (Editable s) {
        syncEditingText();
      }
    });
    addView(input, new LayoutParams(Screen.dp(1f), Screen.dp(1f), Gravity.TOP | Gravity.LEFT));

    // Panels

    scrim = new View(context);
    scrim.setVisibility(View.GONE);
    scrim.setOnClickListener(v -> closeTopPanel());
    scrim.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    addView(scrim, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

    colorPanel = new PaintColorPanel(context);
    colorPanel.setListener(this);
    colorPanel.setVisibility(View.GONE);
    params = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
    params.leftMargin = params.rightMargin = Screen.dp(12f);
    addView(colorPanel, params);

    menu = new PaintMenuView(context);
    menu.setVisibility(View.GONE);
    menu.setOnItemClickListener((menuView, id) -> onMenuItemClick(id));
    addView(menu, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.RIGHT));

    setBrush(PaintBrush.restoreBrush(), false);
    updateBottomPositions();
  }

  private TextView newTopAction (Context context, int gravity) {
    TextView view = new TextView(context);
    view.setTextColor(0xffffffff);
    view.setTextSize(15f);
    view.setGravity(Gravity.CENTER);
    view.setPadding(Screen.dp(16f), 0, Screen.dp(16f), 0);
    PaintRipple.setRect(view, Screen.dp(8f));
    Views.setClickable(view);
    topBar.addView(view, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, gravity));
    return view;
  }

  private static LinearLayout newPill (Context context) {
    LinearLayout pill = new LinearLayout(context);
    pill.setOrientation(LinearLayout.HORIZONTAL);
    pill.setGravity(Gravity.CENTER_VERTICAL);
    pill.setPadding(Screen.dp(4f), 0, Screen.dp(4f), 0);
    GradientDrawable background = new GradientDrawable();
    background.setColor(0x99000000);
    background.setCornerRadius(Screen.dp(24f));
    pill.setBackground(background);
    pill.setClickable(true);
    return pill;
  }

  private static LinearLayout.LayoutParams newToolParams () {
    return new LinearLayout.LayoutParams(Screen.dp(40f), Screen.dp(44f));
  }

  private static LayoutParams newPillParams () {
    LayoutParams params = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(48f), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
    params.bottomMargin = Screen.dp(8f);
    return params;
  }

  // Insets

  private int topInset;

  public void setTopInset (int topInset) {
    if (this.topInset != topInset) {
      this.topInset = topInset;
      Views.setTopMargin(topBar, topInset);
    }
  }

  public static int getTopBarHeight () {
    return Screen.dp(56f);
  }

  public static int getToolbarHeight () {
    return Screen.dp(64f);
  }

  // Session

  public void attach (PaintState state, PaintCanvasView canvas) {
    detachState();
    this.state = state;
    this.canvas = canvas;
    sizeSlider.setGestureExclusionEnabled(true);
    state.addUndoStateListener(this);
    state.addSimpleDrawingChangeListener(this);
    canvas.setCallback(this);
    canvas.setDrawingEnabled(true);
    canvas.setPickingColor(false);
    sessionAssets.clear();
    customEmojiImages.clear();
    pendingCustomEmoji.clear();
    unresolvedTexts.clear();
    applyBrushToCanvas();
    updateTopBar();
    updateControlsForSelection(null);
  }

  /**
   * Ends the session. Assets imported in this session that are no longer referenced by
   * {@code keepState} or {@code appliedState} are deleted.
   */
  public void detach (@Nullable PaintState keepState, @Nullable PaintState appliedState) {
    if (editingText != null) {
      finishTextEditing();
    }
    closeAllPanels();
    if (!sessionAssets.isEmpty()) {
      List<String> referenced = new ArrayList<>();
      if (keepState != null) {
        referenced.addAll(keepState.getAssets());
      }
      if (appliedState != null) {
        referenced.addAll(appliedState.getAssets());
      }
      for (String asset : sessionAssets) {
        if (!referenced.contains(asset)) {
          PaintAssets.delete(asset);
        }
      }
      sessionAssets.clear();
    }
    customEmojiImages.clear();
    pendingCustomEmoji.clear();
    unresolvedTexts.clear();
    detachState();
  }

  private void detachState () {
    sizeSlider.setGestureExclusionEnabled(false);
    if (state != null) {
      state.removeUndoStateListener(this);
      state.removeSimpleDrawingChangeListener(this);
    }
    if (canvas != null) {
      canvas.setCallback(null);
      canvas.setSelection(null);
      canvas.setEditingText(null);
      canvas.setPickingColor(false);
    }
    state = null;
    canvas = null;
    pendingShapeSnapshot = null;
    pendingEntitySnapshot = null;
    contentOffset = 0f;
    delegate.setPaintContentOffset(0f, false);
  }

  public void destroy () {
    if (stickerLayout != null) {
      stickerLayout.destroy();
      stickerLayout = null;
    }
    if (textEmojiLayout != null) {
      textEmojiLayout.destroy();
      textEmojiLayout = null;
    }
  }

  public boolean isEditingText () {
    return editingText != null;
  }

  public boolean isBusy () {
    return canvas != null && canvas.isBusy();
  }

  // Back handling

  public boolean hasBackAction () {
    return menu.getVisibility() == View.VISIBLE ||
      colorPanel.getVisibility() == View.VISIBLE ||
      (stickerSheet != null && stickerSheet.getVisibility() == View.VISIBLE) ||
      (canvas != null && canvas.isPickingColor()) ||
      editingText != null;
  }

  /** Primary "Draw" action: returns to drawing from text editing, panels or a selection. */
  public void selectDraw () {
    if (editingText != null) {
      finishTextEditing();
    }
    closeAllPanels();
    if (canvas != null) {
      canvas.setPickingColor(false);
      canvas.setSelection(null);
    }
  }

  /** Returns true when the press closed a panel or finished text editing. */
  public boolean onBackPressed () {
    if (closeTopPanel()) {
      return true;
    }
    if (canvas != null && canvas.isPickingColor()) {
      canvas.setPickingColor(false);
      return true;
    }
    if (editingText != null) {
      if (textEmojiShown) {
        setTextEmojiShown(false, true);
        return true;
      }
      finishTextEditing();
      return true;
    }
    return false;
  }

  private boolean closeTopPanel () {
    if (menu.getVisibility() == View.VISIBLE) {
      menu.setVisibility(View.GONE);
      updateScrim();
      return true;
    }
    if (colorPanel.getVisibility() == View.VISIBLE) {
      colorPanel.setVisibility(View.GONE);
      commitPendingChange();
      updateScrim();
      return true;
    }
    if (isStickerSheetVisible()) {
      if (stickerLayout != null && stickerLayout.isInSearchMode()) {
        stickerLayout.closeSearch(true);
        return true;
      }
      closeStickerSheet();
      return true;
    }
    return false;
  }

  private void closeAllPanels () {
    //noinspection StatementWithEmptyBody
    while (closeTopPanel());
    if (textEmojiShown) {
      setTextEmojiShown(false, false);
    }
  }

  private void updateScrim () {
    boolean visible = menu.getVisibility() == View.VISIBLE || colorPanel.getVisibility() == View.VISIBLE || (stickerSheet != null && stickerSheet.getVisibility() == View.VISIBLE);
    scrim.setVisibility(visible ? View.VISIBLE : View.GONE);
    scrim.setBackgroundColor(isStickerSheetVisible() ? 0x66000000 : 0);
  }

  // Top bar

  private void updateTopBar () {
    boolean textMode = editingText != null;
    undoButton.setVisibility(textMode ? View.GONE : View.VISIBLE);
    leftAction.setVisibility(textMode ? View.VISIBLE : View.GONE);
    rightAction.setText(Lang.getString(textMode ? R.string.PaintTextDone : R.string.PaintClearAll));
    boolean canUndo = state != null && state.canUndo();
    undoButton.setEnabled(canUndo);
    undoButton.setAlpha(canUndo ? 1f : .4f);
    boolean canClear = textMode || (state != null && !state.isEmpty());
    rightAction.setEnabled(canClear);
    rightAction.setAlpha(canClear ? 1f : .4f);
  }

  @Override
  public void onUndoAvailableStateChanged (PaintState state, boolean isAvailable, int totalActionsCount) {
    updateTopBar();
  }

  @Override
  public void onSimpleDrawingsChanged (PaintState state) {
    updateTopBar();
  }

  private void undo () {
    if (state != null && !isBusy() && editingText == null) {
      if (canvas != null) {
        canvas.setSelection(null);
      }
      state.undoLastAction();
    }
  }

  private void clearAll () {
    if (state != null && !isBusy() && !state.isEmpty()) {
      if (canvas != null) {
        canvas.setSelection(null);
      }
      state.clearAll();
    }
  }

  // Brushes

  private void setBrush (int brush, boolean byUser) {
    if (!PaintBrush.isValid(brush)) {
      brush = PaintBrush.PEN;
    }
    this.brush = brush;
    this.brushColor = PaintBrush.restoreColor(brush);
    this.brushWeight = PaintBrush.restoreWeight(brush);
    if (byUser) {
      PaintBrush.saveBrush(brush);
      if (canvas != null) {
        canvas.setSelection(null);
        canvas.setPickingColor(false);
      }
    }
    for (int i = 0; i < brushButtons.length; i++) {
      brushButtons[i].setSelectedState(i == brush);
    }
    applyBrushToCanvas();
    updateControlsForSelection(canvas != null ? canvas.getSelection() : null);
  }

  private void applyBrushToCanvas () {
    if (canvas != null) {
      canvas.setBrush(brush, brushColor, PaintBrush.weightToWidth(brush, brushWeight));
    }
  }

  private static float textSizeToValue (float fontSize) {
    return Math.max(0f, Math.min(1f, (fontSize - TEXT_MIN_SIZE) / (TEXT_MAX_SIZE - TEXT_MIN_SIZE)));
  }

  private static float valueToTextSize (float value) {
    return TEXT_MIN_SIZE + (TEXT_MAX_SIZE - TEXT_MIN_SIZE) * value;
  }

  private static float shapeWidthToValue (float width) {
    float w = (width - PaintBrush.MIN_WIDTH) / (PaintBrush.MAX_WIDTH - PaintBrush.MIN_WIDTH);
    return (float) Math.sqrt(Math.max(0f, Math.min(1f, w)));
  }

  /** The layer or shape that color and size controls currently apply to. */
  @Nullable
  private Object getEditTarget () {
    if (editingText != null) {
      return editingText;
    }
    Object selection = canvas != null ? canvas.getSelection() : null;
    return selection instanceof ShapeDrawing || selection instanceof TextEntity ? selection : null;
  }

  private int getCurrentColor () {
    Object target = getEditTarget();
    if (target instanceof ShapeDrawing) {
      return ((ShapeDrawing) target).color;
    }
    if (target instanceof TextEntity) {
      return ((TextEntity) target).color;
    }
    return brushColor;
  }

  private @Nullable Object sizeSliderTarget;

  private void updateControlsForSelection (@Nullable Object selection) {
    Object target = getEditTarget();
    int color = getCurrentColor();
    colorButton.setColorButton(color);
    textColorButton.setColorButton(color);
    boolean colorEnabled = target != null || PaintBrush.usesColor(brush);
    colorButton.setEnabled(colorEnabled);
    colorButton.setAlpha(colorEnabled ? 1f : .4f);
    float value;
    if (target instanceof ShapeDrawing) {
      value = shapeWidthToValue(((ShapeDrawing) target).strokeWidth);
    } else if (target instanceof TextEntity) {
      value = textSizeToValue(((TextEntity) target).fontSize * ((TextEntity) target).scale);
    } else {
      value = brushWeight;
    }
    // Slide the head when the slider starts controlling something else, such as text after the brush.
    boolean targetChanged = target != sizeSliderTarget;
    sizeSliderTarget = target;
    sizeSlider.setValue(value, targetChanged);
    sizeSlider.setPreviewColor(target != null || PaintBrush.usesColor(brush) ? color : 0xffffffff);
    if (colorPanel.getVisibility() == View.VISIBLE) {
      colorPanel.setColor(color);
    }
  }

  // Tracked changes of the selected shape or text

  private void beginPendingChange () {
    Object target = getEditTarget();
    if (target == editingText) {
      return; // Covered by the text editing step.
    }
    if (target instanceof ShapeDrawing && pendingShapeSnapshot == null) {
      pendingShapeSnapshot = ((ShapeDrawing) target).copy();
    } else if (target instanceof PaintEntity && pendingEntitySnapshot == null) {
      pendingEntitySnapshot = ((PaintEntity) target).copy();
    }
  }

  private void commitPendingChange () {
    if (state == null) {
      pendingShapeSnapshot = null;
      pendingEntitySnapshot = null;
      return;
    }
    Object target = getEditTarget();
    if (pendingShapeSnapshot != null && target instanceof ShapeDrawing) {
      state.trackShapeChange((ShapeDrawing) target, pendingShapeSnapshot);
    } else if (pendingEntitySnapshot != null && target instanceof PaintEntity) {
      state.trackEntityChange((PaintEntity) target, pendingEntitySnapshot);
    }
    pendingShapeSnapshot = null;
    pendingEntitySnapshot = null;
  }

  private void applyColor (int color, boolean isFinal) {
    Object target = getEditTarget();
    if (target != null) {
      beginPendingChange();
      if (target instanceof ShapeDrawing) {
        ((ShapeDrawing) target).color = color;
      } else {
        TextEntity text = (TextEntity) target;
        text.color = color;
        text.invalidateLayout();
        if (text == editingText) {
          Settings.instance().pmc().putInt(KEY_TEXT_COLOR, color);
        }
      }
      if (state != null) {
        state.notifySimpleDrawingChanged();
      }
      if (isFinal) {
        commitPendingChange();
      }
    } else if (PaintBrush.usesColor(brush)) {
      brushColor = color;
      if (isFinal) {
        PaintBrush.saveColor(brush, color);
      }
      applyBrushToCanvas();
    }
    colorButton.setColorButton(color);
    textColorButton.setColorButton(color);
    sizeSlider.setPreviewColor(color);
  }

  @Override
  public void onSizeChanged (PaintSizeSlider slider, float value, boolean isFinal) {
    Object target = getEditTarget();
    if (target instanceof ShapeDrawing) {
      beginPendingChange();
      ((ShapeDrawing) target).strokeWidth = PaintBrush.weightToWidth(PaintBrush.PEN, value);
      if (state != null) {
        state.notifySimpleDrawingChanged();
      }
    } else if (target instanceof TextEntity) {
      beginPendingChange();
      TextEntity text = (TextEntity) target;
      text.fontSize = valueToTextSize(value) / Math.max(.1f, text.scale);
      text.invalidateLayout();
      if (state != null) {
        state.notifySimpleDrawingChanged();
      }
      if (text == editingText) {
        post(this::checkTextVisibility);
      }
    } else {
      brushWeight = value;
      if (isFinal) {
        PaintBrush.saveWeight(brush, value);
      }
      applyBrushToCanvas();
    }
    if (isFinal) {
      commitPendingChange();
    }
  }

  // Color panel

  private void toggleColorPanel () {
    if (colorPanel.getVisibility() == View.VISIBLE) {
      closeTopPanel();
      return;
    }
    closeAllPanelsExceptText();
    colorPanel.setColor(getCurrentColor());
    Views.setBottomMargin(colorPanel, getBottomControlsOffset() + Screen.dp(60f));
    colorPanel.setVisibility(View.VISIBLE);
    updateScrim();
  }

  private void closeAllPanelsExceptText () {
    //noinspection StatementWithEmptyBody
    while (closeTopPanel());
  }

  @Override
  public void onColorChanged (PaintColorPanel panel, int color, boolean isFinal) {
    applyColor(color, isFinal);
  }

  @Override
  public void onEyedropperRequested (PaintColorPanel panel) {
    closeTopPanel();
    if (canvas != null) {
      if (editingText != null) {
        Keyboard.hide(input);
      }
      canvas.setPickingColor(true);
      UI.showToast(R.string.PaintColorPickHint, Toast.LENGTH_SHORT);
    }
  }

  @Override
  public void onColorPicked (PaintCanvasView view, int color, boolean isFinal) {
    applyColor(color, isFinal);
    if (isFinal && editingText != null && !textEmojiShown) {
      Keyboard.show(input);
    }
  }

  // Shapes menu

  private void toggleShapeMenu () {
    if (menu.getVisibility() == View.VISIBLE) {
      closeTopPanel();
      return;
    }
    closeAllPanelsExceptText();
    menu.clear();
    for (int shape = 0; shape < ShapeDrawing.COUNT; shape++) {
      PaintToolButton glyph = menu.addItem(MENU_SHAPE_BASE + shape, Lang.getString(ShapeDrawing.getName(shape)), false);
      glyph.setShape(shape);
    }
    menu.addSeparator();
    boolean fill = Settings.instance().pmc().getBoolean(KEY_SHAPE_FILL, false);
    PaintToolButton fillGlyph = menu.addItem(MENU_SHAPE_FILL, Lang.getString(R.string.PaintShapeFill), fill);
    fillGlyph.setIcon(R.drawable.baseline_format_color_fill_24);
    if (state != null && !state.hasDrawings()) {
      // The legacy full-image fill keeps working for photos without other drawings.
      PaintToolButton legacyGlyph = menu.addItem(MENU_LEGACY_FILL, Lang.getString(R.string.PaintModeFill), false);
      legacyGlyph.setIcon(R.drawable.baseline_format_color_fill_24);
      legacyGlyph.setColor(brushColor);
    }
    LayoutParams params = (LayoutParams) menu.getLayoutParams();
    params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
    params.bottomMargin = getBottomControlsOffset() + Screen.dp(60f);
    menu.setLayoutParams(params);
    menu.setVisibility(View.VISIBLE);
    updateScrim();
  }

  private void toggleFontMenu () {
    if (menu.getVisibility() == View.VISIBLE) {
      closeTopPanel();
      return;
    }
    closeAllPanelsExceptText();
    menu.clear();
    int current = editingText != null ? editingText.font : TextEntity.FONT_SANS;
    for (int font = 0; font < TextEntity.FONT_COUNT; font++) {
      menu.addTextItem(MENU_FONT_BASE + font, Lang.getString(TextEntity.getFontName(font)), TextEntity.getTypeface(font), font == current);
    }
    LayoutParams params = (LayoutParams) menu.getLayoutParams();
    params.gravity = Gravity.BOTTOM | (Lang.rtl() ? Gravity.LEFT : Gravity.RIGHT);
    params.bottomMargin = getBottomControlsOffset() + Screen.dp(60f);
    params.leftMargin = params.rightMargin = Screen.dp(12f);
    menu.setLayoutParams(params);
    menu.setVisibility(View.VISIBLE);
    updateScrim();
  }

  private void onMenuItemClick (int id) {
    if (id >= MENU_FONT_BASE && id < MENU_FONT_BASE + TextEntity.FONT_COUNT) {
      setTextFont(id - MENU_FONT_BASE);
      closeTopPanel();
    } else if (id >= MENU_SHAPE_BASE && id < MENU_SHAPE_BASE + ShapeDrawing.COUNT) {
      closeTopPanel();
      addShape(id - MENU_SHAPE_BASE);
    } else if (id == MENU_SHAPE_FILL) {
      boolean fill = !Settings.instance().pmc().getBoolean(KEY_SHAPE_FILL, false);
      Settings.instance().pmc().putBoolean(KEY_SHAPE_FILL, fill);
      closeTopPanel();
      toggleShapeMenu();
    } else if (id == MENU_LEGACY_FILL) {
      closeTopPanel();
      if (state != null && !state.hasDrawings()) {
        SimpleDrawing drawing = new SimpleDrawing(SimpleDrawing.TYPE_FILLING);
        drawing.setBrushParameters(PaintBrush.usesColor(brush) ? brushColor : PaintBrush.COLOR_WHITE, 0);
        state.addSimpleDrawing(drawing);
        state.trackSimpleDrawingAction(drawing);
      }
    }
  }

  private final float[] tmpCenter = new float[2];

  private void addShape (int shape) {
    if (state == null || canvas == null || canvas.getMeasuredWidth() == 0 || canvas.getMeasuredHeight() == 0) {
      return;
    }
    canvas.getVisibleCenter(tmpCenter);
    float base = BrushStroke.getBase(canvas.getMeasuredWidth(), canvas.getMeasuredHeight());
    float screenScale = canvas.getScreenScale();
    float half = Math.min(.25f, Screen.dp(64f) / screenScale / base);
    boolean fill = Settings.instance().pmc().getBoolean(KEY_SHAPE_FILL, false);
    int color = PaintBrush.usesColor(brush) ? brushColor : PaintBrush.restoreColor(PaintBrush.PEN);
    float strokeWidth = PaintBrush.weightToWidth(PaintBrush.PEN, PaintBrush.usesColor(brush) ? brushWeight : PaintBrush.getDefaultWeight(PaintBrush.PEN));
    float halfHeight = shape == ShapeDrawing.ARROW ? strokeWidth : (shape == ShapeDrawing.BUBBLE ? half * .75f : half);
    ShapeDrawing drawing = new ShapeDrawing(shape, color, fill && shape != ShapeDrawing.ARROW, strokeWidth,
      tmpCenter[0] / canvas.getMeasuredWidth(), tmpCenter[1] / canvas.getMeasuredHeight(),
      half, halfHeight, canvas.getUprightRotation());
    state.addSimpleDrawing(drawing);
    state.trackSimpleDrawingAction(drawing);
    canvas.setSelection(drawing);
  }

  // Canvas callbacks

  @Override
  public void onSelectionChanged (PaintCanvasView view, @Nullable Object selection) {
    commitPendingChange();
    updateControlsForSelection(selection);
  }

  @Override
  public void onSelectionActivated (PaintCanvasView view, Object selection, boolean longPress) {
    if (selection instanceof TextEntity && !longPress) {
      startTextEditing((TextEntity) selection, false);
    } else {
      showLayerOptions(selection);
    }
  }

  @Override
  public void onTextTapped (PaintCanvasView view, TextEntity entity, int offset) {
    int length = input.getText() != null ? input.getText().length() : 0;
    input.setSelection(Math.max(0, Math.min(offset, length)));
    if (textEmojiShown) {
      setTextEmojiShown(false, true);
    } else {
      Keyboard.show(input);
    }
  }

  @Override
  public void onTextEditingOutsideTap (PaintCanvasView view) {
    finishTextEditing();
  }

  @Override
  public void onDrawingStateChanged (PaintCanvasView view, boolean isDrawing) {
    float alpha = isDrawing ? 0f : 1f;
    topBar.animate().alpha(alpha).setDuration(150).start();
    toolRow.animate().alpha(alpha).setDuration(150).start();
    sizeSlider.animate().alpha(alpha).setDuration(150).start();
  }

  // Layer options

  private void showLayerOptions (Object selection) {
    ViewController<?> controller = delegate.getPaintController();
    if (controller == null || state == null) {
      return;
    }
    List<Integer> ids = new ArrayList<>();
    List<String> titles = new ArrayList<>();
    List<Integer> icons = new ArrayList<>();
    List<Integer> colors = new ArrayList<>();
    String info;
    if (selection instanceof TextEntity) {
      info = Lang.getString(R.string.PaintLayerText, ((TextEntity) selection).text);
      addOption(ids, titles, icons, colors, R.id.paint_layer_edit, R.string.PaintLayerEdit, R.drawable.baseline_edit_24, false);
    } else if (selection instanceof MediaEntity) {
      info = Lang.getString(((MediaEntity) selection).kind == MediaEntity.KIND_PHOTO ? R.string.PaintLayerPhoto : R.string.PaintLayerSticker);
    } else if (selection instanceof ShapeDrawing) {
      ShapeDrawing shape = (ShapeDrawing) selection;
      info = Lang.getString(R.string.PaintLayerShape, Lang.getString(ShapeDrawing.getName(shape.shape)));
      if (shape.supportsFill()) {
        addOption(ids, titles, icons, colors, R.id.paint_layer_fill, shape.filled ? R.string.PaintShapeOutline : R.string.PaintShapeFill, R.drawable.baseline_format_color_fill_24, false);
      }
    } else {
      return;
    }
    addOption(ids, titles, icons, colors, R.id.paint_layer_duplicate, R.string.PaintLayerDuplicate, R.drawable.baseline_content_copy_24, false);
    if (selection instanceof PaintEntity && ((PaintEntity) selection).supportsMirror()) {
      addOption(ids, titles, icons, colors, R.id.paint_layer_flip, R.string.PaintLayerFlip, R.drawable.dot_baseline_flip_horizontal_24, false);
    }
    if (selection instanceof PaintEntity) {
      List<PaintEntity> entities = state.getEntities();
      if (entities.indexOf(selection) < entities.size() - 1) {
        addOption(ids, titles, icons, colors, R.id.paint_layer_front, R.string.PaintLayerToFront, R.drawable.baseline_keyboard_arrow_up_24, false);
      }
    }
    addOption(ids, titles, icons, colors, R.id.paint_layer_delete, R.string.PaintLayerDelete, R.drawable.baseline_delete_24, true);

    int[] idArray = toArray(ids), iconArray = toArray(icons), colorArray = toArray(colors);
    controller.showOptions(info, idArray, titles.toArray(new String[0]), colorArray, iconArray, new OptionDelegate() {
      @Override
      public boolean onOptionItemPressed (View optionItemView, int id) {
        performLayerAction(selection, id);
        return true;
      }
    }, delegate.getPaintTheme());
  }

  private static void addOption (List<Integer> ids, List<String> titles, List<Integer> icons, List<Integer> colors, int id, int title, int icon, boolean destructive) {
    ids.add(id);
    titles.add(Lang.getString(title));
    icons.add(icon);
    colors.add(destructive ? ViewController.OptionColor.RED : ViewController.OptionColor.NORMAL);
  }

  private static int[] toArray (List<Integer> list) {
    int[] result = new int[list.size()];
    for (int i = 0; i < result.length; i++) {
      result[i] = list.get(i);
    }
    return result;
  }

  private void performLayerAction (Object selection, int id) {
    if (state == null || canvas == null) {
      return;
    }
    if (id == R.id.paint_layer_edit && selection instanceof TextEntity) {
      startTextEditing((TextEntity) selection, false);
    } else if (id == R.id.paint_layer_fill && selection instanceof ShapeDrawing) {
      ShapeDrawing shape = (ShapeDrawing) selection;
      ShapeDrawing before = shape.copy();
      shape.filled = !shape.filled;
      state.trackShapeChange(shape, before);
    } else if (id == R.id.paint_layer_duplicate) {
      float offset = Screen.dp(24f) / canvas.getScreenScale();
      if (selection instanceof PaintEntity) {
        PaintEntity copy = ((PaintEntity) selection).copy();
        copy.id = 0;
        copy.centerX = Math.min(1f, copy.centerX + offset / canvas.getMeasuredWidth());
        copy.centerY = Math.min(1f, copy.centerY + offset / canvas.getMeasuredHeight());
        state.addEntity(copy);
        canvas.setSelection(copy);
      } else if (selection instanceof ShapeDrawing) {
        ShapeDrawing copy = ((ShapeDrawing) selection).copy();
        copy.centerX = Math.min(1f, copy.centerX + offset / canvas.getMeasuredWidth());
        copy.centerY = Math.min(1f, copy.centerY + offset / canvas.getMeasuredHeight());
        state.addSimpleDrawing(copy);
        state.trackSimpleDrawingAction(copy);
        canvas.setSelection(copy);
      }
    } else if (id == R.id.paint_layer_flip && selection instanceof PaintEntity) {
      PaintEntity entity = (PaintEntity) selection;
      PaintEntity before = entity.copy();
      entity.mirrored = !entity.mirrored;
      state.trackEntityChange(entity, before);
    } else if (id == R.id.paint_layer_front && selection instanceof PaintEntity) {
      state.bringEntityToFront((PaintEntity) selection);
    } else if (id == R.id.paint_layer_delete) {
      canvas.setSelection(null);
      if (selection instanceof PaintEntity) {
        state.removeEntity((PaintEntity) selection);
      } else if (selection instanceof PaintElement) {
        state.removeDrawingTracked((PaintElement) selection);
      }
    }
  }

  // Text

  /** Primary "Text" action: adds a text layer and starts editing it. */
  public void addText () {
    if (state == null || canvas == null || canvas.getMeasuredWidth() == 0 || canvas.getMeasuredHeight() == 0) {
      return;
    }
    if (editingText != null) {
      finishTextEditing();
    }
    closeAllPanels();
    int font = Settings.instance().pmc().getInt(KEY_TEXT_FONT, TextEntity.FONT_SANS);
    int style = Settings.instance().pmc().getInt(KEY_TEXT_STYLE, TextEntity.STYLE_FILLED);
    int align = Settings.instance().pmc().getInt(KEY_TEXT_ALIGN, TextEntity.ALIGN_CENTER);
    int color = Settings.instance().pmc().getInt(KEY_TEXT_COLOR, PaintBrush.COLOR_WHITE);
    if (font < 0 || font >= TextEntity.FONT_COUNT) {
      font = TextEntity.FONT_SANS;
    }
    if (style < 0 || style >= TextEntity.STYLE_COUNT) {
      style = TextEntity.STYLE_FILLED;
    }
    if (align < 0 || align >= TextEntity.ALIGN_COUNT) {
      align = TextEntity.ALIGN_CENTER;
    }
    float base = BrushStroke.getBase(canvas.getMeasuredWidth(), canvas.getMeasuredHeight());
    // Keep new text readable on screen regardless of the photo's resolution and zoom.
    float fontSize = Math.max(TextEntity.DEFAULT_FONT_SIZE, Screen.dp(28f) / canvas.getScreenScale() / base);
    fontSize = Math.min(fontSize, TEXT_MAX_SIZE);
    TextEntity entity = new TextEntity("", font, align, style, color, fontSize, TextEntity.DEFAULT_MAX_WIDTH);
    canvas.getVisibleCenter(tmpCenter);
    entity.centerX = tmpCenter[0] / canvas.getMeasuredWidth();
    entity.centerY = tmpCenter[1] / canvas.getMeasuredHeight();
    entity.rotation = canvas.getUprightRotation();
    canvas.setSelection(null);
    state.addEntity(entity);
    startTextEditing(entity, true);
  }

  private void startTextEditing (TextEntity entity, boolean isNew) {
    if (state == null || canvas == null) {
      return;
    }
    closeAllPanels();
    commitPendingChange();
    editingText = entity;
    editingIsNew = isNew;
    editingSnapshot = isNew ? null : (TextEntity) entity.copy();
    canvas.setSelection(null);
    canvas.setDrawingEnabled(false);
    canvas.setEditingText(entity);
    input.setText(toInputText(entity));
    input.setSelection(input.getText() != null ? input.getText().length() : 0);
    canvas.setCaretOffset(entity.text.length());

    toolRow.setVisibility(View.GONE);
    textBar.setVisibility(View.VISIBLE);
    textBar.setAlpha(1f);
    updateTextBar();
    updateTopBar();
    updateControlsForSelection(null);
    notifyBottomModeChanged();

    input.requestFocus();
    Keyboard.show(input);
    post(this::checkTextVisibility);
  }

  private void finishTextEditing () {
    TextEntity entity = editingText;
    if (entity == null) {
      return;
    }
    if (textEmojiShown) {
      setTextEmojiShown(false, false);
    }
    Keyboard.hide(input);
    input.clearFocus();
    TdApi.FormattedText finishedText = entity.hasPendingCustomEmoji() && input.getText() != null ? TD.toFormattedText(input.getText(), false) : null;
    editingText = null;
    if (finishedText != null) {
      unresolvedTexts.put(entity, finishedText);
    }
    if (canvas != null) {
      canvas.setEditingText(null);
      canvas.setDrawingEnabled(true);
    }
    if (state != null) {
      if (entity.isBlank()) {
        if (editingIsNew) {
          state.discardEntity(entity);
        } else {
          if (editingSnapshot != null) {
            entity.setContent(editingSnapshot);
            entity.invalidateLayout();
          }
          state.removeEntity(entity);
        }
      } else {
        if (!editingIsNew && editingSnapshot != null) {
          state.trackEntityChange(entity, editingSnapshot);
        }
        if (canvas != null) {
          canvas.setSelection(entity);
        }
      }
    }
    editingSnapshot = null;
    editingIsNew = false;

    textBar.setVisibility(View.GONE);
    toolRow.setVisibility(View.VISIBLE);
    updateTopBar();
    updateControlsForSelection(canvas != null ? canvas.getSelection() : null);
    contentOffset = 0f;
    delegate.setPaintContentOffset(0f, true);
    notifyBottomModeChanged();
  }

  private void clearEditingText () {
    if (editingText != null) {
      input.setText("");
    }
  }

  private void updateTextBar () {
    TextEntity text = editingText;
    if (text == null) {
      return;
    }
    alignButton.setAlign(text.align);
    alignButton.setContentDescription(Lang.getString(TextEntity.getAlignName(text.align)));
    styleButton.setTextStyle(text.style);
    styleButton.setContentDescription(Lang.getString(TextEntity.getStyleName(text.style)));
    fontButton.setText(Lang.getString(TextEntity.getFontName(text.font)));
    fontButton.setTypeface(TextEntity.getTypeface(text.font));
    fontButton.setContentDescription(Lang.getString(R.string.PaintTextFont) + ": " + Lang.getString(TextEntity.getFontName(text.font)));
    textColorButton.setColorButton(text.color);
    emojiButton.setIcon(textEmojiShown ? R.drawable.baseline_keyboard_24 : R.drawable.baseline_emoticon_outline_24);
    emojiButton.setContentDescription(Lang.getString(textEmojiShown ? R.string.PaintTextKeyboard : R.string.PaintTextEmoji));
  }

  private void onTextChanged () {
    if (editingText != null) {
      editingText.invalidateLayout();
      if (state != null) {
        state.notifySimpleDrawingChanged();
      }
      updateTextBar();
      post(this::checkTextVisibility);
    }
  }

  private void cycleTextAlign () {
    if (editingText != null) {
      editingText.align = (editingText.align + 1) % TextEntity.ALIGN_COUNT;
      Settings.instance().pmc().putInt(KEY_TEXT_ALIGN, editingText.align);
      onTextChanged();
    }
  }

  private void cycleTextStyle () {
    if (editingText != null) {
      editingText.style = (editingText.style + 1) % TextEntity.STYLE_COUNT;
      Settings.instance().pmc().putInt(KEY_TEXT_STYLE, editingText.style);
      onTextChanged();
    }
  }

  private void setTextFont (int font) {
    if (editingText != null) {
      editingText.font = font;
      Settings.instance().pmc().putInt(KEY_TEXT_FONT, font);
      onTextChanged();
    }
  }

  private void toggleTextEmoji () {
    setTextEmojiShown(!textEmojiShown, true);
  }

  private void setTextEmojiShown (boolean shown, boolean restoreKeyboard) {
    if (shown == textEmojiShown) {
      return;
    }
    if (shown) {
      if (textEmojiLayout == null) {
        ViewController<?> controller = delegate.getPaintController();
        if (controller == null) {
          return;
        }
        textEmojiWrap = new ThemedFrameLayout(getContext(), delegate.getPaintTheme());
        textEmojiWrap.setClickable(true);
        textEmojiWrap.runInTheme(() -> createTextEmojiLayout(controller));
        addView(textEmojiWrap, indexOfChild(scrim), new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, getEmojiPanelHeight(), Gravity.BOTTOM));
      }
      if (keyboardVisible) {
        // Swap the keyboard for the panel of the same height in one frame, like the message input.
        awaitKeyboardState(KEYBOARD_AWAITING_HIDE);
      }
      Keyboard.hide(input);
      textEmojiWrap.setVisibility(View.VISIBLE);
      if (!keyboardVisible) {
        slideUp(textEmojiWrap, getEmojiPanelHeight());
        slideUp(textBar, getEmojiPanelHeight());
      }
    } else {
      if (textEmojiWrap != null) {
        textEmojiWrap.setVisibility(View.GONE);
      }
      if (restoreKeyboard && editingText != null) {
        awaitKeyboardState(KEYBOARD_AWAITING_SHOW);
        Keyboard.show(input);
      }
    }
    textEmojiShown = shown;
    updateBottomPositions();
    updateTextBar();
    post(this::checkTextVisibility);
  }

  private static void slideUp (View view, int distance) {
    view.animate().cancel();
    view.setTranslationY(distance);
    view.animate().translationY(0f).setDuration(200L).setInterpolator(AnimatorUtils.DECELERATE_INTERPOLATOR).start();
  }

  private void createTextEmojiLayout (ViewController<?> controller) {
    textEmojiLayout = new EmojiLayout(getContext());
    // Emoji become part of the image, like profile photo stickers, so every pack is usable.
    textEmojiLayout.setAllowPremiumFeatures(true);
    textEmojiLayout.initWithMediasEnabled(controller, false, new EmojiLayout.Listener() {
      @Override
      public void onEnterEmoji (String emoji) {
        insertText(emoji);
      }

      @Override
      public void onEnterCustomEmoji (TGStickerObj sticker) {
        insertCustomEmoji(sticker.getSticker());
      }

      @Override
      public void onDeleteEmoji () {
        input.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL));
        input.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DEL));
      }

      @Override
      public boolean isEmojiInputEmpty () {
        return input.getText() == null || input.getText().length() == 0;
      }
    }, controller, false);
    textEmojiLayout.setBackgroundColor(Theme.getColor(ColorId.filling));
    textEmojiWrap.addView(textEmojiLayout, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
  }

  // Keyboard and emoji panel swap

  private static final int KEYBOARD_NONE = 0;
  private static final int KEYBOARD_AWAITING_SHOW = 1;
  private static final int KEYBOARD_AWAITING_HIDE = 2;
  private static final long KEYBOARD_TRANSITION_TIMEOUT_MS = 250L;

  private boolean keyboardVisible;
  private int keyboardState = KEYBOARD_NONE;
  private long keyboardTransitionDeadline;

  /** Holds frames until the keyboard opens or closes, so the window never shows both or neither. */
  private final ViewTreeObserver.OnPreDrawListener keyboardTransitionListener = () -> {
    if (keyboardState != KEYBOARD_NONE) {
      if (SystemClock.uptimeMillis() >= keyboardTransitionDeadline) {
        cancelKeyboardTransition();
        return true;
      }
      return false;
    }
    return true;
  };

  private void awaitKeyboardState (int state) {
    if (!ViewCompat.isAttachedToWindow(this)) {
      return;
    }
    keyboardState = state;
    keyboardTransitionDeadline = SystemClock.uptimeMillis() + KEYBOARD_TRANSITION_TIMEOUT_MS;
    UI.getContext(getContext()).getRootView().skipNextImeAnimation(KEYBOARD_TRANSITION_TIMEOUT_MS);
  }

  private void cancelKeyboardTransition () {
    if (keyboardState != KEYBOARD_NONE) {
      keyboardState = KEYBOARD_NONE;
      keyboardTransitionDeadline = 0;
      requestLayout();
    }
  }

  public void onKeyboardStateChanged (boolean visible) {
    keyboardVisible = visible;
    if ((keyboardState == KEYBOARD_AWAITING_SHOW && visible) ||
      (keyboardState == KEYBOARD_AWAITING_HIDE && !visible)) {
      cancelKeyboardTransition();
    }
  }

  @Override
  protected void onAttachedToWindow () {
    super.onAttachedToWindow();
    getViewTreeObserver().addOnPreDrawListener(keyboardTransitionListener);
  }

  @Override
  protected void onDetachedFromWindow () {
    super.onDetachedFromWindow();
    keyboardState = KEYBOARD_NONE;
    getViewTreeObserver().removeOnPreDrawListener(keyboardTransitionListener);
  }

  // Custom emoji in text

  /** Images of custom emoji used in this session, by custom emoji identifier. */
  private final java.util.Map<Long, MediaEntity> customEmojiImages = new java.util.HashMap<>();
  private final java.util.Set<Long> pendingCustomEmoji = new java.util.HashSet<>();

  private static long getCustomEmojiId (@Nullable TdApi.Sticker sticker) {
    return sticker != null && sticker.fullType instanceof TdApi.StickerFullTypeCustomEmoji ?
      ((TdApi.StickerFullTypeCustomEmoji) sticker.fullType).customEmojiId : 0;
  }

  private void insertCustomEmoji (@Nullable TdApi.Sticker sticker) {
    long customEmojiId = getCustomEmojiId(sticker);
    Tdlib tdlib = input.tdlib();
    String emoji = sticker != null ? TD.stickerEmoji(sticker) : null;
    if (customEmojiId == 0 || tdlib == null || StringUtils.isEmpty(emoji)) {
      if (!StringUtils.isEmpty(emoji)) {
        insertText(emoji);
      }
      return;
    }
    importCustomEmoji(tdlib, customEmojiId, sticker);
    SpannableString text = new SpannableString(emoji);
    EmojiSpan span = Emoji.instance().newCustomSpan(emoji, null, input, tdlib, customEmojiId);
    if (span != null) {
      text.setSpan(span, 0, text.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    insertText(text);
  }

  /** Text for the input with custom emoji spans, so they survive editing. */
  private CharSequence toInputText (TextEntity entity) {
    Tdlib tdlib = input.tdlib();
    // A text finished while its emoji were loading keeps them as custom emoji when edited again.
    TdApi.FormattedText unresolved = unresolvedTexts.remove(entity);
    if ((!entity.hasCustomEmoji() && unresolved == null) || tdlib == null) {
      return entity.text;
    }
    SpannableStringBuilder b = new SpannableStringBuilder(entity.text);
    if (unresolved != null && StringUtils.equalsOrBothEmpty(unresolved.text, entity.text) && unresolved.entities != null) {
      for (TdApi.TextEntity textEntity : unresolved.entities) {
        if (textEntity.type.getConstructor() == TdApi.TextEntityTypeCustomEmoji.CONSTRUCTOR) {
          setCustomEmojiSpan(b, entity.text, textEntity.offset, textEntity.length, ((TdApi.TextEntityTypeCustomEmoji) textEntity.type).customEmojiId, tdlib);
        }
      }
      return b;
    }
    for (TextEntity.CustomEmoji emoji : entity.getCustomEmoji()) {
      customEmojiImages.put(emoji.customEmojiId, emoji.image);
      setCustomEmojiSpan(b, entity.text, emoji.offset, emoji.length, emoji.customEmojiId, tdlib);
    }
    return b;
  }

  private void setCustomEmojiSpan (SpannableStringBuilder b, String text, int offset, int length, long customEmojiId, Tdlib tdlib) {
    int end = offset + length;
    if (offset < 0 || end > text.length()) {
      return;
    }
    EmojiSpan span = Emoji.instance().newCustomSpan(text.substring(offset, end), null, input, tdlib, customEmojiId);
    if (span != null) {
      b.setSpan(span, offset, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
  }

  /** Copies the input into the edited layer, importing images of new custom emoji. */
  private void syncEditingText () {
    TextEntity entity = editingText;
    Editable editable = input.getText();
    if (entity == null || state == null || editable == null) {
      return;
    }
    String text = editable.toString();
    boolean textChanged = !text.equals(entity.text);
    if (textChanged) {
      entity.text = text;
    }
    TdApi.FormattedText formatted = TD.toFormattedText(editable, false);
    if (applyCustomEmoji(entity, formatted, input.tdlib()) || textChanged) {
      state.notifySimpleDrawingChanged();
      post(this::checkTextVisibility);
    }
  }

  /**
   * Texts finished while some of their custom emoji were still loading, with the entities that
   * place them. They get the images once these arrive.
   */
  private final java.util.Map<TextEntity, TdApi.FormattedText> unresolvedTexts = new java.util.HashMap<>();

  /** Applies the custom emoji of {@code formatted} to the text; returns whether they changed. */
  private boolean applyCustomEmoji (TextEntity entity, @Nullable TdApi.FormattedText formatted, @Nullable Tdlib tdlib) {
    String text = entity.text != null ? entity.text : "";
    List<TextEntity.CustomEmoji> customEmoji = new ArrayList<>();
    List<int[]> pendingRanges = new ArrayList<>();
    if (formatted != null && formatted.entities != null && StringUtils.equalsOrBothEmpty(formatted.text, text)) {
      for (TdApi.TextEntity textEntity : formatted.entities) {
        if (textEntity.type.getConstructor() != TdApi.TextEntityTypeCustomEmoji.CONSTRUCTOR) {
          continue;
        }
        long customEmojiId = ((TdApi.TextEntityTypeCustomEmoji) textEntity.type).customEmojiId;
        MediaEntity image = customEmojiImages.get(customEmojiId);
        if (image != null) {
          customEmoji.add(new TextEntity.CustomEmoji(textEntity.offset, textEntity.length, customEmojiId, image));
        } else {
          // Shown as a loading placeholder, never as its plain emoji, until the image is ready.
          pendingRanges.add(new int[] {textEntity.offset, textEntity.length});
          if (tdlib != null) {
            importCustomEmoji(tdlib, customEmojiId, null);
          }
        }
      }
    }
    TextEntity probe = new TextEntity(text, entity.font, entity.align, entity.style, entity.color, entity.fontSize, entity.maxWidth);
    probe.setCustomEmoji(customEmoji);
    boolean changed = false;
    if (!pendingRanges.isEmpty() || entity.hasPendingCustomEmoji()) {
      entity.setPendingCustomEmoji(pendingRanges);
      changed = true;
    }
    if (!sameCustomEmoji(probe.getCustomEmoji(), entity.getCustomEmoji())) {
      entity.setCustomEmoji(probe.getCustomEmoji());
      changed = true;
    }
    if (entity.hasPendingCustomEmoji()) {
      if (entity != editingText && formatted != null) {
        unresolvedTexts.put(entity, formatted);
      }
      schedulePendingEmojiRedraw();
    } else {
      unresolvedTexts.remove(entity);
    }
    return changed;
  }

  /** Called when the image of a custom emoji arrives. */
  private void onCustomEmojiImported () {
    syncEditingText();
    if (unresolvedTexts.isEmpty() || state == null) {
      return;
    }
    boolean changed = false;
    for (java.util.Map.Entry<TextEntity, TdApi.FormattedText> entry : new ArrayList<>(unresolvedTexts.entrySet())) {
      changed |= applyCustomEmoji(entry.getKey(), entry.getValue(), null);
    }
    if (changed) {
      state.notifySimpleDrawingChanged();
    }
  }

  private boolean hasPendingCustomEmoji () {
    return (editingText != null && editingText.hasPendingCustomEmoji()) || !unresolvedTexts.isEmpty();
  }

  private boolean pendingEmojiRedrawScheduled;

  private final Runnable pendingEmojiRedraw = () -> {
    pendingEmojiRedrawScheduled = false;
    if (hasPendingCustomEmoji() && state != null) {
      state.requestRedraw();
      schedulePendingEmojiRedraw();
    }
  };

  /** Keeps placeholders of loading custom emoji pulsing. */
  private void schedulePendingEmojiRedraw () {
    if (!pendingEmojiRedrawScheduled && hasPendingCustomEmoji()) {
      pendingEmojiRedrawScheduled = true;
      postOnAnimation(pendingEmojiRedraw);
    }
  }

  private static boolean sameCustomEmoji (List<TextEntity.CustomEmoji> a, List<TextEntity.CustomEmoji> b) {
    if (a.size() != b.size()) {
      return false;
    }
    for (int i = 0; i < a.size(); i++) {
      TextEntity.CustomEmoji x = a.get(i), y = b.get(i);
      if (x.offset != y.offset || x.length != y.length || x.customEmojiId != y.customEmojiId || x.image != y.image) {
        return false;
      }
    }
    return true;
  }

  /** Stores the image of a custom emoji, like an emoji layer, then refreshes the edited text. */
  private void importCustomEmoji (Tdlib tdlib, long customEmojiId, @Nullable TdApi.Sticker sticker) {
    if (customEmojiImages.containsKey(customEmojiId) || !pendingCustomEmoji.add(customEmojiId)) {
      return;
    }
    final PaintState targetState = state;
    PaintLayerImporter.Callback callback = image -> {
      pendingCustomEmoji.remove(customEmojiId);
      if (image == null) {
        return;
      }
      List<String> assets = image.getAssetNames();
      sessionAssets.addAll(assets);
      if (state != targetState) {
        for (String asset : assets) {
          PaintAssets.delete(asset);
        }
        sessionAssets.removeAll(assets);
        return;
      }
      customEmojiImages.put(customEmojiId, image);
      onCustomEmojiImported();
    };
    if (sticker != null) {
      PaintLayerImporter.importSticker(tdlib, sticker, true, null, callback);
      return;
    }
    tdlib.send(new TdApi.GetCustomEmojiStickers(new long[] {customEmojiId}), (result, error) -> {
      if (result != null && result.stickers.length > 0) {
        PaintLayerImporter.importSticker(tdlib, result.stickers[0], true, null, callback);
      } else {
        UI.post(() -> pendingCustomEmoji.remove(customEmojiId));
      }
    });
  }

  private void insertText (CharSequence text) {
    Editable editable = input.getText();
    if (editable == null) {
      return;
    }
    int start = Math.max(0, Math.min(input.getSelectionStart(), editable.length()));
    int end = Math.max(0, Math.min(input.getSelectionEnd(), editable.length()));
    editable.replace(Math.min(start, end), Math.max(start, end), text);
    input.setSelection(Math.min(start, end) + text.length());
  }

  private static int getEmojiPanelHeight () {
    return Math.max(Keyboard.getSize(), Screen.dp(260f));
  }

  private int getBottomControlsOffset () {
    return textEmojiShown && textEmojiWrap != null ? getEmojiPanelHeight() : 0;
  }

  private void updateBottomPositions () {
    int offset = getBottomControlsOffset();
    Views.setBottomMargin(textBar, offset + Screen.dp(8f));
    Views.setBottomMargin(toolRow, Screen.dp(8f));
  }

  @Override
  protected void onLayout (boolean changed, int left, int top, int right, int bottom) {
    updateSizeSliderOffset();
    super.onLayout(changed, left, top, right, bottom);
    if (editingText != null && changed) {
      post(this::checkTextVisibility);
    }
  }

  private final int[] location = new int[2];
  private final android.graphics.RectF textBounds = new android.graphics.RectF();
  private float contentOffset;

  /** Keeps the edited text between the top bar and the text toolbar as the keyboard changes. */
  private void checkTextVisibility () {
    if (editingText == null || canvas == null || canvas.getMeasuredWidth() == 0) {
      return;
    }
    editingText.getBounds(textBounds, canvas.getMeasuredWidth(), canvas.getMeasuredHeight());
    // Map the bottom of the text to screen coordinates through the canvas matrix chain.
    float[] point = {textBounds.centerX(), textBounds.bottom};
    float[] topPoint = {textBounds.centerX(), textBounds.top};
    mapToScreen(canvas, point);
    mapToScreen(canvas, topPoint);
    float currentOffset = delegate.getPaintContentOffset();
    float textBottom = Math.max(point[1], topPoint[1]) - currentOffset;
    float textTop = Math.min(point[1], topPoint[1]) - currentOffset;
    getLocationInWindow(location);
    float limit = location[1] + textBar.getTop() - Screen.dp(12f);
    float minTop = location[1] + topBar.getBottom() + Screen.dp(8f);
    float offset = 0f;
    if (textBottom > limit) {
      offset = limit - textBottom;
      if (textTop + offset < minTop) {
        offset = Math.min(0f, minTop - textTop);
      }
    }
    if (contentOffset != offset) {
      contentOffset = offset;
      delegate.setPaintContentOffset(offset, true);
    }
  }

  private static void mapToScreen (View view, float[] point) {
    view.getMatrix().mapPoints(point);
    point[0] += view.getLeft();
    point[1] += view.getTop();
    android.view.ViewParent parent = view.getParent();
    while (parent instanceof View) {
      View parentView = (View) parent;
      point[0] -= parentView.getScrollX();
      point[1] -= parentView.getScrollY();
      parentView.getMatrix().mapPoints(point);
      point[0] += parentView.getLeft();
      point[1] += parentView.getTop();
      parent = parentView.getParent();
    }
  }

  // Stickers

  /** Primary "Sticker" action: opens the emoji, sticker and GIF sheet. */
  public void openStickers () {
    if (editingText != null) {
      finishTextEditing();
    }
    if (stickerSheet != null && stickerSheet.getVisibility() == View.VISIBLE) {
      closeTopPanel();
      return;
    }
    closeAllPanels();
    ViewController<?> controller = delegate.getPaintController();
    if (controller == null) {
      return;
    }
    if (stickerSheet == null) {
      stickerSheet = new ThemedFrameLayout(getContext(), delegate.getPaintTheme());
      stickerSheet.setClickable(true);
      stickerSheet.runInTheme(() -> createStickerSheet(controller));
      addView(stickerSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, getStickerSheetHeight(), Gravity.BOTTOM));
    } else {
      stickerSheet.setVisibility(View.VISIBLE);
    }
    slideUp(stickerSheet, getStickerSheetHeight());
    updateStickerSheetHeight();
    updateScrim();
    notifyBottomModeChanged();
  }

  private void createStickerSheet (ViewController<?> controller) {
    // The sheet is drawn in the editor theme, over the dark media.
    stickerSheet.setBackgroundColor(Theme.getColor(ColorId.filling));

    TextView photoButton = new TextView(getContext());
    photoButton.setText(Lang.getString(R.string.PaintPhotoLayer));
    photoButton.setTextColor(Theme.getColor(ColorId.text));
    photoButton.setTextSize(15f);
    photoButton.setGravity(Gravity.CENTER_VERTICAL);
    photoButton.setCompoundDrawablePadding(Screen.dp(16f));
    android.graphics.drawable.Drawable icon = Drawables.get(getResources(), R.drawable.baseline_image_24).mutate();
    icon.setColorFilter(new android.graphics.PorterDuffColorFilter(Theme.getColor(ColorId.icon), android.graphics.PorterDuff.Mode.SRC_IN));
    if (Lang.rtl()) {
      photoButton.setCompoundDrawablesWithIntrinsicBounds(null, null, icon, null);
    } else {
      photoButton.setCompoundDrawablesWithIntrinsicBounds(icon, null, null, null);
    }
    photoButton.setPadding(Screen.dp(16f), 0, Screen.dp(16f), 0);
    RippleSupport.setSimpleWhiteBackground(photoButton, controller);
    Views.setClickable(photoButton);
    photoButton.setOnClickListener(v -> pickPhoto());
    stickerSheet.addView(photoButton, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, PHOTO_ROW_HEIGHT, Gravity.TOP));

    stickerLayout = new EmojiLayout(getContext());
    // Emoji become part of the image, like profile photo stickers, so every pack is usable.
    stickerLayout.setAllowPremiumFeatures(true);
    stickerLayout.initWithMediasEnabled(controller, true, new EmojiLayout.Listener() {
      @Override
      public void onEnterEmoji (String emoji) {
        closeStickerSheet();
        importLayer(callback -> PaintLayerImporter.importEmoji(controller.tdlib(), emoji, callback), false);
      }

      @Override
      public void onEnterCustomEmoji (TGStickerObj sticker) {
        TdApi.Sticker value = sticker.getSticker();
        if (value != null) {
          closeStickerSheet();
          importLayer(callback -> PaintLayerImporter.importSticker(controller.tdlib(), value, true, sticker.getFoundByEmoji(), callback), sticker.isAnimated());
        }
      }

      @Override
      public boolean onSendSticker (@Nullable View view, TGStickerObj sticker, TdApi.MessageSendOptions sendOptions) {
        TdApi.Sticker value = sticker.getSticker();
        if (value == null) {
          return false;
        }
        closeStickerSheet();
        importLayer(callback -> PaintLayerImporter.importSticker(controller.tdlib(), value, sticker.isCustomEmoji(), sticker.getFoundByEmoji(), callback), sticker.isAnimated());
        return true;
      }

      @Override
      public boolean onSendGIF (@Nullable View view, TdApi.Animation animation) {
        closeStickerSheet();
        importLayer(callback -> PaintLayerImporter.importAnimation(controller.tdlib(), animation, callback), true);
        return true;
      }

      @Override
      public boolean allowSendFromPreview () {
        return false;
      }

      @Override
      public boolean allowEmojiSearch (EmojiLayout layout) {
        return true;
      }

      @Override
      public void onEmojiSearchStateChanged (EmojiLayout layout, boolean isSearching) {
        post(PhotoPaintHost.this::updateStickerSheetHeight);
      }
    }, controller, false);
    stickerLayout.setExtraBottomInset(extraBottomInset, extraBottomInsetWithoutIme);
    LayoutParams params = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    params.topMargin = PHOTO_ROW_HEIGHT;
    stickerSheet.addView(stickerLayout, params);
    stickerLayout.setBackgroundColor(Theme.getColor(ColorId.filling));
  }

  private static final int PHOTO_ROW_HEIGHT = Screen.dp(52f);

  private boolean isStickerSheetVisible () {
    return stickerSheet != null && stickerSheet.getVisibility() == View.VISIBLE;
  }

  private void closeStickerSheet () {
    if (isStickerSheetVisible()) {
      if (stickerLayout != null && stickerLayout.isInSearchMode()) {
        stickerLayout.closeSearch(false);
      }
      stickerSheet.setVisibility(View.GONE);
      updateScrim();
      notifyBottomModeChanged();
    }
  }

  private int extraBottomInset, extraBottomInsetWithoutIme;

  /**
   * Bottom insets of the window, including and excluding the keyboard. The sticker sheet extends
   * behind them like the message keyboard does, so its search field can stay above the keyboard.
   */
  public void setBottomInsets (int extraBottomInset, int extraBottomInsetWithoutIme) {
    if (this.extraBottomInset != extraBottomInset || this.extraBottomInsetWithoutIme != extraBottomInsetWithoutIme) {
      this.extraBottomInset = extraBottomInset;
      this.extraBottomInsetWithoutIme = extraBottomInsetWithoutIme;
      if (stickerLayout != null) {
        stickerLayout.setExtraBottomInset(extraBottomInset, extraBottomInsetWithoutIme);
      }
      updateStickerSheetHeight();
    }
  }

  /**
   * The slider is centered in this view, whose bottom margin changes with the keyboard and the
   * edit buttons. Shift it to where it sits above the edit buttons without a keyboard, so it does
   * not move. Run from layout, so it changes in the same frame as the margin.
   */
  private void updateSizeSliderOffset () {
    ViewGroup.LayoutParams params = getLayoutParams();
    if (!(params instanceof MarginLayoutParams)) {
      sizeSlider.setTranslationY(0f);
      return;
    }
    int baseMargin = Screen.dp(56f) + extraBottomInsetWithoutIme;
    int margin = ((MarginLayoutParams) params).bottomMargin;
    sizeSlider.setTranslationY((margin - baseMargin) / 2f);
  }

  private void updateStickerSheetHeight () {
    if (stickerSheet != null) {
      Views.setLayoutHeight(stickerSheet, getStickerSheetHeight());
    }
  }

  private int getStickerSheetBaseHeight () {
    return Math.max(Keyboard.getSize(), Screen.dp(300f));
  }

  private int getStickerSheetHeight () {
    int panelHeight = getStickerSheetBaseHeight();
    if (stickerLayout != null) {
      panelHeight = stickerLayout.getSearchPanelHeight(panelHeight, Math.max(0, extraBottomInset - extraBottomInsetWithoutIme));
    }
    int height = PHOTO_ROW_HEIGHT + panelHeight + extraBottomInset;
    int available = getMeasuredHeight() > 0 ? getMeasuredHeight() - topInset - Screen.dp(56f) : Screen.currentHeight() - topInset - Screen.dp(56f);
    return Math.max(Screen.dp(200f), Math.min(available, height));
  }

  public static final int BOTTOM_ABOVE_CONTROLS = 0;
  public static final int BOTTOM_ABOVE_INSETS = 1;
  public static final int BOTTOM_FULL = 2;

  /** How far down the controls reach: above the edit buttons, above the insets, or to the window bottom. */
  public int getBottomMode () {
    if (isStickerSheetVisible()) {
      return BOTTOM_FULL;
    }
    if (editingText != null) {
      return BOTTOM_ABOVE_INSETS;
    }
    return BOTTOM_ABOVE_CONTROLS;
  }

  private int lastBottomMode = BOTTOM_ABOVE_CONTROLS;

  private void notifyBottomModeChanged () {
    int mode = getBottomMode();
    if (lastBottomMode != mode) {
      lastBottomMode = mode;
      delegate.onPaintBottomModeChanged(this);
    }
  }

  private interface ImportTask {
    void run (PaintLayerImporter.Callback callback);
  }

  private static final long LAYER_LOADING_DELAY_MS = 700;

  private final Runnable showLayerLoading = () -> {
    if (importsInProgress > 0) {
      UI.showToast(R.string.PaintLayerLoading, Toast.LENGTH_SHORT);
    }
  };

  private void importLayer (ImportTask task, boolean animated) {
    final PaintState targetState = state;
    if (targetState == null) {
      return;
    }
    importsInProgress++;
    if (importsInProgress == 1) {
      // Most layers are ready almost at once; only mention slow ones, such as downloads.
      postDelayed(showLayerLoading, LAYER_LOADING_DELAY_MS);
    }
    task.run(entity -> {
      importsInProgress--;
      if (importsInProgress == 0) {
        removeCallbacks(showLayerLoading);
      }
      if (entity == null) {
        UI.showToast(R.string.PaintLayerFailed, Toast.LENGTH_SHORT);
        return;
      }
      List<String> assets = entity.getAssetNames();
      sessionAssets.addAll(assets);
      if (state != targetState || canvas == null || canvas.getMeasuredWidth() == 0) {
        // The editor was closed meanwhile.
        for (String asset : assets) {
          PaintAssets.delete(asset);
        }
        sessionAssets.removeAll(assets);
        return;
      }
      canvas.getVisibleCenter(tmpCenter);
      entity.centerX = tmpCenter[0] / canvas.getMeasuredWidth();
      entity.centerY = tmpCenter[1] / canvas.getMeasuredHeight();
      entity.rotation = canvas.getUprightRotation();
      // Keep the initial on-screen size independent of the photo's resolution.
      float base = BrushStroke.getBase(canvas.getMeasuredWidth(), canvas.getMeasuredHeight());
      float onScreen = entity.getScaledWidth(base) * canvas.getScreenScale();
      float desired = Math.min(Screen.dp(180f), Screen.currentWidth() * .5f);
      if (onScreen > 0) {
        entity.scale = Math.max(.1f, Math.min(20f, desired / onScreen));
      }
      state.addEntity(entity);
      canvas.setSelection(entity);
      if (animated && (!entity.isAnimated() || !AnimatedPhotoGen.isSupported())) {
        UI.showToast(R.string.PaintAnimatedLayerStill, Toast.LENGTH_SHORT);
      }
    });
  }

  private void pickPhoto () {
    closeStickerSheet();
    Context context = getContext();
    if (!(context instanceof BaseActivity)) {
      return;
    }
    BaseActivity activity = (BaseActivity) context;
    Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
    intent.setType("image/*");
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    try {
      pickRequestCode = activity.registerWebAppActivityResultHandler(this);
      activity.startActivityForResult(intent, pickRequestCode);
    } catch (Throwable t) {
      if (pickRequestCode != 0) {
        activity.removeActivityResultHandler(pickRequestCode, this);
        pickRequestCode = 0;
      }
      UI.showToast(R.string.PaintLayerFailed, Toast.LENGTH_SHORT);
    }
  }

  @Override
  public void onActivityResult (int requestCode, int resultCode, Intent data) {
    if (requestCode != pickRequestCode) {
      return;
    }
    pickRequestCode = 0;
    if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
      return;
    }
    Uri uri = data.getData();
    importLayer(callback -> PaintLayerImporter.importPhoto(getContext().getContentResolver(), uri, callback), false);
  }
}
