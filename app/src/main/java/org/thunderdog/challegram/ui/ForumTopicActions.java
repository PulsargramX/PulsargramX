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

import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.navigation.ViewController.OptionColor;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.tool.UI;

import java.util.ArrayList;

import me.vkryl.core.collection.IntList;
import me.vkryl.core.lambda.RunnableData;
import me.vkryl.core.lambda.RunnableInt;
import tgx.td.Td;

/** Topic permissions and actions shared by the topic list and the topic tabs of a chat. */
public final class ForumTopicActions {
  private static final int MAX_TOPIC_NAME_LENGTH = 128;
  private static final int[] TOPIC_COLORS = {
    0x6FB9F0, // Blue
    0xFFD67E, // Yellow
    0xCB86DB, // Purple
    0x8EEE98, // Green
    0xFF93B2, // Pink
    0xFB6F5F  // Red
  };

  private static final int[] ICON_OPTION_IDS = {
    R.id.btn_stickerIcon0, R.id.btn_stickerIcon1, R.id.btn_stickerIcon2, R.id.btn_stickerIcon3,
    R.id.btn_stickerIcon4, R.id.btn_stickerIcon5, R.id.btn_stickerIcon6, R.id.btn_stickerIcon7,
    R.id.btn_stickerIcon8, R.id.btn_stickerIcon9, R.id.btn_stickerIcon10, R.id.btn_stickerIcon11
  };

  private ForumTopicActions () { }

  // Permissions

  private static boolean botAllowsUserTopics (Tdlib tdlib, @Nullable TdApi.Chat chat) {
    TdApi.User user = tdlib.chatUser(chat);
    return user != null &&
      user.type.getConstructor() == TdApi.UserTypeBot.CONSTRUCTOR &&
      ((TdApi.UserTypeBot) user.type).allowsUsersToCreateTopics;
  }

  public static boolean canCreateTopics (Tdlib tdlib, @Nullable TdApi.Chat chat) {
    if (chat == null) {
      return false;
    }
    if (tdlib.isPrivateChatWithTopics(chat)) {
      return botAllowsUserTopics(tdlib, chat);
    }
    TdApi.ChatMemberStatus status = tdlib.chatStatus(chat.id);
    if (status == null) {
      return false;
    }
    switch (status.getConstructor()) {
      case TdApi.ChatMemberStatusCreator.CONSTRUCTOR:
        return true;
      case TdApi.ChatMemberStatusAdministrator.CONSTRUCTOR:
        return ((TdApi.ChatMemberStatusAdministrator) status).rights.canManageTopics ||
          chat.permissions != null && chat.permissions.canCreateTopics;
      case TdApi.ChatMemberStatusMember.CONSTRUCTOR:
        return chat.permissions != null && chat.permissions.canCreateTopics;
      case TdApi.ChatMemberStatusRestricted.CONSTRUCTOR:
        // A restriction can only narrow the group's own permissions.
        return chat.permissions != null && chat.permissions.canCreateTopics &&
          ((TdApi.ChatMemberStatusRestricted) status).permissions.canCreateTopics;
      default:
        return false;
    }
  }

  /** Administration of every topic: pinning, closing and editing topics of other members. */
  public static boolean canManageTopics (Tdlib tdlib, @Nullable TdApi.Chat chat) {
    // Private bot topic capability doesn't grant forum administration rights.
    if (chat == null || tdlib.isPrivateChatWithTopics(chat)) {
      return false;
    }
    TdApi.ChatMemberStatus status = tdlib.chatStatus(chat.id);
    if (status == null) {
      return false;
    }
    switch (status.getConstructor()) {
      case TdApi.ChatMemberStatusCreator.CONSTRUCTOR:
        return true;
      case TdApi.ChatMemberStatusAdministrator.CONSTRUCTOR:
        return ((TdApi.ChatMemberStatusAdministrator) status).rights.canManageTopics;
      default:
        return false;
    }
  }

  /** Members may rename, re-icon, close and reopen the topics they created. */
  public static boolean canEditTopic (Tdlib tdlib, @Nullable TdApi.Chat chat, TdApi.ForumTopic topic) {
    if (canManageTopics(tdlib, chat)) {
      return true;
    }
    return chat != null && !tdlib.isPrivateChatWithTopics(chat) &&
      topic.info.isOutgoing && !topic.info.isGeneral;
  }

