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
package org.thunderdog.challegram.component.chat;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.RecyclerView;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.config.Config;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.loader.ComplexReceiver;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.support.RippleSupport;
import org.thunderdog.challegram.support.ViewSupport;
import org.thunderdog.challegram.telegram.ChatListener;
import org.thunderdog.challegram.telegram.NotificationSettingsListener;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibEmojiManager;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.ThemeInvalidateListener;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.ui.ForumTopicActions;
import org.thunderdog.challegram.util.text.Counter;
import org.thunderdog.challegram.util.text.Text;
import org.thunderdog.challegram.util.text.TextColorSet;
import org.thunderdog.challegram.util.text.TextMedia;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.animator.BoolAnimator;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.android.util.SingleViewProvider;
import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.ColorUtils;
import me.vkryl.core.MathUtils;
import me.vkryl.core.StringUtils;
import me.vkryl.core.lambda.Destroyable;

/**
 * Topics of a forum as tabs above its messages, for forums whose owner chose that layout.
 * The first tab shows the messages of all topics. Topic rows come from the shared topic cache.
 */
@SuppressLint("ViewConstructor")
public class ForumTopicTabsView extends RecyclerView implements ChatListener, NotificationSettingsListener, ThemeInvalidateListener, Destroyable, FactorAnimator.Target {
  public static final int ALL_TOPICS = 0;

  public interface Callback {
    void onForumTabSelected (ForumTopicTabsView view, int forumTopicId, @Nullable TdApi.ForumTopic topic);
    void onForumTabLongPress (ForumTopicTabsView view, TdApi.ForumTopic topic);
    void onForumTabCreateTopic (ForumTopicTabsView view);
    void onForumTabsAvailabilityChanged (ForumTopicTabsView view, boolean hasTopics);
  }

  public static int getBarHeight () {
    return Screen.dp(44f);
  }

  private static final float INDICATOR_HEIGHT = 2f;
  private static final float INDICATOR_INSET = 10f;

  private final LinearLayoutManager layoutManager;
  private final TabsAdapter adapter;
  private final FactorAnimator indicatorAnimator = new FactorAnimator(0, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 220L, 1f);
  private final RectF indicatorFrom = new RectF(), indicatorTo = new RectF(), indicatorRect = new RectF();
  private boolean hasIndicatorFrom;

  private @Nullable Tdlib tdlib;
  private @Nullable TdApi.Chat chat;
  private long chatId;
  private int selectedTopicId = ALL_TOPICS;
  private @Nullable Callback callback;
  private boolean hasTopics;
  private boolean rebuildPending;
  private int bindGeneration;

