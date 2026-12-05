#!/usr/bin/env python3
"""Exercise the emoji panel search: pull-down reveal, set links and keyboard height."""

import shutil
import unittest

from ime_animation_behavior_test import run_java
from message_options_keyboard_source_test import java_method, read

LAYOUT = "app/src/main/java/org/thunderdog/challegram/widget/EmojiLayout.java"
SEARCH = "app/src/main/java/org/thunderdog/challegram/widget/emoji/EmojiLayoutSearch.java"
FRAME = "app/src/main/java/org/thunderdog/challegram/widget/KeyboardFrameLayout.java"


def strip_annotations(source: str) -> str:
    return source.replace("@NonNull ", "").replace("@Nullable ", "")


@unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "Requires a JDK")
class EmojiPanelSearchTest(unittest.TestCase):
    def test_pulling_the_list_reveals_search_like_the_hidden_archive(self) -> None:
        layout = read(LAYOUT)
        methods = "\n".join(java_method(layout, signature) for signature in (
            "private void setSearchBarOffset (",
            "private void moveSearchBarBy (",
            "private void applySearchBarOffset (",
            "private void settleSearchBar (",
            "public void onNestedScrollAccepted (@NonNull View child, @NonNull View target, int axes, int type)",
            "public void onStopNestedScroll (@NonNull View target, int type)",
            "public void onNestedScroll (@NonNull View target, int dxConsumed, int dyConsumed, int dxUnconsumed, int dyUnconsumed, int type, @NonNull int[] consumed)",
            "public void onNestedPreScroll (@NonNull View target, int dx, int dy, @NonNull int[] consumed, int type)",
            "public boolean onNestedPreFling (",
        ))
        harness = r"""
public class ImeAnimationTest {
  static class View {
    static final int VISIBLE = 0, INVISIBLE = 4, GONE = 8;
    float translationY;
    int visibility = VISIBLE;
    boolean canScrollUp;
    void setTranslationY(float y) { translationY = y; }
    void setVisibility(int visibility) { this.visibility = visibility; }
    int getVisibility() { return visibility; }
    boolean canScrollVertically(int direction) { return direction < 0 && canScrollUp; }
  }
  static class EmojiSearchBarView extends View {
    float reveal;
    static int getBarHeight() { return 48; }
    void setRevealFactor(float factor) { reveal = factor; }
  }
  static class ViewCompat {
    static final int TYPE_TOUCH = 0, TYPE_NON_TOUCH = 1;
  }
  static class NestedScrollingParentHelper {
    void onNestedScrollAccepted(View child, View target, int axes, int type) {}
    void onStopNestedScroll(View target, int type) {}
  }
  static class AnimatorUtils {
    static final Object DECELERATE_INTERPOLATOR = null;
  }
  interface Target {
    void onFactorChanged(int id, float factor, float fraction, FactorAnimator callee);
  }
  static class FactorAnimator {
    final int id;
    final Target target;
    float factor, toFactor;
    boolean animating;
    FactorAnimator(int id, Target target, Object interpolator, long duration, float factor) {
      this.id = id;
      this.target = target;
      this.factor = factor;
    }
    void animateTo(float toFactor) {
      this.toFactor = toFactor;
      this.animating = factor != toFactor;
    }
    boolean isAnimating() { return animating; }
    boolean cancel() {
      boolean wasAnimating = animating;
      animating = false;
      return wasAnimating;
    }
    void forceFactor(float factor) {
      cancel();
      if (this.factor != factor) {
        this.factor = factor;
        target.onFactorChanged(id, factor, 1f, this);
      }
    }
    void finish() {
      if (animating) {
        animating = false;
        factor = toFactor;
        target.onFactorChanged(id, factor, 1f, this);
      }
    }
  }
  static class Layout extends View implements Target {
    static final int SEARCH_BAR_ANIMATOR = 2;
    final View pager = new View();
    final EmojiSearchBarView searchBarView = new EmojiSearchBarView();
    final NestedScrollingParentHelper nestedScrollingHelper = new NestedScrollingParentHelper();
    float searchBarOffset;
    FactorAnimator searchBarAnimator;
    boolean isRevealDragging, isRevealArmed, isRevealFlinging;
    boolean canReveal = true;
    int hintUpdates;
    boolean canRevealSearchBar(View target) { return canReveal; }
    void updateSearchBarHint() { hintUpdates++; }
    public void onFactorChanged(int id, float factor, float fraction, FactorAnimator callee) {
      if (id == SEARCH_BAR_ANIMATOR) applySearchBarOffset(factor);
    }
    void finishAnimation() {
      if (searchBarAnimator != null) searchBarAnimator.finish();
    }
    int drag(View list, int dy) {
      int[] consumed = new int[2];
      if (dy > 0) {
        onNestedPreScroll(list, 0, dy, consumed, ViewCompat.TYPE_TOUCH);
      } else {
        onNestedScroll(list, 0, 0, 0, dy, ViewCompat.TYPE_TOUCH, consumed);
      }
      return consumed[1];
    }
    __METHODS__
  }
  static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
  static Layout startDrag(View list) {
    Layout layout = new Layout();
    layout.onNestedScrollAccepted(layout, list, 2, ViewCompat.TYPE_TOUCH);
    return layout;
  }
  static void release(Layout layout, View list) {
    layout.onStopNestedScroll(list, ViewCompat.TYPE_TOUCH);
    layout.finishAnimation();
  }
  public static void main(String[] args) {
    View list = new View();

    Layout layout = startDrag(list);
    check(layout.drag(list, -20) == -20, "Pulling at the top must move the bar with the finger");
    check(layout.pager.translationY == 20f, "The lists must move down with the bar");
    check(layout.searchBarView.translationY == -28f, "The bar must slide out from under the header");
    check(layout.searchBarView.visibility == View.VISIBLE, "A partly pulled bar must be visible");
    check(layout.hintUpdates == 1, "The bar must show the hint of the current page");
    check(layout.drag(list, -40) == -28, "The bar must stop at its height, leaving the rest to the list");
    release(layout, list);
    check(layout.searchBarOffset == 48f, "A fully pulled bar must stay revealed");

    check(layout.drag(list, 30) == 30, "Scrolling the list must hide the revealed bar first");
    check(layout.searchBarOffset == 18f, "The bar must follow the scroll");
    check(layout.drag(list, 30) == 18, "The list must scroll once the bar is hidden");
    check(layout.searchBarOffset == 0f && layout.searchBarView.visibility == View.INVISIBLE,
      "A hidden bar must not draw under the header");

    layout = startDrag(list);
    layout.drag(list, -20);
    release(layout, list);
    check(layout.searchBarOffset == 0f, "Releasing before half the bar must hide it, like the archive");

    layout = startDrag(list);
    layout.drag(list, -30);
    release(layout, list);
    check(layout.searchBarOffset == 48f, "Releasing past half the bar must reveal it");

    View scrolledList = new View();
    scrolledList.canScrollUp = true;
    layout = startDrag(scrolledList);
    scrolledList.canScrollUp = false;
    check(layout.drag(scrolledList, -20) == 0, "Reaching the top mid-drag must not reveal the bar");
    check(layout.searchBarOffset == 0f, "Only drags starting at the top reveal the bar");

    layout = new Layout();
    layout.onNestedScrollAccepted(layout, list, 2, ViewCompat.TYPE_NON_TOUCH);
    int[] consumed = new int[2];
    layout.onNestedScroll(list, 0, 0, 0, -40, ViewCompat.TYPE_NON_TOUCH, consumed);
    check(consumed[1] == 0 && layout.searchBarOffset == 0f, "Flings must never reveal the bar");

    layout = new Layout();
    layout.canReveal = false;
    layout.onNestedScrollAccepted(layout, list, 2, ViewCompat.TYPE_TOUCH);
    check(layout.drag(list, -20) == 0, "Sections without search must keep the default overscroll");

    layout = startDrag(list);
    layout.drag(list, -20);
    check(layout.onNestedPreFling(list, 0, -1000), "A downward fling must finish revealing the bar");
    layout.onStopNestedScroll(list, ViewCompat.TYPE_TOUCH);
    layout.finishAnimation();
    check(layout.searchBarOffset == 48f, "Releasing after the fling must not hide the bar again");

    layout = startDrag(list);
    layout.drag(list, -30);
    check(!layout.onNestedPreFling(list, 0, 1000), "An upward fling must scroll the list");
    layout.onNestedScrollAccepted(layout, list, 2, ViewCompat.TYPE_NON_TOUCH);
    layout.onStopNestedScroll(list, ViewCompat.TYPE_TOUCH);
    check(layout.searchBarOffset == 30f, "A fling in progress must not be interrupted by snapping");
    consumed = new int[2];
    layout.onNestedPreScroll(list, 0, 50, consumed, ViewCompat.TYPE_NON_TOUCH);
    check(consumed[1] == 30 && layout.searchBarOffset == 0f, "The fling must hide the bar before scrolling");
    layout.onStopNestedScroll(list, ViewCompat.TYPE_NON_TOUCH);
    check(layout.searchBarOffset == 0f, "The hidden bar must stay hidden after the fling");
  }
}
"""
        harness = harness.replace("__METHODS__", strip_annotations(methods))
        run_java(harness)

    def test_sticker_set_links_and_names(self) -> None:
        search = read(SEARCH)
        start = search.index("  private static final Pattern STICKER_SET_LINK")
        patterns = search[start:search.index("  /**", start)]
        parse = java_method(search, "public static @Nullable String parseStickerSetName (")
        harness = r"""
import java.util.regex.*;
public class ImeAnimationTest {
  __PATTERNS__
  __PARSE__
  static void expect(String query, String name) {
    String result = parseStickerSetName(query);
    if (name == null ? result != null : !name.equals(result)) {
      throw new AssertionError(query + " -> " + result + ", expected " + name);
    }
  }
  public static void main(String[] args) {
    expect("https://t.me/addstickers/HotCherry", "HotCherry");
    expect("t.me/addstickers/HotCherry", "HotCherry");
    expect("telegram.me/addemoji/Animals_by_bot/", "Animals_by_bot");
    expect("HTTP://T.ME/addstickers/HotCherry?startapp", "HotCherry");
    expect("addstickers/HotCherry", "HotCherry");
    expect("tg://addstickers?set=HotCherry", "HotCherry");
    expect("  t.me/addstickers/HotCherry  ", "HotCherry");
    expect("HotCherry", null);
    expect("fox", null);
    expect("cat", null);
    expect("ca", null);
    expect("hot cherry", null);
    expect("9lives", null);
    expect("t.me/somechannel", null);
    expect("https://example.com/addstickers/HotCherry", null);
    expect("", null);
    expect(null, null);
  }
}
"""
        harness = harness.replace("__PATTERNS__", patterns)
        harness = harness.replace("__PARSE__", strip_annotations(parse))
        run_java(harness)

    def test_panel_follows_the_search_keyboard(self) -> None:
        frame = java_method(read(FRAME), "private int getKeyboardHeight ()")
        panel = java_method(read(LAYOUT), "public int getSearchInputPanelHeight (")
        follow = java_method(read(LAYOUT), "public int getSearchPanelHeight (")
        harness = r"""
public class ImeAnimationTest {
  static class Keyboard {
    static int size = 300;
    static int getSize() { return size; }
  }
  static class Screen {
    static int height = 900;
    static int dp(float dp) { return Math.round(dp); }
    static int currentHeight() { return height; }
  }
  static class EmojiLayoutSearch {
    interface Mode { int NONE = 0, EMOJI = 1, STICKERS = 2; }
    int mode = Mode.EMOJI, rowHeight = 45;
    int getMode() { return mode; }
    int getRowHeight(int width) { return rowHeight; }
  }
  static class EmojiLayout {
    boolean searchImeCompact;
    EmojiLayoutSearch search = new EmojiLayoutSearch();
    static int getHeaderSize() { return 47; }
    static int getHeaderPadding() { return 6; }
    int getMeasuredWidth() { return 400; }
    __PANEL__
    __FOLLOW__
  }
  static class Content {
    final EmojiLayout emojiLayout = new EmojiLayout();
  }
  static class Frame {
    final Content contentView = new Content();
    int extraBottomInset = 24, extraBottomInsetWithoutIme = 24;
    __FRAME__
  }
  static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
  public static void main(String[] args) {
    Frame frame = new Frame();
    EmojiLayout layout = frame.contentView.emojiLayout;
    check(frame.getKeyboardHeight() == 324, "The panel keeps its height while no IME is shown");
    layout.searchImeCompact = true;
    check(frame.getKeyboardHeight() == 324, "A search without its keyboard browses at full height");

    final int compact = 47 + 6 + 45 * 3 - 11;
    frame.extraBottomInset = 24 + 150;
    int expected = 300 + Math.round((compact - 300) * .5f);
    check(frame.getKeyboardHeight() - frame.extraBottomInset == expected, "Half a keyboard shrinks the panel halfway");
    int previous = frame.getKeyboardHeight();
    for (int inset = 24; inset <= 324; inset += 10) {
      frame.extraBottomInset = inset;
      int total = frame.getKeyboardHeight();
      check(Math.abs(total - (324 + Math.round((compact * (inset - 24)) / 300f))) <= 1, "Total height grows steadily with the keyboard: " + inset);
    }
    frame.extraBottomInset = 324;
    check(frame.getKeyboardHeight() - frame.extraBottomInset == compact, "Typing keeps the search header and three emoji rows");
    layout.search.mode = EmojiLayoutSearch.Mode.STICKERS;
    layout.search.rowHeight = 80;
    check(frame.getKeyboardHeight() - frame.extraBottomInset == 47 + 6 + 80 * 2 - 20, "Typing keeps the search header and two sticker rows");
    Screen.height = 500;
    check(frame.getKeyboardHeight() - frame.extraBottomInset == 125, "Short screens keep the chat visible above the panel");
    Keyboard.size = 90;
    frame.extraBottomInset = 24 + 90;
    check(frame.getKeyboardHeight() - frame.extraBottomInset <= 90, "The panel never grows past the keyboard it replaces");
    layout.searchImeCompact = false;
    check(frame.getKeyboardHeight() == 90 + 24 + 90, "The message keyboard keeps the regular height");
  }
}
"""
        harness = harness.replace("__PANEL__", panel).replace("__FOLLOW__", follow).replace("__FRAME__", frame)
        run_java(harness)


if __name__ == "__main__":
    unittest.main()