  public static boolean canDeleteTopic (Tdlib tdlib, @Nullable TdApi.Chat chat, TdApi.ForumTopic topic) {
    if (chat == null || topic.info.isGeneral) {
      return false;
    }
    if (tdlib.isPrivateChatWithTopics(chat)) {
      return botAllowsUserTopics(tdlib, chat);
    }
    // TDLib requires the right to delete messages, unless the topic is the
    // member's own and contains only a few of their messages: the server checks that.
    if (topic.info.isOutgoing) {
      return true;
    }
    TdApi.ChatMemberStatus status = tdlib.chatStatus(chat.id);
    if (status == null) {
      return false;
    }
    switch (status.getConstructor()) {
      case TdApi.ChatMemberStatusCreator.CONSTRUCTOR:
        return true;
      case TdApi.ChatMemberStatusAdministrator.CONSTRUCTOR:
        return ((TdApi.ChatMemberStatusAdministrator) status).rights.canDeleteMessages;
      default:
        return false;
    }
  }

  // Options

  /**
   * Shows the actions available for a topic.
   *
   * @param onDeleted Receives the identifier of a topic once the server has deleted it.
   */
  public static void showTopicOptions (ViewController<?> context, TdApi.Chat chat,
                                       TdApi.ForumTopic topic, @Nullable RunnableInt onDeleted) {
    final Tdlib tdlib = context.tdlib();
    IntList ids = new IntList(8);
    IntList icons = new IntList(8);
    IntList colors = new IntList(8);
    ArrayList<String> strings = new ArrayList<>(8);

    boolean canManage = canManageTopics(tdlib, chat);
    boolean canEdit = canEditTopic(tdlib, chat, topic);

    if (canManage) {
      if (topic.isPinned) {
        add(ids, icons, colors, strings, R.id.btn_unpinTopic, R.drawable.deproko_baseline_pin_undo_24, OptionColor.NORMAL, R.string.UnpinTopic);
      } else {
        add(ids, icons, colors, strings, R.id.btn_pinTopic, R.drawable.deproko_baseline_pin_24, OptionColor.NORMAL, R.string.PinTopic);
      }
    }

    boolean isMuted = tdlib.forumTopicNeedsMuteIcon(chat.id, topic);
    if (isMuted) {
      add(ids, icons, colors, strings, R.id.btn_unmuteTopic, R.drawable.baseline_notifications_24, OptionColor.NORMAL, R.string.Unmute);
    } else {
      add(ids, icons, colors, strings, R.id.btn_muteTopic, R.drawable.baseline_notifications_off_24, OptionColor.NORMAL, R.string.Mute);
    }

    if (canEdit) {
      add(ids, icons, colors, strings, R.id.btn_editTopic, R.drawable.baseline_edit_24, OptionColor.NORMAL, R.string.EditTopic);
      if (!topic.info.isGeneral) {
        add(ids, icons, colors, strings, R.id.btn_editTopicIcon, R.drawable.baseline_palette_24, OptionColor.NORMAL, R.string.ChangeTopicIcon);
      }
      if (topic.info.isClosed) {
        add(ids, icons, colors, strings, R.id.btn_reopenTopic, R.drawable.baseline_lock_24, OptionColor.NORMAL, R.string.ReopenTopic);
      } else {
        add(ids, icons, colors, strings, R.id.btn_closeTopic, R.drawable.baseline_lock_24, OptionColor.NORMAL, R.string.CloseTopic);
      }
    }

    if (canDeleteTopic(tdlib, chat, topic)) {
      add(ids, icons, colors, strings, R.id.btn_deleteTopic, R.drawable.baseline_delete_24, OptionColor.RED, R.string.DeleteTopic);
    }

    context.showOptions(topic.info.name, ids.get(), strings.toArray(new String[0]), colors.get(), icons.get(), (itemView, id) -> {
      if (id == R.id.btn_pinTopic || id == R.id.btn_unpinTopic) {
        send(tdlib, new TdApi.ToggleForumTopicIsPinned(chat.id, topic.info.forumTopicId, id == R.id.btn_pinTopic));
      } else if (id == R.id.btn_muteTopic || id == R.id.btn_unmuteTopic) {
        setTopicMuted(tdlib, chat.id, topic, id == R.id.btn_muteTopic);
      } else if (id == R.id.btn_closeTopic || id == R.id.btn_reopenTopic) {
        send(tdlib, new TdApi.ToggleForumTopicIsClosed(chat.id, topic.info.forumTopicId, id == R.id.btn_closeTopic));
      } else if (id == R.id.btn_editTopic) {
        showRenameDialog(context, topic);
      } else if (id == R.id.btn_editTopicIcon) {
        showIconPicker(context, topic);
      } else if (id == R.id.btn_deleteTopic) {
        confirmDeleteTopic(context, topic, onDeleted);
      }
      return true;
    });
  }

