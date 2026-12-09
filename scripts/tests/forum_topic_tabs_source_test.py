#!/usr/bin/env python3
"""Source-level checks for forum topic tabs (no Android/Gradle build required)."""

import unittest

from scripts.tests.private_chat_topics_source_test import java_method, read

UI = "app/src/main/java/org/thunderdog/challegram/ui/"
TELEGRAM = "app/src/main/java/org/thunderdog/challegram/telegram/"
CHAT = "app/src/main/java/org/thunderdog/challegram/component/chat/"


class ForumTopicTabsSourceTest(unittest.TestCase):
    def test_tabs_follow_the_forum_layout(self) -> None:
        tdlib = java_method(read(TELEGRAM + "Tdlib.java"), "public boolean hasForumTabs (long chatId)")
        self.assertIn("supergroup.isForum && supergroup.hasForumTabs", tdlib)

        ui = java_method(read(TELEGRAM + "TdlibUi.java"),
                         "public void openChat (final TdlibDelegate context, final @NonNull TdApi.Chat chatFinal,")
        self.assertIn("(chat.viewAsTopics && !tdlib.hasTopicTabs(chat))", ui)
        self.assertIn("messageTopicId = lastForumTab(chat.id);", ui)
        self.assertIn("isShowingForumTabs(chat.id)", ui)
        self.assertIn("MessagesController.Arguments.forForumTab(", ui)

        profile = read(UI + "ProfileController.java")
        self.assertIn("isForum, hasTabs, hasSidebar)", profile)
        self.assertNotIn("isForum, false, false)", profile)

    def test_tab_switch_reuses_the_chat_screen(self) -> None:
        controller = read(UI + "MessagesController.java")
        switch = java_method(controller, "private void switchForumTab (")
        self.assertIn("saveDraft();", switch)
        self.assertIn("resetForForumTabSwitch();", switch)
        self.assertIn("setArguments(args);", switch)
        self.assertIn("tdlib.settings().setForumLastTab(", switch)
        reset = java_method(controller, "private void resetForForumTabSwitch ()")
        self.assertIn("manager.destroy(this);", reset)
        self.assertIn("forumTabsItem,", controller)
        self.assertIn("bindForumTabs();", java_method(controller, "private void updateView ()"))

    def test_supergroup_updates_react_only_to_layout_changes(self) -> None:
        controller = read(UI + "MessagesController.java")
        updated = java_method(controller, "public void onSupergroupUpdated (final TdApi.Supergroup supergroup)")
        self.assertNotIn("navigateBack()", updated)
        self.assertIn("checkForumLayoutChanged();", updated)
        check = java_method(controller, "private void checkForumLayoutChanged ()")
        self.assertIn("isForum == knownIsForum && hasForumTabs == knownHasForumTabs", check)

        topics = read(UI + "ForumTopicsController.java")
        self.assertIn("tdlib.cache().subscribeToSupergroupUpdates(", topics)
        self.assertIn("tdlib.cache().unsubscribeFromSupergroupUpdates(", topics)

    def test_topics_never_show_the_chat_draft(self) -> None:
        input_view = java_method(read(CHAT + "InputView.java"), "public void setChat (TdApi.Chat chat")
        self.assertNotIn("chat.draftMessage", input_view)
        controller = read(UI + "MessagesController.java")
        draft = java_method(controller, "public void onChatDraftMessageChanged (")
        self.assertIn("messageTopicId == null", draft)

    def test_bot_threads_start_with_their_first_message(self) -> None:
        controller = read(UI + "MessagesController.java")
        pick = java_method(controller, "public void pickDateOrProceed (@NonNull TdApi.MessageSendOptions initialSendOptions, @Nullable String threadText")
        self.assertIn("runInSendTopic(threadText, getCurrentReplyId() != null,", pick)
        run = java_method(controller, "public void runInSendTopic (@Nullable String threadText, boolean isReply, Runnable send)")
        self.assertIn("sendTopicOverride != null || isSendingWithoutBotThread || isReply", run)
        self.assertIn("new TdApi.CreateForumTopic(chatId, name, true,", run)
        self.assertIn("sendTopicOverride = new TdApi.MessageTopicForum(info.forumTopicId);", run)
        self.assertIn("sendTopicOverride = null;", run)
        # A failed thread creation sends without one, once, instead of retrying forever.
        self.assertIn("isSendingWithoutBotThread = true;", run)
        self.assertIn("sendTopicOverride", java_method(controller, "public final TdApi.MessageTopic getMessageTopicId ()"))
        media = read("app/src/main/java/org/thunderdog/challegram/component/attach/MediaLayout.java")
        self.assertIn("target.runMediaInSendTopic(", java_method(media, "public void pickDateOrProceed ("))

        # Sends that don't pass through pickDateOrProceed start threads too: typed or tapped
        # commands, the bot's start, photos from the camera or viewer, pasted images, forwards.
        self.assertIn("needsNewBotThread(allowReply)", java_method(controller,
          "private void sendText (TdApi.FormattedText msg, boolean clearInput"))
        self.assertIn("pickDateOrProceed(Td.newSendOptions(), command, ", java_method(controller,
          "public void onCommandPressed (String command)"))
        self.assertIn("runInSendTopic(command, false,", java_method(controller,
          "private void sendBotStart (long botUserId"))
        self.assertIn("needsNewBotThread(true)", java_method(controller,
          "public boolean sendPhotosAndVideosCompressed ("))
        self.assertIn("needsNewBotThread(allowReply)", java_method(controller,
          "public void sendPhotoCompressed ("))
        self.assertIn("needsNewBotThread(true)", java_method(controller,
          "public void forwardMessage (TdApi.Message message)"))
        self.assertNotIn("tdlib.sendBotStartMessage(", controller.replace(
          java_method(controller, "private void sendBotStart (long botUserId"), ""))
        input_view = read(CHAT + "InputView.java")
        self.assertIn('controller.runInSendTopic("", replyInfo != null,', input_view)

        tabs = read(CHAT + "ForumTopicTabsView.java")
        rebuild = java_method(tabs, "private void rebuild (boolean animated)")
        self.assertIn("isBot && topic.info.isGeneral", rebuild)
        # As in other clients, the first tab of a bot is "All"; sending there starts a thread.
        self.assertIn("new Tab(Tab.TYPE_ALL, null, false)", rebuild)
        self.assertNotIn("TYPE_NEW_THREAD", tabs)
        self.assertIn("!isBot && ForumTopicActions.canCreateTopics", rebuild)

    def test_bot_threads_follow_the_official_app(self) -> None:
        controller = read(UI + "MessagesController.java")
        # Bots that keep threads to themselves take messages from "All" off thread.
        off = java_method(controller, "public boolean isOffThreadBotTab ()")
        self.assertIn("!tdlib.startsTopicsWithMessages(chat)", off)
        hint = java_method(read(CHAT + "InputView.java"), "public void updateMessageHint (")
        self.assertIn("controller.isOffThreadBotTab()", hint)
        self.assertIn("R.string.SendBotNoThread", hint)
        # A named thread can still be started from the menu.
        self.assertIn("R.id.btn_createTopic", java_method(controller, "public void onMoreItemPressed (int id)"))

        actions = read(UI + "ForumTopicActions.java")
        name = java_method(actions, "public static String botThreadName (")
        self.assertIn("BOT_THREAD_NAME_LENGTH", name)
        self.assertIn("R.string.BotNewChatMedia", name)

        # Sharing to a bot can start a thread, or go off thread, as in the official app.
        picker = read(UI + "TopicPickerController.java")
        self.assertIn("R.string.ShareSendToNewTopic", picker)
        self.assertIn("R.string.ShareSendToOffTopic", picker)
        self.assertIn("page.onTopicClick(null)", picker)
        share = read(UI + "ShareController.java")
        send = java_method(share, "private void sendMessages (boolean forceGoToChat, boolean isSingleTap, @Nullable TdApi.MessageSendOptions finalSendOptions, boolean hideAuthor")
        self.assertIn("ForumTopicActions.createBotThread(", send)
        self.assertIn("setMessageTopic(function, topic);", send)
        self.assertIn("knownTopics.isEmpty()", share)

    def test_all_tab_separates_topics(self) -> None:
        controller = read(UI + "MessagesController.java")
        need = java_method(controller, "public boolean needTopicSeparators (long chatId)")
        self.assertIn("messageTopicId == null && isShowingForumTabs(chatId)", need)

        message = read("app/src/main/java/org/thunderdog/challegram/data/TGMessage.java")
        merge = java_method(message, "public final boolean mergeWith (@Nullable TGMessage top, boolean isBottom)")
        self.assertIn("setShowTopicSeparator(needTopicSeparator(top));", merge)
        self.assertIn("if (showTopicSeparator) {", merge)
        check = java_method(message, "private boolean needTopicSeparator (@Nullable TGMessage top)")
        self.assertIn("top.forumTopicId() != forumTopicId()", check)
        padding = java_method(message, "public int getHeaderPadding ()")
        self.assertIn("getTopicSeparatorTop() + getTopicSeparatorHeight()", padding)

        # The list draws the pills, so the one of the topic being read can stay on screen.
        recycler = read("app/src/main/java/org/thunderdog/challegram/v/MessagesRecyclerView.java")
        pills = java_method(recycler, "private void drawTopicPills (")
        self.assertIn("findTopicRunStart(adapter, topPosition, topMessage)", pills)
        self.assertIn("Math.max(areaTop, topView.getTop()", pills)
        self.assertIn("drawTopicPills(c, parent, adapter, state", recycler)
        self.assertIn("findTopicPillAt(e.getX(), e.getY()) != null",
                      java_method(recycler, "public boolean onInterceptTouchEvent (MotionEvent e)"))
        self.assertIn("pill.openTopic();", java_method(recycler, "public boolean onTouchEvent (MotionEvent e)"))
        self.assertIn("messagesController().openForumTab(forumTopicId(),",
                      java_method(message, "public final void openTopic ()"))

    def test_bot_all_tab_marks_where_a_new_thread_starts(self) -> None:
        message = read("app/src/main/java/org/thunderdog/challegram/data/TGMessage.java")
        need = java_method(message, "private boolean needNewThreadSeparator ()")
        self.assertIn("(flags & FLAG_EXTRA_PADDING) != 0", need)
        self.assertIn("messagesController().startsNewThread(msg.chatId)", need)
        self.assertIn("needNewThreadSeparator() ? getNewThreadCardAreaHeight()",
                      java_method(message, "public final int getExtraPadding ()"))
        self.assertIn("R.string.BotNewThreadHint", java_method(message, "private boolean buildNewThreadCard ()"))
        controller = read(UI + "MessagesController.java")
        self.assertNotIn("BotNewChatHint", controller)
        self.assertNotIn("BotNewChatHint", read("app/src/main/res/values/strings.xml"))

    def test_tab_switch_animates_once_messages_are_shown(self) -> None:
        controller = read(UI + "MessagesController.java")
        switch = java_method(controller, "private void openForumTab (")
        self.assertIn(".withEndAction(", switch)
        self.assertIn("switchForumTab(", switch)
        body = java_method(controller, "private void switchForumTab (")
        self.assertIn("awaitingForumTabReveal = true;", body)
        self.assertIn("UI.post(forumTabRevealTimeout", body)
        self.assertIn("revealForumTab();", java_method(controller, "public void onInitialMessagesDisplayed ()"))
        self.assertIn("resetForumTabTransition();", java_method(controller, "private void updateView ()"))
        manager = read(CHAT + "MessagesManager.java")
        self.assertIn("controller.onInitialMessagesDisplayed();", manager)

    def test_tabs_do_not_start_swipe_back(self) -> None:
        controller = read(UI + "MessagesController.java")
        slide = java_method(controller, "public boolean canSlideBackFrom (NavigationController navigationController, float x, float y)")
        self.assertIn("forumTabsView.canScrollHorizontally(", slide)

    def test_all_tab_reads_topic_messages(self) -> None:
        viewer = read(TELEGRAM + "TdlibMessageViewer.java")
        view = java_method(viewer, "public void viewMessages (boolean onlyRecent, boolean forceRead, @Nullable RunnableBool after)")
        self.assertIn("TdApi.MessageSourceChatHistory.CONSTRUCTOR && context.tdlib.hasTopics(chatId)", view)
        self.assertIn("viewForumTopicMessages(visibleChat, messageIds, forceRead);", view)
        topics = java_method(viewer, "private void viewForumTopicMessages (")
        self.assertIn("new TdApi.MessageSourceForumTopicHistory()", topics)

    def test_topic_icon_options_do_not_assume_sequential_ids(self) -> None:
        actions = read(UI + "ForumTopicActions.java")
        self.assertNotIn("R.id.btn_stickerIcon0 +", actions)
        self.assertNotIn("id - R.id.btn_stickerIcon0", actions)
        self.assertIn("Td.customEmojiId(stickers[index])", actions)


if __name__ == "__main__":
    unittest.main()
