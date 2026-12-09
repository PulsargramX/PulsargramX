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
package org.thunderdog.challegram.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.navigation.BackHeaderButton;
import org.thunderdog.challegram.navigation.DoubleHeaderView;
import org.thunderdog.challegram.navigation.HeaderView;
import org.thunderdog.challegram.navigation.Menu;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.support.RippleSupport;
import org.thunderdog.challegram.telegram.ChatListener;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.ColorState;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Fonts;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.tool.Views;
import org.thunderdog.challegram.unsorted.Settings;
import org.thunderdog.challegram.v.CustomRecyclerView;
import org.thunderdog.challegram.widget.PopupLayout;
import org.thunderdog.challegram.widget.ViewPager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.StringUtils;

/** Searchable sheet listing every topic of a chat, used to pick where content goes. */
public class TopicPickerController extends BottomSheetViewController<TopicPickerController.Args> {
  public interface Delegate {
    /**
     * @param topic The chosen topic, or null for none: in a chat with a bot, the message then
     *              starts a new thread when the bot allows it, or is sent off thread.
     */
    void onTopicSelected (@Nullable TdApi.ForumTopic topic);
  }

  public static class Args {
    public final long chatId;
    public final Delegate delegate;

    public Args (long chatId, Delegate delegate) {
      this.chatId = chatId;
      this.delegate = delegate;
    }
  }

  private final Page page;

  public TopicPickerController (Context context, Tdlib tdlib) {
    super(context, tdlib);
    this.page = new Page(context, tdlib, this);
  }

  @Override
  protected void onBeforeCreateView () {
    page.setArguments(getArguments());
    page.getValue();
  }

  @Override
  protected HeaderView onCreateHeaderView () {
    return page.getHeaderView();
  }

  @Override
  public boolean supportsBottomInset () {
    return true;
  }

  @Override
  protected void onCreateView (Context context, FrameLayoutFix contentView, ViewPager pager) {
    pager.setOffscreenPageLimit(1);
    tdlib.ui().post(this::launchOpenAnimation);
  }

  @Override
  protected void onAfterCreateView () {
    setLickViewColor(Theme.getColor(ColorId.headerLightBackground));
  }

  @Override
  public void onThemeColorsChanged (boolean areTemp, ColorState state) {
    super.onThemeColorsChanged(areTemp, state);
    setLickViewColor(Theme.getColor(ColorId.headerLightBackground));
  }

  @Override
  protected void setupPopupLayout (PopupLayout popupLayout) {
    popupLayout.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    popupLayout.setBoundController(page);
    popupLayout.setPopupHeightProvider(this);
    popupLayout.init(true);
    popupLayout.setHideKeyboard();
    popupLayout.setNeedRootInsets();
    popupLayout.setTouchProvider(this);
    popupLayout.setIgnoreHorizontal();
  }

  @Override
  protected void setDefaultListenersAndDecorators (BottomSheetBaseControllerPage controller) {
    controller.getRecyclerView().addOnScrollListener(new RecyclerView.OnScrollListener() {
      @Override
      public void onScrollStateChanged (@NonNull RecyclerView recyclerView, int newState) {
        if (newState == RecyclerView.SCROLL_STATE_IDLE && page.inSearchMode()) {
          if (getLickViewFactor() == 1f) {
            invalidateAllItemDecorations();
          } else {
            page.onScrollToTopRequested();
          }
        }
      }
    });
    super.setDefaultListenersAndDecorators(controller);
  }

  @Override
  protected void onUpdateLickViewFactor (float factor) {
    if (headerView != null) {
      headerView.getFilling().setShadowAlpha(factor);
    }
  }

  @Override
  protected int getHeaderHeight () {
    return Screen.dp(56);
  }

  @Override
  protected int getPagerItemCount () {
    return 1;
  }

  @Override
  protected ViewController<?> onCreatePagerItemForPosition (Context context, int position) {
    if (position != 0) return null;
    setHeaderPosition(getContentOffset() + HeaderView.getTopOffset());
    setDefaultListenersAndDecorators(page);
    return page;
  }

  @Override
  protected int getContentOffset () {
    // Open low enough to see the chat behind, high enough to show a useful number of topics.
    return (getTargetHeight() - getHeaderHeight(true)) / 3;
  }

  @Override
  protected boolean canHideByScroll () {
    return true;
  }

  @Override
  public int getId () {
    return R.id.controller_topicPicker;
  }