  private static void add (IntList ids, IntList icons, IntList colors, ArrayList<String> strings,
                           int id, int icon, int color, int string) {
    ids.append(id);
    icons.append(icon);
    colors.append(color);
    strings.add(Lang.getString(string));
  }

  private static void send (Tdlib tdlib, TdApi.Function<TdApi.Ok> function) {
    tdlib.send(function, (ok, error) -> {
      if (error != null) {
        UI.showError(error);
      }
    });
  }

  private static void setTopicMuted (Tdlib tdlib, long chatId, TdApi.ForumTopic topic, boolean mute) {
    TdApi.ChatNotificationSettings current = topic.notificationSettings;
    TdApi.ChatNotificationSettings settings = current != null ?
      new TdApi.ChatNotificationSettings(
        current.useDefaultMuteFor, current.muteFor,
        current.useDefaultSound, current.soundId,
        current.useDefaultShowPreview, current.showPreview,
        current.useDefaultMuteStories, current.muteStories,
        current.useDefaultStorySound, current.storySoundId,
        current.useDefaultShowStoryPoster, current.showStoryPoster,
        current.useDefaultDisablePinnedMessageNotifications, current.disablePinnedMessageNotifications,
        current.useDefaultDisableMentionNotifications, current.disableMentionNotifications
      ) : new TdApi.ChatNotificationSettings();
    if (current == null) {
      settings.useDefaultSound = true;
      settings.useDefaultShowPreview = true;
      settings.useDefaultMuteStories = true;
      settings.useDefaultStorySound = true;
      settings.useDefaultShowStoryPoster = true;
      settings.useDefaultDisablePinnedMessageNotifications = true;
      settings.useDefaultDisableMentionNotifications = true;
    }
    // An unmuted topic in a muted group must override the group, not inherit it.
    settings.useDefaultMuteFor = false;
    settings.muteFor = mute ? Integer.MAX_VALUE : 0;
    send(tdlib, new TdApi.SetForumTopicNotificationSettings(chatId, topic.info.forumTopicId, settings));
  }

  public static int randomTopicColor () {
    return TOPIC_COLORS[(int) (Math.random() * TOPIC_COLORS.length)];
  }

  private static final int BOT_THREAD_NAME_LENGTH = 16;

  /**
   * Names a thread started by a message to a bot after that message, cut as the official app does.
   * The name is only a placeholder: threads are created with an implicit name the bot may change.
   *
   * @param text The sent text or caption.
   * @param isMedia Whether the message is media, used when there is no text.
   */
  public static String botThreadName (@Nullable String text, boolean isMedia) {
    String name = text != null ? text.trim() : "";
    if (name.isEmpty()) {
      return Lang.getString(isMedia ? R.string.BotNewChatMedia : R.string.BotNewChat);
    }
    if (name.length() > BOT_THREAD_NAME_LENGTH) {
      return name.substring(0, BOT_THREAD_NAME_LENGTH) + "...";
    }
    return name;
  }

  /** Starts a thread with a bot, named after its first message. */
  public static void createBotThread (Tdlib tdlib, long chatId, String name,
                                      RunnableData<TdApi.ForumTopicInfo> onCreated,
                                      RunnableData<TdApi.Error> onError) {
    tdlib.send(new TdApi.CreateForumTopic(chatId, name, true, new TdApi.ForumTopicIcon(randomTopicColor(), 0)), onCreated, onError);
  }

  // Dialogs

  private static boolean isValidName (String name) {
    return !name.isEmpty() && name.length() <= MAX_TOPIC_NAME_LENGTH;
  }

