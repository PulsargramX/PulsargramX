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
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.N;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.component.chat.EmojiToneHelper;
import org.thunderdog.challegram.component.chat.EmojiView;
import org.thunderdog.challegram.component.emoji.MediaStickersAdapter;
import org.thunderdog.challegram.component.sticker.StickerSmallView;
import org.thunderdog.challegram.component.sticker.TGStickerObj;
import org.thunderdog.challegram.config.Config;
import org.thunderdog.challegram.core.Background;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.data.TGDefaultEmoji;
import org.thunderdog.challegram.data.TGStickerSetInfo;
import org.thunderdog.challegram.emoji.Emoji;
import org.thunderdog.challegram.emoji.RecentEmoji;
import org.thunderdog.challegram.loader.gif.GifFile;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.telegram.EmojiMediaType;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibUi;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Fonts;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.tool.Views;
import org.thunderdog.challegram.v.CustomRecyclerView;
import org.thunderdog.challegram.v.RtlGridLayoutManager;
import org.thunderdog.challegram.widget.EmojiLayout;
import org.thunderdog.challegram.widget.NoScrollTextView;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.StringUtils;
import me.vkryl.core.collection.LongSet;
import me.vkryl.core.lambda.CancellableRunnable;
import me.vkryl.core.lambda.Destroyable;
import tgx.td.Td;

/**
 * Searches emoji or stickers inside {@link EmojiLayout}.
 *
 * Emoji are found by keyword through the local suggestion dictionary and TDLib emoji keywords,
 * followed by custom emoji when they can be used. Stickers are found by the emoji assigned to
 * them, by keyword, by set title and by set name or link.
 */
public class EmojiLayoutSearch implements StickerSmallView.StickerMovementCallback, EmojiSearchHeaderView.Callback, Destroyable {
  @Retention(RetentionPolicy.SOURCE)
  @IntDef({Mode.NONE, Mode.EMOJI, Mode.STICKERS})
  public @interface Mode {
    int NONE = 0, EMOJI = 1, STICKERS = 2;
  }

  public interface Delegate {
    void onSearchCloseRequested ();
    void onSearchInputFocusChanged (boolean hasFocus);
    void onSearchSubmitted ();
    void onSearchEmojiSelected (String emoji);
    void onSearchCustomEmojiSelected (TGStickerObj sticker);
    boolean onSearchStickerClick (StickerSmallView view, View clickView, @Nullable TGStickerSetInfo stickerSet, TGStickerObj sticker, boolean isMenuClick, TdApi.MessageSendOptions sendOptions);
    void onSearchInteracted (@EmojiMediaType int mediaType, boolean interactionFinished);
    long getSearchOutputChatId ();
    boolean allowCustomEmojiSearch ();
    @Nullable EmojiToneHelper.Delegate getSearchToneDelegate ();
    default boolean allowSendFromPreview () { return true; }
  }

  private static final int STICKER_LIMIT = 100;
  private static final int STICKER_SET_LIMIT = 50;
  private static final long TYPING_DELAY_MS = 300L;

  private final ViewController<?> context;
  private final Tdlib tdlib;
  private final Delegate delegate;

  private final EmojiSearchHeaderView headerView;
  private final FrameLayoutFix contentView;
  private final CustomRecyclerView recyclerView;
  private final RtlGridLayoutManager manager;
  private final TextView emptyView;

  private final MediaStickersAdapter emojiAdapter;
  private final MediaStickersAdapter stickersAdapter;
  private final EmojiToneHelper toneHelper;

  private @Mode int mode = Mode.NONE;
  private int spanCount = 8;