  private static class Page extends BottomSheetBaseRecyclerViewController<Args> implements
    BottomSheetBaseControllerPage, Menu, ChatListener {

    private final TopicPickerController parent;
    private CustomRecyclerView recyclerView;
    private TopicAdapter adapter;
    private DoubleHeaderView headerCell;
    private long chatId;
    private Delegate delegate;

    private List<TdApi.ForumTopic> allTopics = new ArrayList<>();
    private boolean isLoading = true, isSubscribed, isPicked;

    Page (Context context, Tdlib tdlib, TopicPickerController parent) {
      super(context, tdlib);
      this.parent = parent;
    }

    @Override
    public void setArguments (Args args) {
      super.setArguments(args);
      this.chatId = args.chatId;
      this.delegate = args.delegate;
    }

    @Override
    public int getId () {
      return R.id.controller_topicPicker;
    }

    @Override
    public CharSequence getName () {
      return Lang.getString(R.string.SelectTopic);
    }

    @Override
    public CustomRecyclerView getRecyclerView () {
      return recyclerView;
    }

    HeaderView getHeaderView () {
      return headerView;
    }

    @Override
    public View getCustomHeaderCell () {
      return headerCell;
    }

    @Override
    public boolean supportsBottomInset () {
      return true;
    }

    @Override
    protected void onCreateView (Context context, CustomRecyclerView recyclerView) {
      this.recyclerView = recyclerView;

      headerCell = new DoubleHeaderView(context);
      headerCell.setThemedTextColor(ColorId.text, ColorId.textLight, this);
      headerCell.initWithMargin(Screen.dp(49f), false);
      headerCell.setTitle(R.string.SelectTopic);
      headerCell.setSubtitle(tdlib.chatTitle(chatId));

      headerView = new HeaderView(context);
      headerView.initWithSingleController(this, false);
      headerView.getFilling().setColor(Theme.fillingColor());
      headerView.getFilling().setShadowAlpha(0);
      headerView.getBackButton().setIsReverse(true);
      headerView.setWillNotDraw(false);
      addThemeInvalidateListener(headerView);

      addThemeInvalidateListener(recyclerView);
      recyclerView.setItemAnimator(null);
      recyclerView.setOverScrollMode(View.OVER_SCROLL_NEVER);
      recyclerView.setLayoutManager(new LinearLayoutManager(context, RecyclerView.VERTICAL, false));
      adapter = new TopicAdapter(this);
      recyclerView.setAdapter(adapter);

      List<TdApi.ForumTopic> cached = tdlib.getCachedForumTopics(chatId);
      if (cached != null) {
        allTopics = cached;
      }
      buildCells();
      loadTopics();
    }

    private void loadTopics () {
      tdlib.listeners().subscribeToChatUpdates(chatId, this);
      isSubscribed = true;
      // Joins the shared scan, which pages through every topic and publishes updates.
      tdlib.loadForumTopicsFirstPage(chatId, result -> UI.post(() -> {
        if (isDestroyed()) return;
        isLoading = false;
        showSharedTopics();
      }));
    }

    private void showSharedTopics () {
      List<TdApi.ForumTopic> snapshot = tdlib.getCachedForumTopics(chatId);
      if (snapshot != null) {
        allTopics = snapshot;
      }
      buildCells();
    }

    @Override
    public void onForumTopicsChanged (long chatId) {
      if (chatId != this.chatId) return;
      UI.post(() -> {
        if (!isDestroyed()) {
          showSharedTopics();
        }
      });
    }

    private void buildCells () {
      if (adapter == null) return;
      String query = inSearchMode() ? getLastSearchInput() : null;
      String normalized = StringUtils.isEmpty(query) ? null : query.trim().toLowerCase(Locale.ROOT);
      List<TdApi.ForumTopic> topics;
      if (StringUtils.isEmpty(normalized)) {
        topics = allTopics;
      } else {
        topics = new ArrayList<>();
        for (TdApi.ForumTopic topic : allTopics) {
          if (topic.info.name.toLowerCase(Locale.ROOT).contains(normalized)) {
            topics.add(topic);
          }
        }
      }
      String emptyText;
      if (!topics.isEmpty()) {
        emptyText = null;
      } else if (!StringUtils.isEmpty(normalized)) {
        emptyText = Lang.getString(R.string.NothingFound);
      } else if (isLoading) {
        emptyText = Lang.getString(R.string.LoadingTopics);
      } else {
        emptyText = Lang.getString(R.string.NoTopics);
      }
      boolean noTopicRow = StringUtils.isEmpty(normalized) && needNoTopicRow();
      if (noTopicRow && topics.isEmpty()) {
        // The row is enough: a bot without threads takes messages without one.
        emptyText = null;
      }
      adapter.setTopics(topics, normalized, emptyText, noTopicRow ? getNoTopicText() : null);
    }

    /** Chats with bots can take messages outside of their threads, as in the official app. */
    private boolean needNoTopicRow () {
      return tdlib.isPrivateChatWithTopics(chatId);
    }

    private String getNoTopicText () {
      return Lang.getString(tdlib.startsTopicsWithMessages(tdlib.chat(chatId)) ?
        R.string.ShareSendToNewTopic : R.string.ShareSendToOffTopic);
    }

    private void onTopicClick (@Nullable TdApi.ForumTopic topic) {
      if (isPicked) return;
      isPicked = true;
      if (delegate != null) {
        delegate.onTopicSelected(topic);
      }
      parent.hidePopupWindow(true);
    }

    @Override
    public int getItemsHeight (RecyclerView parent) {
      return adapter != null ? adapter.measureHeight() : 0;
    }

    @Override
    public boolean needTopDecorationOffsets (RecyclerView parent) {
      return !(inSearchMode() && this.parent.getLickViewFactor() == 1f) &&
        super.needTopDecorationOffsets(parent);
    }

    @Override
    public boolean needBottomDecorationOffsets (RecyclerView parent) {
      return !(inSearchMode() && this.parent.getLickViewFactor() == 1f) &&
        super.needBottomDecorationOffsets(parent);
    }

    @Override
    public void onThemeColorsChanged (boolean areTemp, ColorState state) {
      super.onThemeColorsChanged(areTemp, state);
      if (headerView != null) {
        headerView.resetColors(this, null);
      }
    }

    @Override
    public void destroy () {
      super.destroy();
      if (isSubscribed) {
        tdlib.listeners().unsubscribeFromChatUpdates(chatId, this);
        isSubscribed = false;
      }
      if (headerCell != null) {
        headerCell.performDestroy();
      }
      Views.destroyRecyclerView(recyclerView);
    }

    // Search

    @Override
    public void onMenuItemPressed (int id, View view) {
      if (id == R.id.menu_btn_search) {
        openSearchMode();
      } else if (id == R.id.menu_btn_clear) {
        clearSearchInput();
      }
    }

    @Override
    public void fillMenuItems (int id, HeaderView header, LinearLayout menu) {
      if (id == R.id.menu_search) {
        header.addSearchButton(menu, this, getHeaderIconColorId())
          .setTouchDownListener((v, e) -> hideSoftwareKeyboard());
      } else if (id == R.id.menu_clear) {
        header.addClearButton(menu, this);
      }
    }

    private int awaitingSearchScroll;

    @Override
    protected void startHeaderTransformAnimator (ValueAnimator animator, int mode, boolean open) {
      super.startHeaderTransformAnimator(animator, mode, open);
      if (awaitingSearchScroll > 0) {
        final int scrollBy = awaitingSearchScroll;
        awaitingSearchScroll = 0;
        runOnUiThread(() -> recyclerView.smoothScrollBy(0, scrollBy), 50);
      }
    }

    @Override
    protected void onEnterSearchMode () {
      super.onEnterSearchMode();
      final int top = parent.getTopEdge();
      if (top > 0) {
        // Bring the list to the top so results stay visible above the keyboard.
        awaitingSearchScroll = top;
      }
      buildCells();
    }

    @Override
    protected void onAfterLeaveSearchMode () {
      super.onAfterLeaveSearchMode();
      buildCells();
    }

    @Override
    protected void onSearchInputChanged (String input) {
      super.onSearchInputChanged(input);
      buildCells();
      recyclerView.scrollToPosition(0);
    }

    @Override
    public boolean performOnBackPressed (boolean fromTop, boolean commit) {
      if (super.performOnBackPressed(fromTop, commit)) {
        return true;
      }
      if (inSearchMode()) {
        if (commit) {
          closeSearchMode(null);
        }
        return true;
      }
      return false;
    }

    @Override
    protected View getSearchAntagonistView () {
      return recyclerView;
    }

    @Override
    protected int getHeaderTextColorId () {
      return ColorId.text;
    }

    @Override
    protected int getHeaderColorId () {
      return ColorId.filling;
    }

    @Override
    protected int getHeaderIconColorId () {
      return ColorId.icon;
    }

    @Override
    protected int getBackButton () {
      return BackHeaderButton.TYPE_CLOSE;
    }

    @Override
    protected int getMenuId () {
      return R.id.menu_search;
    }

    @Override
    protected boolean useGraySearchHeader () {
      return true;
    }

    @Override
    protected int getSearchMenuId () {
      return R.id.menu_clear;
    }

    @Override
    public boolean needsTempUpdates () {
      return true;
    }
  }