  /**
   * Asks for the name of a new topic and creates it.
   *
   * @param after Receives the created topic on the UI thread.
   */
  public static void showCreateTopicDialog (ViewController<?> context, long chatId,
                                            @Nullable RunnableData<TdApi.ForumTopicInfo> after) {
    final Tdlib tdlib = context.tdlib();
    context.openInputAlert(
      Lang.getString(R.string.NewTopic),
      Lang.getString(R.string.TopicNameHint),
      R.string.Done,
      R.string.Cancel,
      null,
      (inputView, result) -> {
        String name = result.trim();
        if (!isValidName(name)) {
          inputView.setInErrorState(true);
          return false;
        }
        int color = randomTopicColor();
        tdlib.send(new TdApi.CreateForumTopic(chatId, name, false, new TdApi.ForumTopicIcon(color, 0)), (info, error) -> {
          if (error != null) {
            UI.showError(error);
          } else if (after != null) {
            tdlib.ui().post(() -> after.runWithData(info));
          }
        });
        return true;
      },
      true
    );
  }

  private static void showRenameDialog (ViewController<?> context, TdApi.ForumTopic topic) {
    final Tdlib tdlib = context.tdlib();
    context.openInputAlert(
      Lang.getString(R.string.EditTopic),
      Lang.getString(R.string.TopicNameHint),
      R.string.Done,
      R.string.Cancel,
      topic.info.name,
      (inputView, result) -> {
        String name = result.trim();
        if (!isValidName(name)) {
          inputView.setInErrorState(true);
          return false;
        }
        send(tdlib, new TdApi.EditForumTopic(topic.info.chatId, topic.info.forumTopicId, name, false, 0));
        return true;
      },
      true
    );
  }

  private static void showIconPicker (ViewController<?> context, TdApi.ForumTopic topic) {
    final Tdlib tdlib = context.tdlib();
    tdlib.send(new TdApi.GetForumTopicDefaultIcons(), (stickers, error) -> {
      if (error != null) {
        UI.showError(error);
        return;
      }
      context.runOnUiThreadOptional(() -> showIconPicker(context, topic, stickers.stickers));
    });
  }

  private static void showIconPicker (ViewController<?> context, TdApi.ForumTopic topic, TdApi.Sticker[] stickers) {
    final Tdlib tdlib = context.tdlib();
    boolean hasCustomEmoji = topic.info.icon != null && topic.info.icon.customEmojiId != 0;
    int count = Math.min(stickers.length, ICON_OPTION_IDS.length);
    IntList ids = new IntList(count + 1);
    IntList icons = new IntList(count + 1);
    ArrayList<String> strings = new ArrayList<>(count + 1);
    if (hasCustomEmoji) {
      ids.append(R.id.btn_resetIcon);
      icons.append(R.drawable.baseline_undo_24);
      strings.add(Lang.getString(R.string.ResetTopicIcon));
    }
    for (int i = 0; i < count; i++) {
      ids.append(ICON_OPTION_IDS[i]);
      icons.append(0);
      strings.add(stickers[i].emoji);
    }
    context.showOptions(Lang.getString(R.string.ChangeTopicIcon), ids.get(), strings.toArray(new String[0]), null, icons.get(), (itemView, id) -> {
      long customEmojiId;
      if (id == R.id.btn_resetIcon) {
        customEmojiId = 0;
      } else {
        int index = indexOf(ICON_OPTION_IDS, id);
        if (index < 0 || index >= count) {
          return true;
        }
        customEmojiId = Td.customEmojiId(stickers[index]);
      }
      send(tdlib, new TdApi.EditForumTopic(topic.info.chatId, topic.info.forumTopicId, topic.info.name, true, customEmojiId));
      return true;
    });
  }

  private static int indexOf (int[] array, int value) {
    for (int i = 0; i < array.length; i++) {
      if (array[i] == value) {
        return i;
      }
    }
    return -1;
  }

  private static void confirmDeleteTopic (ViewController<?> context, TdApi.ForumTopic topic,
                                          @Nullable RunnableInt onDeleted) {
    final Tdlib tdlib = context.tdlib();
    final long chatId = topic.info.chatId;
    final int topicId = topic.info.forumTopicId;
    context.showConfirm(Lang.getStringBold(R.string.DeleteTopicConfirm, topic.info.name), Lang.getString(R.string.Delete), R.drawable.baseline_delete_24, OptionColor.RED, () ->
      tdlib.send(new TdApi.DeleteForumTopic(chatId, topicId), (ok, error) -> {
        if (error != null) {
          UI.showError(error);
          return;
        }
        tdlib.ui().post(() -> {
          tdlib.removeCachedForumTopic(chatId, topicId);
          if (onDeleted != null) {
            onDeleted.runWithInt(topicId);
          }
        });
      })
    );
  }

}