  private int searchId;
  private @Nullable SearchState displayedState;
  private @Nullable CancellableRunnable scheduledSearch;
  private final ArrayList<TGStickerSetInfo> displayedSets = new ArrayList<>();
  private final Emoji.EmojiChangeListener toneListener = new Emoji.EmojiChangeListener() {
    @Override
    public void moveEmoji (int oldIndex, int newIndex) { }

    @Override
    public void addEmoji (int newIndex, RecentEmoji emoji) { }

    @Override
    public void removeEmoji (int oldIndex, RecentEmoji emoji) { }

    @Override
    public void replaceEmoji (int newIndex, RecentEmoji emoji) { }

    @Override
    public void onToneChanged (@Nullable String newDefaultTone) {
      refreshEmojiTones();
    }

    @Override
    public void onCustomToneApplied (String emoji, @Nullable String newTone, @Nullable String[] newOtherTones) {
      refreshEmojiTones();
    }
  };
  private boolean listeningToTones;

  public EmojiLayoutSearch (Context context, ViewController<?> controller, @Nullable ViewController<?> themeProvider, Delegate delegate) {
    this.context = controller;
    this.tdlib = controller.tdlib();
    this.delegate = delegate;

    headerView = new EmojiSearchHeaderView(context, controller, themeProvider, this);
    headerView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

    toneHelper = new EmojiToneHelper(context, delegate.getSearchToneDelegate(), tdlib, themeProvider);
    toneHelper.setOnCustomEmojiSelectedListener(delegate::onSearchCustomEmojiSelected);

    emojiAdapter = new MediaStickersAdapter(controller, this, false, themeProvider, null, false, toneHelper);
    emojiAdapter.setClassicEmojiClickListener(this::onClassicEmojiClick);
    emojiAdapter.setRepaintingColorId(ColorId.text);
    stickersAdapter = new MediaStickersAdapter(controller, this, false, themeProvider);

    manager = new RtlGridLayoutManager(context, spanCount).setAlignOnly(true);
    manager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
      @Override
      public int getSpanSize (int position) {
        MediaStickersAdapter adapter = currentAdapter();
        if (adapter == null || position < 0 || position >= adapter.getItemCount()) {
          return spanCount;
        }
        int type = adapter.getItem(position).viewType;
        return type == MediaStickersAdapter.StickerHolder.TYPE_DEFAULT_EMOJI || type == MediaStickersAdapter.StickerHolder.TYPE_STICKER ? 1 : spanCount;
      }
    });
    emojiAdapter.setManager(manager);
    stickersAdapter.setManager(manager);

    recyclerView = new CustomRecyclerView(context) {
      @Override
      protected void onMeasure (int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, heightSpec);
        checkSpanCount(getMeasuredWidth());
      }
    };
    recyclerView.setItemAnimator(null);
    recyclerView.setHasFixedSize(true);
    recyclerView.setOverScrollMode(Config.HAS_NICE_OVER_SCROLL_EFFECT ? View.OVER_SCROLL_IF_CONTENT_SCROLLS : View.OVER_SCROLL_NEVER);
    recyclerView.setLayoutManager(manager);
    recyclerView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
      @Override
      public void onScrollStateChanged (@NonNull RecyclerView recyclerView, int newState) {
        if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
          // Browsing results: give the panel its full height back.
          delegate.onSearchSubmitted();
        }
      }
    });

    emptyView = new NoScrollTextView(context);
    emptyView.setTypeface(Fonts.getRobotoRegular());
    emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
    emptyView.setTextColor(Theme.textDecentColor());
    emptyView.setGravity(Gravity.CENTER);
    emptyView.setMaxLines(3);
    emptyView.setEllipsize(TextUtils.TruncateAt.END);
    emptyView.setPadding(Screen.dp(24f), EmojiLayout.getHeaderSize(), Screen.dp(24f), 0);
    emptyView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    if (themeProvider != null) {
      themeProvider.addThemeTextDecentColorListener(emptyView);
    }

    contentView = new FrameLayoutFix(context);
    contentView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    contentView.addView(recyclerView);
    contentView.addView(emptyView);
  }

  public EmojiSearchHeaderView getHeaderView () {
    return headerView;
  }

  public View getContentView () {
    return contentView;
  }

  public @Mode int getMode () {
    return mode;
  }

  public boolean hasInputFocus () {
    return headerView.getEditText().hasFocus();
  }

  public android.widget.EditText getInput () {
    return headerView.getEditText();
  }

  public void setBottomInset (int bottomInset) {
    Views.applyBottomInset(recyclerView, bottomInset);
    Views.setPaddingBottom(emptyView, bottomInset);
  }

  /** Height of the results row the panel keeps above the keyboard while typing. */
  public int getRowHeight (int width) {
    if (width <= 0) {
      width = Screen.currentWidth();
    }
    return width / Math.max(1, calculateSpanCount(width, mode));
  }

  /* Lifecycle */

  public void open (@Mode int mode, boolean incognito) {
    cancelSearch();
    this.mode = mode;
    setListeningToTones(mode == Mode.EMOJI);
    headerView.setIncognito(incognito);
    headerView.prepare(
      mode == Mode.EMOJI ? R.string.SearchEmojiHint : R.string.SearchStickersHint,
      mode == Mode.EMOJI ? new TdApi.EmojiCategoryTypeDefault() : new TdApi.EmojiCategoryTypeRegularStickers()
    );
    clearResults();
    recyclerView.setAdapter(currentAdapter());
    checkSpanCount(recyclerView.getMeasuredWidth());
    showInfo(mode == Mode.EMOJI ? R.string.SearchEmojiInfo : R.string.SearchStickersInfo);
  }

  public void close () {
    setListeningToTones(false);
    cancelSearch();
    headerView.clearQuery();
    clearResults();
    recyclerView.setAdapter(null);
    this.mode = Mode.NONE;
  }

  @Override
  public void performDestroy () {
    setListeningToTones(false);
    cancelSearch();
    headerView.performDestroy();
    Views.destroyRecyclerView(recyclerView);
  }

  private void setListeningToTones (boolean listen) {
    if (this.listeningToTones != listen) {
      this.listeningToTones = listen;
      if (listen) {
        Emoji.instance().addEmojiChangeListener(toneListener);
      } else {
        Emoji.instance().removeEmojiChangeListener(toneListener);
      }
    }
  }

  private void refreshEmojiTones () {
    if (mode == Mode.EMOJI && emojiAdapter.getItemCount() > 0) {
      emojiAdapter.notifyItemRangeChanged(0, emojiAdapter.getItemCount());
    }
  }

  private @Nullable MediaStickersAdapter currentAdapter () {
    switch (mode) {
      case Mode.EMOJI:
        return emojiAdapter;
      case Mode.STICKERS:
        return stickersAdapter;
    }
    return null;
  }

  private static int calculateSpanCount (int width, @Mode int mode) {
    if (mode == Mode.STICKERS) {
      int minSide = Math.min(Screen.currentWidth(), Screen.currentHeight());
      int minWidth = minSide / 5;
      return minWidth == 0 ? 5 : Math.max(1, width / minWidth);
    }
    return EmojiLayoutRecyclerController.calculateSpanCount(width, 8, Screen.dp(45f));
  }

  private void checkSpanCount (int width) {
    if (width <= 0 || mode == Mode.NONE) {
      return;
    }
    int spanCount = calculateSpanCount(width, mode);
    if (this.spanCount != spanCount) {
      this.spanCount = spanCount;
      manager.setSpanCount(spanCount);
    }
  }

  /* Header callbacks */

  @Override
  public void onSearchBackPressed () {
    delegate.onSearchCloseRequested();
  }

  @Override
  public void onSearchQueryChanged (String query) {
    String text = query.trim();
    scheduleSearch(text, null, text.isEmpty() ? 0 : TYPING_DELAY_MS);
  }

  @Override
  public void onSearchCategorySelected (@Nullable String emojis) {
    scheduleSearch(null, emojis, 0);
  }

  @Override
  public void onSearchInputFocusChanged (boolean hasFocus) {
    delegate.onSearchInputFocusChanged(hasFocus);
  }

  @Override
  public void onSearchSubmitted () {
    delegate.onSearchSubmitted();
  }

  /* Search */

  private static final class SearchState {
    final int id;
    final @Mode int mode;
    final @Nullable String text;
    final @Nullable String emojis;

    // Emoji
    @Nullable List<String> classicEmoji;
    @Nullable List<TdApi.Sticker> customEmoji;

    // Stickers
    @Nullable List<TdApi.Sticker> stickers;
    @Nullable List<TdApi.StickerSetInfo> stickerSets;
    @Nullable TdApi.StickerSetInfo namedSet;
    boolean namedSetLoaded, installedSetsLoaded, foundSetsLoaded;
    @Nullable TdApi.StickerSetInfo[] installedSets, foundSets;

    int renderedItemCount;

    SearchState (int id, @Mode int mode, @Nullable String text, @Nullable String emojis) {
      this.id = id;
      this.mode = mode;
      this.text = text;
      this.emojis = emojis;
    }

    boolean isComplete () {
      if (mode == Mode.EMOJI) {
        return classicEmoji != null && customEmoji != null;
      } else {
        return stickers != null && stickerSets != null;
      }
    }
  }

  private void cancelSearch () {
    searchId++;
    if (scheduledSearch != null) {
      scheduledSearch.cancel();
      scheduledSearch = null;
    }
    headerView.setInProgress(false);
  }

  private void scheduleSearch (@Nullable String text, @Nullable String emojis, long delayMs) {
    cancelSearch();
    if (StringUtils.isEmpty(text) && StringUtils.isEmpty(emojis)) {
      clearResults();
      showInfo(mode == Mode.EMOJI ? R.string.SearchEmojiInfo : R.string.SearchStickersInfo);
      return;
    }
    final SearchState state = new SearchState(searchId, mode, text, emojis);
    headerView.setInProgress(true);
    scheduledSearch = new CancellableRunnable() {
      @Override
      public void act () {
        if (state.id == searchId) {
          startSearch(state);
        }
      }
    };
    if (delayMs > 0) {
      UI.post(scheduledSearch, delayMs);
    } else {
      UI.post(scheduledSearch);
    }
  }

  private boolean isActual (SearchState state) {
    return state.id == searchId && state.mode == mode;
  }

  private void runOnUi (SearchState state, Runnable act) {
    UI.post(() -> {
      if (isActual(state)) {
        act.run();
        render(state);
      }
    });
  }

  private void startSearch (SearchState state) {
    if (state.mode == Mode.EMOJI) {
      searchEmoji(state);
    } else if (state.mode == Mode.STICKERS) {
      searchStickers(state);
    }
  }

  private static boolean isEmojiQuery (@Nullable String text) {
    return !StringUtils.isEmpty(text) && Emoji.instance().isSingleEmoji(text, false);
  }

  private void searchEmoji (SearchState state) {
    final String emojis = state.emojis != null ? state.emojis : isEmojiQuery(state.text) ? state.text : null;
    final String query = emojis != null ? emojis : state.text;
    if (query == null) {
      return;
    }

    if (emojis != null) {
      ArrayList<String> classic = new ArrayList<>();
      Set<String> added = new LinkedHashSet<>();
      for (String emoji : emojis.split(" ")) {
        addClassicEmoji(classic, added, emoji);
      }
      state.classicEmoji = classic;
    } else {
      final String lowerQuery = query.toLowerCase(Locale.ROOT);
      Background.instance().post(() -> {
        final ArrayList<String> localEmoji = new ArrayList<>();
        try {
          if (lowerQuery.length() < N.getEmojiSuggestionMaxLength()) {
            N.Suggestion[] suggestions = N.getEmojiSuggestions(lowerQuery);
            if (suggestions != null) {
              for (N.Suggestion suggestion : suggestions) {
                localEmoji.add(suggestion.emoji);
              }
            }
          }
        } catch (Throwable ignored) {
          // The local dictionary is optional, TDLib keywords still work.
        }
        tdlib.send(new TdApi.SearchEmojis(lowerQuery, U.getInputLanguages()), (keywords, error) -> {
          final ArrayList<String> foundEmoji = new ArrayList<>(localEmoji);
          if (keywords != null) {
            for (TdApi.EmojiKeyword keyword : keywords.emojiKeywords) {
              foundEmoji.add(keyword.emoji);
            }
          }
          runOnUi(state, () -> {
            ArrayList<String> classic = new ArrayList<>(foundEmoji.size());
            Set<String> added = new LinkedHashSet<>();
            for (String emoji : foundEmoji) {
              addClassicEmoji(classic, added, emoji);
            }
            state.classicEmoji = classic;
          });
        });
      });
    }

    if (delegate.allowCustomEmojiSearch()) {
      TdlibUi.EmojiStickers customEmoji = new TdlibUi.EmojiStickers(tdlib, new TdApi.StickerTypeCustomEmoji(), query, emojis == null, STICKER_LIMIT, delegate.getSearchOutputChatId(), !tdlib.suggestOnlyApiStickers());
      customEmoji.getStickers((context, installedStickers, recommendedStickers, expectMoreStickers) -> {
        if (isActual(state)) {
          state.customEmoji = mergeStickers(installedStickers, recommendedStickers);
          render(state);
        }
      }, 0);
    } else {
      state.customEmoji = Collections.emptyList();
    }

    render(state);
  }

  private static void addClassicEmoji (List<String> out, Set<String> added, @Nullable String emoji) {
    if (StringUtils.isEmpty(emoji)) {
      return;
    }
    String displayEmoji = emoji;
    if (Emoji.instance().getEmojiInfo(displayEmoji) == null) {
      displayEmoji = Emoji.cleanupEmoji(emoji);
      if (StringUtils.isEmpty(displayEmoji) || Emoji.instance().getEmojiInfo(displayEmoji) == null) {
        return;
      }
    }
    if (added.add(Emoji.cleanupEmoji(displayEmoji))) {
      out.add(displayEmoji);
    }
  }

  private static List<TdApi.Sticker> mergeStickers (@Nullable TdApi.Sticker[] installedStickers, @Nullable TdApi.Sticker[] recommendedStickers) {
    ArrayList<TdApi.Sticker> stickers = new ArrayList<>();
    LongSet addedIds = new LongSet();
    for (TdApi.Sticker[] list : new TdApi.Sticker[][] {installedStickers, recommendedStickers}) {
      if (list == null) {
        continue;
      }
      for (TdApi.Sticker sticker : list) {
        if (sticker != null && !addedIds.has(sticker.id)) {
          addedIds.add(sticker.id);
          stickers.add(sticker);
        }
      }
    }
    return stickers;
  }

  private void searchStickers (SearchState state) {
    final String emojis = state.emojis != null ? state.emojis : isEmojiQuery(state.text) ? state.text : null;
    final String query = emojis != null ? emojis : state.text;
    if (query == null) {
      return;
    }
    final TdApi.StickerType stickerType = new TdApi.StickerTypeRegular();

    TdlibUi.EmojiStickers stickers = new TdlibUi.EmojiStickers(tdlib, stickerType, query, emojis == null, STICKER_LIMIT, delegate.getSearchOutputChatId(), !tdlib.suggestOnlyApiStickers());
    stickers.getStickers((context, installedStickers, recommendedStickers, expectMoreStickers) -> {
      if (isActual(state)) {
        state.stickers = mergeStickers(installedStickers, recommendedStickers);
        render(state);
      }
    }, 0);

    if (emojis != null) {
      // Categories and emoji only match stickers, never set titles.
      state.stickerSets = Collections.emptyList();
    } else {
      final String text = state.text;
      final String setName = parseStickerSetName(text);
      if (setName != null) {
        tdlib.send(new TdApi.SearchStickerSet(setName, false), (stickerSet, error) -> runOnUi(state, () -> {
          state.namedSet = stickerSet != null ? Td.toStickerSetInfo(stickerSet) : null;
          state.namedSetLoaded = true;
          checkStickerSetsLoaded(state);
        }));
      } else {
        state.namedSetLoaded = true;
      }
      tdlib.send(new TdApi.SearchInstalledStickerSets(stickerType, text, STICKER_SET_LIMIT), (sets, error) -> runOnUi(state, () -> {
        state.installedSets = sets != null ? sets.sets : null;
        state.installedSetsLoaded = true;
        checkStickerSetsLoaded(state);
      }));
      tdlib.send(new TdApi.SearchStickerSets(stickerType, text), (sets, error) -> runOnUi(state, () -> {
        state.foundSets = sets != null ? sets.sets : null;
        state.foundSetsLoaded = true;
        checkStickerSetsLoaded(state);
      }));
    }

    render(state);
  }

  private static void checkStickerSetsLoaded (SearchState state) {
    if (!state.namedSetLoaded || !state.installedSetsLoaded || !state.foundSetsLoaded) {
      return;
    }
    ArrayList<TdApi.StickerSetInfo> sets = new ArrayList<>();
    LongSet addedIds = new LongSet();
    if (state.namedSet != null && state.namedSet.size > 0) {
      addedIds.add(state.namedSet.id);
      sets.add(state.namedSet);
    }
    for (TdApi.StickerSetInfo[] list : new TdApi.StickerSetInfo[][] {state.installedSets, state.foundSets}) {
      if (list == null) {
        continue;
      }
      for (TdApi.StickerSetInfo set : list) {
        if (set != null && set.size > 0 && !addedIds.has(set.id)) {
          addedIds.add(set.id);
          sets.add(set);
        }
      }
    }
    state.stickerSets = sets;
  }

  private static final Pattern STICKER_SET_LINK = Pattern.compile(
    "^(?:(?:https?://)?(?:www\\.)?(?:t\\.me|telegram\\.me|telegram\\.dog)/)?(?:addstickers|addemoji)/([A-Za-z0-9_]{1,64})/?(?:[?#].*)?$",
    Pattern.CASE_INSENSITIVE
  );
  private static final Pattern STICKER_SET_DEEP_LINK = Pattern.compile(
    "^tg://(?:addstickers|addemoji)\\?(?:.*&)?set=([A-Za-z0-9_]{1,64})(?:&.*)?$",
    Pattern.CASE_INSENSITIVE
  );

  /**
   * @return the short name of a sticker set referenced by a link such as
   * {@code t.me/addstickers/Name}, {@code addstickers/Name} or {@code tg://addstickers?set=Name};
   * a bare word is a title or emoji query, never a set name.
   */
  public static @Nullable String parseStickerSetName (@Nullable String query) {
    if (query == null) {
      return null;
    }
    query = query.trim();
    if (query.isEmpty()) {
      return null;
    }
    Matcher matcher = STICKER_SET_LINK.matcher(query);
    if (matcher.matches()) {
      return matcher.group(1);
    }
    matcher = STICKER_SET_DEEP_LINK.matcher(query);
    if (matcher.matches()) {
      return matcher.group(1);
    }
    return null;
  }

  /* Rendering */

  private void clearResults () {
    displayedState = null;
    displayedSets.clear();
    MediaStickersAdapter adapter = currentAdapter();
    if (adapter != null) {
      adapter.setItems(null);
    }
    emojiAdapter.getItems().clear();
    stickersAdapter.getItems().clear();
  }

  private void showInfo (@StringRes int textRes) {
    emptyView.setText(Lang.getString(textRes));
    emptyView.setVisibility(View.VISIBLE);
  }

  private void hideInfo () {
    emptyView.setVisibility(View.GONE);
  }

  private static MediaStickersAdapter.StickerItem newSectionHeader (Tdlib tdlib, @StringRes int titleRes, int size) {
    return new MediaStickersAdapter.StickerItem(MediaStickersAdapter.StickerHolder.TYPE_HEADER, TGStickerSetInfo.fromEmojiSection(tdlib, -1, titleRes, size));
  }

  /**
   * Shows the sections that finished loading, in display order. Later sections are appended
   * as they arrive, so results never jump while the slower requests complete.
   */
  private void render (SearchState state) {
    if (!isActual(state)) {
      return;
    }
    final MediaStickersAdapter adapter = currentAdapter();
    if (adapter == null) {
      return;
    }
    final ArrayList<MediaStickersAdapter.StickerItem> items = new ArrayList<>();
    final ArrayList<TGStickerSetInfo> sets = new ArrayList<>();
    items.add(new MediaStickersAdapter.StickerItem(MediaStickersAdapter.StickerHolder.TYPE_KEYBOARD_TOP));
    if (state.mode == Mode.EMOJI) {
      buildEmojiItems(state, items);
    } else {
      buildStickerItems(state, items, sets);
    }
    final boolean isComplete = state.isComplete();
    final boolean hasResults = items.size() > 1;

    if (isComplete) {
      headerView.setInProgress(false);
    }

    if (displayedState != state) {
      if (!hasResults && !isComplete) {
        // Keep previous results on screen until the new query has something to show.
        return;
      }
      displayedState = state;
      displayedSets.clear();
      displayedSets.addAll(sets);
      state.renderedItemCount = hasResults ? items.size() : 0;
      if (hasResults) {
        hideInfo();
        adapter.setItems(items);
        manager.scrollToPositionWithOffset(0, 0);
      } else {
        adapter.setItems(null);
        showInfo(state.mode == Mode.EMOJI ? R.string.NoEmojiFound : R.string.NoStickersFound);
      }
      return;
    }

    if (items.size() > state.renderedItemCount && hasResults) {
      hideInfo();
      displayedSets.clear();
      displayedSets.addAll(sets);
      if (state.renderedItemCount == 0) {
        adapter.setItems(items);
      } else {
        adapter.addItems(new ArrayList<>(items.subList(state.renderedItemCount, items.size())));
      }
      state.renderedItemCount = items.size();
    } else if (isComplete && state.renderedItemCount == 0) {
      showInfo(state.mode == Mode.EMOJI ? R.string.NoEmojiFound : R.string.NoStickersFound);
    }
  }

  private void buildEmojiItems (SearchState state, ArrayList<MediaStickersAdapter.StickerItem> items) {
    if (state.classicEmoji == null) {
      return;
    }
    for (String emoji : state.classicEmoji) {
      items.add(new MediaStickersAdapter.StickerItem(MediaStickersAdapter.StickerHolder.TYPE_DEFAULT_EMOJI, new TGDefaultEmoji(emoji)));
    }
    if (state.customEmoji == null || state.customEmoji.isEmpty()) {
      return;
    }
    items.add(newSectionHeader(tdlib, R.string.SearchResultCustomEmoji, state.customEmoji.size()));
    for (TdApi.Sticker sticker : state.customEmoji) {
      TGStickerObj stickerObj = new TGStickerObj(tdlib, sticker, null, sticker.fullType);
      stickerObj.setPreviewOptimizationMode(GifFile.OptimizationMode.EMOJI_PREVIEW);
      items.add(new MediaStickersAdapter.StickerItem(MediaStickersAdapter.StickerHolder.TYPE_STICKER, stickerObj));
    }
  }

  private void buildStickerItems (SearchState state, ArrayList<MediaStickersAdapter.StickerItem> items, ArrayList<TGStickerSetInfo> sets) {
    if (state.stickers == null) {
      return;
    }
    if (!state.stickers.isEmpty()) {
      items.add(newSectionHeader(tdlib, R.string.Stickers, state.stickers.size()));
      for (TdApi.Sticker sticker : state.stickers) {
        TGStickerObj stickerObj = new TGStickerObj(tdlib, sticker, sticker.emoji, sticker.fullType);
        items.add(new MediaStickersAdapter.StickerItem(MediaStickersAdapter.StickerHolder.TYPE_STICKER, stickerObj));
      }
    }
    if (state.stickerSets == null || state.stickerSets.isEmpty()) {
      return;
    }
    items.add(newSectionHeader(tdlib, R.string.StickerPacks, state.stickerSets.size()));
    final int previewCount = Math.max(1, spanCount);
    for (TdApi.StickerSetInfo info : state.stickerSets) {
      // Search results are not featured sets, so they never carry the "New" badge.
      info.isViewed = true;
      TGStickerSetInfo stickerSet = new TGStickerSetInfo(tdlib, info);
      stickerSet.setStartIndex(items.size());
      sets.add(stickerSet);
      items.add(new MediaStickersAdapter.StickerItem(MediaStickersAdapter.StickerHolder.TYPE_HEADER_TRENDING, stickerSet).setHighlightValue(state.text));
      final int count = Math.min(previewCount, info.covers.length);
      for (int i = 0; i < count; i++) {
        TGStickerObj stickerObj = new TGStickerObj(tdlib, info.covers[i], null, info.stickerType);
        stickerObj.setStickerSetId(info.id, null);
        stickerObj.setIsTrending();
        items.add(new MediaStickersAdapter.StickerItem(MediaStickersAdapter.StickerHolder.TYPE_STICKER, stickerObj));
      }
    }
  }

  private @Nullable TGStickerSetInfo findDisplayedSet (long setId) {
    if (setId == 0) {
      return null;
    }
    for (TGStickerSetInfo set : displayedSets) {
      if (set.getId() == setId) {
        return set;
      }
    }
    return null;
  }

  /* Clicks */

  private void onClassicEmojiClick (View v) {
    if (!(v instanceof EmojiView)) {
      return;
    }
    EmojiView emojiView = (EmojiView) v;
    String rawEmoji = emojiView.getRawEmoji();
    String emoji = emojiView.getEmojiColored();
    if (StringUtils.isEmpty(rawEmoji)) {
      return;
    }
    Emoji.instance().saveRecentEmoji(rawEmoji);
    delegate.onSearchEmojiSelected(emoji);
  }

  @Override
  public boolean onStickerClick (StickerSmallView view, View clickView, TGStickerObj sticker, boolean isMenuClick, TdApi.MessageSendOptions sendOptions) {
    TGStickerSetInfo stickerSet = findDisplayedSet(sticker.getStickerSetId());
    if (sticker.isTrending() && !isMenuClick) {
      if (stickerSet != null) {
        stickerSet.show(context);
        return true;
      }
      return false;
    }
    return delegate.onSearchStickerClick(view, clickView, stickerSet, sticker, isMenuClick, sendOptions);
  }

  @Override
  public long getStickerOutputChatId () {
    return delegate.getSearchOutputChatId();
  }

  @Override
  public void setStickerPressed (StickerSmallView view, TGStickerObj sticker, boolean isPressed) {
    MediaStickersAdapter adapter = currentAdapter();
    if (adapter != null) {
      adapter.setStickerPressed(sticker, isPressed, manager);
    }
  }

  @Override
  public boolean canFindChildViewUnder (StickerSmallView view, int recyclerX, int recyclerY) {
    return recyclerY > EmojiLayout.getHeaderSize();
  }

  private @EmojiMediaType int getMediaType () {
    return mode == Mode.EMOJI ? EmojiMediaType.EMOJI : EmojiMediaType.STICKER;
  }

  @Override
  public void onStickerPreviewOpened (StickerSmallView view, TGStickerObj sticker) {
    delegate.onSearchInteracted(getMediaType(), false);
  }

  @Override
  public void onStickerPreviewChanged (StickerSmallView view, TGStickerObj otherOrThisSticker) {
    delegate.onSearchInteracted(getMediaType(), false);
  }

  @Override
  public void onStickerPreviewClosed (StickerSmallView view, TGStickerObj thisSticker) {
    delegate.onSearchInteracted(getMediaType(), true);
  }

  @Override
  public boolean needsLongDelay (StickerSmallView view) {
    return false;
  }

  @Override
  public boolean needShowButtons () {
    return delegate.allowSendFromPreview();
  }

  @Override
  public int getStickersListTop () {
    return Views.getLocationInWindow(recyclerView)[1];
  }

  @Override
  public int getViewportHeight () {
    return -1;
  }
}