  private static class TopicAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private static final int TYPE_TOPIC = 0, TYPE_EMPTY = 1, TYPE_NO_TOPIC = 2;

    private final Page page;
    private List<TdApi.ForumTopic> topics = new ArrayList<>();
    private @Nullable String highlightQuery;
    private @Nullable String emptyText;
    private @Nullable String noTopicText;

    TopicAdapter (Page page) {
      this.page = page;
      setHasStableIds(true);
    }

    void setTopics (List<TdApi.ForumTopic> topics, @Nullable String highlightQuery,
                    @Nullable String emptyText, @Nullable String noTopicText) {
      this.topics = new ArrayList<>(topics);
      this.highlightQuery = highlightQuery;
      this.emptyText = emptyText;
      this.noTopicText = noTopicText;
      notifyDataSetChanged();
    }

    private int headerCount () {
      return noTopicText != null ? 1 : 0;
    }

    private boolean showsEmpty () {
      return topics.isEmpty() && emptyText != null;
    }

    static int noTopicHeight () {
      return Screen.dp(56f);
    }

    static int rowHeight () {
      return ForumTopicView.getViewHeight(Settings.instance().getChatListMode());
    }

    static int emptyHeight () {
      return Screen.dp(120f);
    }

    int measureHeight () {
      return headerCount() * noTopicHeight() +
        (showsEmpty() ? emptyHeight() : topics.size() * rowHeight());
    }