  public ForumTopicTabsView (Context context, @Nullable ViewController<?> themeProvider) {
    super(context);
    setLayoutManager(layoutManager = new LinearLayoutManager(context, RecyclerView.HORIZONTAL, Lang.rtl()));
    setAdapter(adapter = new TabsAdapter(this));
    setHasFixedSize(true);
    setOverScrollMode(View.OVER_SCROLL_NEVER);
    setHorizontalScrollBarEnabled(false);
    setClipToPadding(false);
    int padding = Screen.dp(4f);
    setPadding(padding, 0, padding, 0);
    DefaultItemAnimator animator = new DefaultItemAnimator();
    animator.setSupportsChangeAnimations(false);
    animator.setMoveDuration(180L);
    animator.setAddDuration(120L);
    animator.setRemoveDuration(120L);
    setItemAnimator(animator);
    ViewSupport.setThemedBackground(this, ColorId.filling, themeProvider);
    if (themeProvider != null) {
      themeProvider.addThemeInvalidateListener(this);
    }
    addOnScrollListener(new OnScrollListener() {
      @Override
      public void onScrolled (@NonNull RecyclerView recyclerView, int dx, int dy) {
        if (hasIndicatorFrom) {
          indicatorFrom.offset(-dx, 0);
        }
      }
    });
    setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, getBarHeight()));
  }

  public void setCallback (@Nullable Callback callback) {
    this.callback = callback;
  }

  public boolean hasTopics () {
    return hasTopics;
  }

  public long getChatId () {
    return chatId;
  }

  public int getSelectedTopicId () {
    return selectedTopicId;
  }

  // Binding

  /** Shows the topics of a chat. Rebinding to the same chat only moves the selection. */
  public void bind (Tdlib tdlib, TdApi.Chat chat, int selectedTopicId) {
    if (this.tdlib == tdlib && this.chatId == chat.id) {
      this.chat = chat;
      setSelectedTopicId(selectedTopicId, true);
      return;
    }
    unbind();
    this.tdlib = tdlib;
    this.chat = chat;
    this.chatId = chat.id;
    this.selectedTopicId = selectedTopicId;
    this.hasIndicatorFrom = false;
    indicatorAnimator.forceFactor(1f);
    tdlib.listeners().subscribeToChatUpdates(chatId, this);
    tdlib.listeners().subscribeToSettingsUpdates(chatId, this);
    tdlib.listeners().subscribeToSettingsUpdates(this);
    rebuild(false);
    scrollToSelected(false);
    final int generation = ++bindGeneration;
    final long chatId = this.chatId;
    // The shared scan owns pagination and publishes every page.
    tdlib.loadForumTopicsFirstPage(chatId, result -> UI.post(() -> {
      if (generation == bindGeneration && this.chatId == chatId) {
        rebuild(true);
      }
    }));
  }

  public void unbind () {
    if (tdlib != null && chatId != 0) {
      tdlib.listeners().unsubscribeFromChatUpdates(chatId, this);
      tdlib.listeners().unsubscribeFromSettingsUpdates(chatId, this);
      tdlib.listeners().unsubscribeFromSettingsUpdates(this);
    }
    bindGeneration++;
    tdlib = null;
    chat = null;
    chatId = 0;
    selectedTopicId = ALL_TOPICS;
    rebuildPending = false;
    adapter.setTabs(Collections.emptyList(), false);
    setHasTopics(false);
  }

  @Override
  public void performDestroy () {
    unbind();
    for (int i = 0; i < getChildCount(); i++) {
      View view = getChildAt(i);
      if (view instanceof TabView) {
        ((TabView) view).performDestroy();
      }
    }
  }

  private void setHasTopics (boolean hasTopics) {
    if (this.hasTopics != hasTopics) {
      this.hasTopics = hasTopics;
      if (callback != null) {
        callback.onForumTabsAvailabilityChanged(this, hasTopics);
      }
    }
  }

  // Selection

  public void setSelectedTopicId (int topicId, boolean animated) {
    if (this.selectedTopicId == topicId) {
      return;
    }
    animated = animated && ViewCompat.isLaidOut(this) && getVisibility() == View.VISIBLE;
    if (animated && findIndicatorRect(this.selectedTopicId, indicatorFrom)) {
      if (indicatorAnimator.isAnimating()) {
        indicatorFrom.set(indicatorRect);
      }
      hasIndicatorFrom = true;
      indicatorAnimator.forceFactor(0f);
    } else {
      hasIndicatorFrom = false;
      indicatorAnimator.forceFactor(1f);
    }
    this.selectedTopicId = topicId;
    for (int i = 0; i < getChildCount(); i++) {
      View view = getChildAt(i);
      if (view instanceof TabView) {
        ((TabView) view).updateSelected(animated);
      }
    }
    scrollToSelected(animated);
    if (hasIndicatorFrom) {
      indicatorAnimator.animateTo(1f);
    }
    invalidate();
  }

  /**
   * @return 1 when the tab of {@code toTopicId} follows the one of {@code fromTopicId},
   * -1 when it precedes it, 0 when either is unknown.
   */
  public int getTabDirection (int fromTopicId, int toTopicId) {
    int from = adapter.indexOfTopic(fromTopicId);
    int to = adapter.indexOfTopic(toTopicId);
    return from == -1 || to == -1 || from == to ? 0 : to > from ? 1 : -1;
  }

  private void scrollToSelected (boolean animated) {
    int position = adapter.indexOfTopic(selectedTopicId);
    if (position == -1) {
      return;
    }
    if (animated) {
      LinearSmoothScroller scroller = new LinearSmoothScroller(getContext()) {
        @Override
        public int calculateDtToFit (int viewStart, int viewEnd, int boxStart, int boxEnd, int snapPreference) {
          // Keep neighbouring tabs in sight: center the tab instead of pinning it to an edge.
          return (boxStart + (boxEnd - boxStart) / 2) - (viewStart + (viewEnd - viewStart) / 2);
        }

        @Override
        protected float calculateSpeedPerPixel (DisplayMetrics displayMetrics) {
          return super.calculateSpeedPerPixel(displayMetrics) * 2f;
        }
      };
      scroller.setTargetPosition(position);
      layoutManager.startSmoothScroll(scroller);
    } else if (position == 0) {
      layoutManager.scrollToPositionWithOffset(0, 0);
    } else {
      int width = getMeasuredWidth();
      layoutManager.scrollToPositionWithOffset(position, width > 0 ? width / 3 : Screen.dp(96f));
    }
  }

  private boolean findIndicatorRect (int topicId, RectF rect) {
    for (int i = 0; i < getChildCount(); i++) {
      View view = getChildAt(i);
      if (view instanceof TabView && ((TabView) view).isTopic(topicId)) {
        float inset = Screen.dp(INDICATOR_INSET);
        float left = view.getLeft() + view.getTranslationX() + inset;
        float right = view.getRight() + view.getTranslationX() - inset;
        int bottom = getMeasuredHeight();
        rect.set(left, bottom - Screen.dp(INDICATOR_HEIGHT), right, bottom + Screen.dp(INDICATOR_HEIGHT));
        return true;
      }
    }
    return false;
  }

  @Override
  public void draw (@NonNull Canvas c) {
    super.draw(c);
    boolean hasTarget = findIndicatorRect(selectedTopicId, indicatorTo);
    float factor = indicatorAnimator.getFactor();
    if (hasIndicatorFrom && factor < 1f) {
      if (!hasTarget) {
        // The selected tab is still scrolling in: approach it from the edge it comes from.
        int position = adapter.indexOfTopic(selectedTopicId);
        View first = getChildCount() > 0 ? getChildAt(0) : null;
        int firstPosition = first != null ? getChildAdapterPosition(first) : RecyclerView.NO_POSITION;
        boolean comesFromStart = position != -1 && firstPosition != RecyclerView.NO_POSITION && position < firstPosition;
        if (Lang.rtl()) {
          comesFromStart = !comesFromStart;
        }
        float width = indicatorFrom.width();
        float x = comesFromStart ? -width : getMeasuredWidth();
        indicatorTo.set(x, indicatorFrom.top, x + width, indicatorFrom.bottom);
      }
      indicatorRect.set(
        MathUtils.fromTo(indicatorFrom.left, indicatorTo.left, factor),
        indicatorTo.top,
        MathUtils.fromTo(indicatorFrom.right, indicatorTo.right, factor),
        indicatorTo.bottom
      );
    } else if (hasTarget) {
      indicatorRect.set(indicatorTo);
    } else {
      return;
    }
    float radius = Screen.dp(INDICATOR_HEIGHT);
    c.drawRoundRect(indicatorRect, radius, radius, Paints.fillingPaint(Theme.getColor(ColorId.profileSectionActive)));
  }

  @Override
  public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
    invalidate();
  }

  @Override
  public void onFactorChangeFinished (int id, float finalFactor, FactorAnimator callee) {
    if (finalFactor == 1f) {
      hasIndicatorFrom = false;
    }
  }

  @Override
  public void onThemeInvalidate (boolean isTempUpdate) {
    // Tabs cache their drawing: repaint each of them in the new colors.
    for (int i = 0; i < getChildCount(); i++) {
      getChildAt(i).invalidate();
    }
    invalidate();
  }

  // Data

  private void scheduleRebuild () {
    if (rebuildPending) {
      return;
    }
    rebuildPending = true;
    final long chatId = this.chatId;
    final int generation = bindGeneration;
    UI.post(() -> {
      if (generation != bindGeneration || this.chatId != chatId) {
        return;
      }
      rebuildPending = false;
      rebuild(true);
    });
  }

  private void rebuild (boolean animated) {
    if (tdlib == null || chat == null) {
      return;
    }
    TdApi.Chat current = tdlib.chat(chatId);
    if (current != null) {
      this.chat = current;
    }
    // In chats with bots, threads are topics: there is no General topic, and when users may
    // start threads, a message sent from "All" starts one, so there is no creation tab.
    final boolean isBot = tdlib.isPrivateChatWithTopics(this.chat);
    final boolean startsThreads = isBot && tdlib.startsTopicsWithMessages(this.chat);
    List<TdApi.ForumTopic> topics = tdlib.getCachedForumTopics(chatId);
    List<Tab> tabs = new ArrayList<>(topics != null ? topics.size() + 2 : 1);
    if (topics != null) {
      for (TdApi.ForumTopic topic : topics) {
        if (isBot && topic.info.isGeneral) {
          continue;
        }
        boolean muted = tdlib.forumTopicNeedsMuteIcon(chatId, topic);
        tabs.add(new Tab(Tab.TYPE_TOPIC, topic, muted));
      }
    }
    boolean hasTopics = !tabs.isEmpty() || startsThreads;
    if (hasTopics) {
      tabs.add(0, new Tab(Tab.TYPE_ALL, null, false));
      if (!isBot && ForumTopicActions.canCreateTopics(tdlib, this.chat)) {
        tabs.add(new Tab(Tab.TYPE_CREATE, null, false));
      }
    }
    boolean wasEmpty = adapter.getItemCount() == 0;
    adapter.setTabs(tabs, animated && !wasEmpty);
    if (wasEmpty && hasTopics) {
      scrollToSelected(false);
    }
    setHasTopics(hasTopics);
  }

  // Listeners: these may arrive on any thread.

  @Override
  public void onForumTopicsChanged (long chatId) {
    if (chatId == this.chatId) {
      UI.post(this::scheduleRebuild);
    }
  }

  @Override
  public void onForumTopicInfoChanged (TdApi.ForumTopicInfo info) {
    if (info.chatId == this.chatId) {
      UI.post(this::scheduleRebuild);
    }
  }

  @Override
  public void onForumTopicUpdated (long chatId, long messageThreadId, boolean isPinned, long lastReadInboxMessageId, long lastReadOutboxMessageId, int unreadMentionCount, int unreadReactionCount, int unreadPollVoteCount, TdApi.ChatNotificationSettings notificationSettings, @Nullable TdApi.DraftMessage draftMessage) {
    if (chatId == this.chatId) {
      UI.post(this::scheduleRebuild);
    }
  }

  @Override
  public void onChatPermissionsChanged (long chatId, TdApi.ChatPermissions permissions) {
    if (chatId == this.chatId) {
      UI.post(this::scheduleRebuild);
    }
  }

  @Override
  public void onNotificationSettingsChanged (long chatId, TdApi.ChatNotificationSettings settings) {
    if (chatId == this.chatId) {
      UI.post(this::scheduleRebuild);
    }
  }

  @Override
  public void onNotificationSettingsChanged (TdApi.NotificationSettingsScope scope, TdApi.ScopeNotificationSettings settings) {
    UI.post(this::scheduleRebuild);
  }

  // Clicks

  private void onTabClick (TabView view) {
    if (callback == null || view.tab == null) {
      return;
    }
    switch (view.tab.type) {
      case Tab.TYPE_ALL:
        callback.onForumTabSelected(this, ALL_TOPICS, null);
        break;
      case Tab.TYPE_TOPIC:
        callback.onForumTabSelected(this, view.tab.topicId(), view.tab.topic);
        break;
      case Tab.TYPE_CREATE:
        callback.onForumTabCreateTopic(this);
        break;
    }
  }

  private boolean onTabLongClick (TabView view) {
    if (callback != null && view.tab != null && view.tab.type == Tab.TYPE_TOPIC) {
      callback.onForumTabLongPress(this, view.tab.topic);
      return true;
    }
    return false;
  }

  // Model

  private static final class Tab {
    static final int TYPE_ALL = 0, TYPE_TOPIC = 1, TYPE_CREATE = 2;

    final int type;
    final @Nullable TdApi.ForumTopic topic;
    final boolean muted;

    Tab (int type, @Nullable TdApi.ForumTopic topic, boolean muted) {
      this.type = type;
      this.topic = topic;
      this.muted = muted;
    }

    int topicId () {
      return topic != null ? topic.info.forumTopicId : ALL_TOPICS;
    }

    long stableId () {
      switch (type) {
        case TYPE_ALL:
          return -1;
        case TYPE_CREATE:
          return -2;
        default:
          return topicId();
      }
    }

    boolean sameContent (Tab other) {
      if (type != other.type || muted != other.muted) {
        return false;
      }
      if (topic == null || other.topic == null) {
        return topic == other.topic;
      }
      TdApi.ForumTopicInfo a = topic.info, b = other.topic.info;
      return StringUtils.equalsOrBothEmpty(a.name, b.name) &&
        a.isHidden == b.isHidden && a.isClosed == b.isClosed &&
        customEmojiId(a) == customEmojiId(b) &&
        topic.unreadCount == other.topic.unreadCount &&
        topic.unreadMentionCount == other.topic.unreadMentionCount;
    }

    static long customEmojiId (TdApi.ForumTopicInfo info) {
      return info.icon != null ? info.icon.customEmojiId : 0;
    }
  }

  private static final class TabsAdapter extends RecyclerView.Adapter<TabHolder> {
    private final ForumTopicTabsView parent;
    private List<Tab> tabs = Collections.emptyList();

    TabsAdapter (ForumTopicTabsView parent) {
      this.parent = parent;
      setHasStableIds(true);
    }

    void setTabs (List<Tab> newTabs, boolean animated) {
      List<Tab> oldTabs = this.tabs;
      this.tabs = newTabs;
      if (!animated) {
        notifyDataSetChanged();
        return;
      }
      DiffUtil.calculateDiff(new DiffUtil.Callback() {
        @Override
        public int getOldListSize () {
          return oldTabs.size();
        }

        @Override
        public int getNewListSize () {
          return newTabs.size();
        }

        @Override
        public boolean areItemsTheSame (int oldItemPosition, int newItemPosition) {
          return oldTabs.get(oldItemPosition).stableId() == newTabs.get(newItemPosition).stableId();
        }

        @Override
        public boolean areContentsTheSame (int oldItemPosition, int newItemPosition) {
          return oldTabs.get(oldItemPosition).sameContent(newTabs.get(newItemPosition));
        }

        @Override
        public Object getChangePayload (int oldItemPosition, int newItemPosition) {
          return Boolean.TRUE; // Rebind in place, animating the counter.
        }
      }).dispatchUpdatesTo(this);
    }

    int indexOfTopic (int topicId) {
      for (int i = 0; i < tabs.size(); i++) {
        Tab tab = tabs.get(i);
        if (tab.type != Tab.TYPE_CREATE && tab.topicId() == topicId) {
          return i;
        }
      }
      return -1;
    }

    @Override
    public long getItemId (int position) {
      return tabs.get(position).stableId();
    }

    @Override
    public int getItemCount () {
      return tabs.size();
    }

    @NonNull
    @Override
    public TabHolder onCreateViewHolder (@NonNull ViewGroup group, int viewType) {
      TabView view = new TabView(group.getContext(), parent);
      return new TabHolder(view);
    }

    @Override
    public void onBindViewHolder (@NonNull TabHolder holder, int position) {
      ((TabView) holder.itemView).setTab(parent.tdlib, tabs.get(position), false);
    }

    @Override
    public void onBindViewHolder (@NonNull TabHolder holder, int position, @NonNull List<Object> payloads) {
      if (payloads.isEmpty()) {
        onBindViewHolder(holder, position);
      } else {
        ((TabView) holder.itemView).setTab(parent.tdlib, tabs.get(position), true);
      }
    }

    @Override
    public void onViewAttachedToWindow (@NonNull TabHolder holder) {
      ((TabView) holder.itemView).attach();
    }

    @Override
    public void onViewDetachedFromWindow (@NonNull TabHolder holder) {
      ((TabView) holder.itemView).detach();
    }

    @Override
    public void onViewRecycled (@NonNull TabHolder holder) {
      ((TabView) holder.itemView).setTab(null, null, false);
    }
  }

  private static final class TabHolder extends RecyclerView.ViewHolder {
    TabHolder (@NonNull View itemView) {
      super(itemView);
    }
  }

  // Tab

  private static final class TabView extends View implements TextColorSet, Text.TextMediaListener, Counter.Callback, FactorAnimator.Target, Destroyable {
    private static final float PADDING = 14f;
    private static final float ICON_SIZE = 20f;
    private static final float ICON_SPACING = 6f;
    private static final float COUNTER_SPACING = 6f;
    private static final float MAX_TITLE_WIDTH = 160f;
    private static final float TEXT_SIZE = 15f;

    private final ForumTopicTabsView parent;
    private final BoolAnimator isSelected = new BoolAnimator(0, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 180L);
    private final ComplexReceiver textMediaReceiver;
    private final Counter counter;

    private @Nullable Tab tab;
    private @Nullable Text title;
    private @Nullable Drawable icon;
    private boolean iconOnly;

    TabView (Context context, ForumTopicTabsView parent) {
      super(context);
      this.parent = parent;
      this.textMediaReceiver = new ComplexReceiver(this, Config.MAX_ANIMATED_EMOJI_REFRESH_RATE);
      this.counter = new Counter.Builder().callback((Counter.Callback) this).build();
      RippleSupport.setTransparentSelector(this);
      setOnClickListener(v -> parent.onTabClick(this));
      setOnLongClickListener(v -> parent.onTabLongClick(this));
      setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    boolean isTopic (int topicId) {
      return tab != null && tab.type != Tab.TYPE_CREATE && tab.topicId() == topicId;
    }

    void setTab (@Nullable Tdlib tdlib, @Nullable Tab tab, boolean animated) {
      Tab previous = this.tab;
      boolean sameTab = previous != null && tab != null && previous.stableId() == tab.stableId();
      animated = animated && sameTab;
      this.tab = tab;
      textMediaReceiver.clear();
      title = null;
      icon = null;
      iconOnly = false;
      if (tab == null || tdlib == null) {
        counter.setCount(0, false, false);
        setContentDescription(null);
        return;
      }
      String contentDescription;
      switch (tab.type) {
        case Tab.TYPE_ALL: {
          contentDescription = Lang.getString(R.string.AllTopics);
          title = buildTitle(tdlib, new TdApi.FormattedText(contentDescription, new TdApi.TextEntity[0]));
          counter.setCount(0, false, animated);
          break;
        }
        case Tab.TYPE_CREATE: {
          contentDescription = Lang.getString(R.string.NewTopic);
          icon = Drawables.get(getResources(), R.drawable.baseline_add_24);
          iconOnly = true;
          counter.setCount(0, false, animated);
          break;
        }
        case Tab.TYPE_TOPIC:
        default: {
          TdApi.ForumTopic topic = tab.topic;
          TdApi.ForumTopicInfo info = topic.info;
          contentDescription = info.name;
          long customEmojiId = Tab.customEmojiId(info);
          if (info.isGeneral) {
            icon = Drawables.get(getResources(), R.drawable.baseline_hash_24);
          }
          // A hidden General topic keeps only its icon, as it does in the topic list.
          if (!(info.isGeneral && info.isHidden)) {
            TdApi.FormattedText text;
            if (customEmojiId != 0 && !info.isGeneral) {
              TdlibEmojiManager.Entry entry = tdlib.emoji().find(customEmojiId);
              String emoji = entry != null && !entry.isNotFound() && entry.value != null ? entry.value.emoji : null;
              // Text media loads the emoji itself: the character only reserves its place.
              String prefix = !StringUtils.isEmpty(emoji) ? emoji : "\u2B50";
              text = new TdApi.FormattedText(prefix + " " + info.name, new TdApi.TextEntity[] {
                new TdApi.TextEntity(0, prefix.length(), new TdApi.TextEntityTypeCustomEmoji(customEmojiId))
              });
            } else {
              text = new TdApi.FormattedText(info.name, new TdApi.TextEntity[0]);
            }
            title = buildTitle(tdlib, text);
          }
          // Mentions stay highlighted in muted topics, as in the chat list.
          boolean muted = tab.muted && topic.unreadMentionCount == 0;
          counter.setCount(topic.unreadCount, muted, animated);
          break;
        }
      }
      setContentDescription(contentDescription);
      updateSelected(false);
      if (title != null && title.hasMedia()) {
        title.requestMedia(textMediaReceiver);
      }
      requestLayout();
      invalidate();
    }

    private Text buildTitle (Tdlib tdlib, TdApi.FormattedText text) {
      return new Text.Builder(tdlib, text, null, Screen.dp(MAX_TITLE_WIDTH), Paints.robotoStyleProvider(TEXT_SIZE), this, this)
        .singleLine()
        .allBold()
        .noClickable()
        .addFlags(Text.FLAG_ELLIPSIZE_NO_FILL)
        .viewProvider(new SingleViewProvider(this))
        .build();
    }

    void updateSelected (boolean animated) {
      boolean selected = tab != null && tab.type != Tab.TYPE_CREATE && tab.topicId() == parent.selectedTopicId;
      isSelected.setValue(selected, animated);
    }

    void attach () {
      textMediaReceiver.attach();
    }

    void detach () {
      textMediaReceiver.detach();
    }

    @Override
    public void performDestroy () {
      textMediaReceiver.performDestroy();
    }

    private int contentWidth () {
      int width = 0;
      if (icon != null) {
        width += Screen.dp(ICON_SIZE);
      }
      if (title != null) {
        if (width > 0) {
          width += Screen.dp(ICON_SPACING);
        }
        width += title.getWidth();
      }
      float counterWidth = counter.getScaledWidth(Screen.dp(COUNTER_SPACING));
      return width + (int) counterWidth;
    }

    @Override
    protected void onMeasure (int widthMeasureSpec, int heightMeasureSpec) {
      int width = iconOnly ? Screen.dp(44f) : contentWidth() + Screen.dp(PADDING) * 2;
      setMeasuredDimension(width, MeasureSpec.getSize(heightMeasureSpec));
    }

    @Override
    protected void onDraw (Canvas c) {
      if (tab == null) {
        return;
      }
      final boolean rtl = Lang.rtl();
      final int width = getMeasuredWidth();
      final int centerY = getMeasuredHeight() / 2;
      final int textColor = defaultTextColor();
      int x = iconOnly ? (width - Screen.dp(ICON_SIZE)) / 2 : Screen.dp(PADDING);
      if (icon != null) {
        int iconSize = Screen.dp(ICON_SIZE);
        int iconX = rtl ? width - x - iconSize : x;
        c.save();
        float scale = (float) iconSize / (float) icon.getMinimumWidth();
        c.translate(iconX, centerY - iconSize / 2f);
        c.scale(scale, scale);
        Drawables.draw(c, icon, 0, 0, tab.type == Tab.TYPE_CREATE ?
          Paints.getPorterDuffPaint(Theme.getColor(ColorId.profileSectionActiveContent)) :
          Paints.getPorterDuffPaint(textColor));
        c.restore();
        x += iconSize;
        if (title != null) {
          x += Screen.dp(ICON_SPACING);
        }
      }
      if (title != null) {
        int textX = rtl ? width - x - title.getWidth() : x;
        title.draw(c, textX, centerY - title.getHeight() / 2, null, 1f, textMediaReceiver);
        x += title.getWidth();
      }
      if (counter.getVisibility() > 0f) {
        float counterWidth = counter.getWidth();
        float cx = x + Screen.dp(COUNTER_SPACING) + counterWidth / 2f;
        counter.draw(c, rtl ? width - cx : cx, centerY, Gravity.CENTER, 1f);
      }
    }

    // TextColorSet

    @Override
    public int defaultTextColor () {
      return ColorUtils.fromToArgb(Theme.getColor(ColorId.textLight), Theme.getColor(ColorId.profileSectionActiveContent), isSelected.getFloatValue());
    }

    // Callbacks

    @Override
    public void onInvalidateTextMedia (Text text, @Nullable TextMedia specificMedia) {
      if (text == title) {
        if (!text.invalidateMediaContent(textMediaReceiver, specificMedia)) {
          text.requestMedia(textMediaReceiver);
        }
        invalidate();
      }
    }

    @Override
    public void onCounterAppearanceChanged (Counter counter, boolean sizeChanged) {
      if (sizeChanged) {
        requestLayout();
      }
      invalidate();
    }

    @Override
    public boolean needAnimateChanges (Counter counter) {
      return getParent() != null;
    }

    @Override
    public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
      invalidate();
    }
  }
}