    @Override
    public int getItemViewType (int position) {
      if (position < headerCount()) {
        return TYPE_NO_TOPIC;
      }
      return showsEmpty() ? TYPE_EMPTY : TYPE_TOPIC;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder (@NonNull ViewGroup parent, int viewType) {
      View view;
      if (viewType == TYPE_NO_TOPIC) {
        TextView textView = new TextView(parent.getContext());
        textView.setGravity(Gravity.CENTER_VERTICAL);
        textView.setTextSize(16f);
        textView.setTypeface(Fonts.getRobotoMedium());
        textView.setPadding(Screen.dp(18f), 0, Screen.dp(18f), 0);
        textView.setTextColor(Theme.getColor(ColorId.textNeutral));
        page.addThemeTextColorListener(textView, ColorId.textNeutral);
        RippleSupport.setTransparentSelector(textView);
        textView.setLayoutParams(new RecyclerView.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT, noTopicHeight()));
        textView.setOnClickListener(v -> page.onTopicClick(null));
        view = textView;
      } else if (viewType == TYPE_EMPTY) {
        TextView textView = new TextView(parent.getContext());
        textView.setGravity(Gravity.CENTER);
        textView.setTextSize(15f);
        textView.setTextColor(Theme.textDecentColor());
        page.addThemeTextDecentColorListener(textView);
        textView.setLayoutParams(new RecyclerView.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT, emptyHeight()));
        view = textView;
      } else {
        ForumTopicView topicView = new ForumTopicView(parent.getContext());
        topicView.setLayoutParams(new RecyclerView.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT, rowHeight()));
        topicView.setOnClickListener(v -> {
          Object tag = v.getTag();
          if (tag instanceof TdApi.ForumTopic) {
            page.onTopicClick((TdApi.ForumTopic) tag);
          }
        });
        page.addThemeInvalidateListener(topicView);
        view = topicView;
      }
      return new RecyclerView.ViewHolder(view) { };
    }

    @Override
    public void onBindViewHolder (@NonNull RecyclerView.ViewHolder holder, int position) {
      int viewType = getItemViewType(position);
      if (viewType == TYPE_TOPIC) {
        TdApi.ForumTopic topic = topics.get(position - headerCount());
        ForumTopicView view = (ForumTopicView) holder.itemView;
        view.setTopic(page.tdlib(), topic, highlightQuery);
        view.setTag(topic);
      } else {
        ((TextView) holder.itemView).setText(viewType == TYPE_NO_TOPIC ? noTopicText : emptyText);
      }
    }

    @Override
    public void onViewAttachedToWindow (@NonNull RecyclerView.ViewHolder holder) {
      if (holder.itemView instanceof ForumTopicView) {
        ((ForumTopicView) holder.itemView).attach();
      }
    }

    @Override
    public void onViewDetachedFromWindow (@NonNull RecyclerView.ViewHolder holder) {
      if (holder.itemView instanceof ForumTopicView) {
        ((ForumTopicView) holder.itemView).detach();
      }
    }

    @Override
    public void onViewRecycled (@NonNull RecyclerView.ViewHolder holder) {
      if (holder.itemView instanceof ForumTopicView) {
        ((ForumTopicView) holder.itemView).destroy();
      }
    }

    @Override
    public int getItemCount () {
      return headerCount() + (showsEmpty() ? 1 : topics.size());
    }

    @Override
    public long getItemId (int position) {
      switch (getItemViewType(position)) {
        case TYPE_NO_TOPIC:
          return -2;
        case TYPE_EMPTY:
          return -1;
        default:
          return topics.get(position - headerCount()).info.forumTopicId;
      }
    }
  }
}
