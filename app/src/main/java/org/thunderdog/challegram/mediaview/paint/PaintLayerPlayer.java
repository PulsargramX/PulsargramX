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

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.UiThread;
import androidx.annotation.WorkerThread;

import org.thunderdog.challegram.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Plays animated layers of a {@link PaintState} shown in a view. Frames are decoded on a shared
 * worker thread into two buffers per layer original and handed to the layers as frame overrides.
 * The next frame is requested only after the view has drawn the current one, so a buffer is never
 * written while it is shown.
 */
public final class PaintLayerPlayer {
  private static final long FRAME_DELAY_MS = 33;

  private static Handler worker;

  private static synchronized Handler worker () {
    if (worker == null) {
      HandlerThread thread = new HandlerThread("PaintLayerPlayer");
      thread.start();
      worker = new Handler(thread.getLooper());
    }
    return worker;
  }

  private final View view;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final Runnable tick = this::requestFrame;

  // UI thread
  private @Nullable PaintState state;
  private boolean attached;
  private boolean requestPending, tickScheduled;
  private int generation;
  private long startTime = -1;
  private final Map<String, Bitmap> currentFrames = new HashMap<>();

  // Worker thread
  private final Map<String, Track> tracks = new HashMap<>();

  public PaintLayerPlayer (View view) {
    this.view = view;
  }

  @UiThread
  public void setPaintState (@Nullable PaintState state) {
    if (this.state == state) {
      return;
    }
    clearOverrides(this.state);
    this.state = state;
    currentFrames.clear();
    generation++;
    requestPending = false;
    cancelTick();
  }

  @UiThread
  public void setAttached (boolean attached) {
    if (this.attached == attached) {
      return;
    }
    this.attached = attached;
    if (!attached) {
      clearOverrides(state);
      currentFrames.clear();
      generation++;
      requestPending = false;
      startTime = -1;
      cancelTick();
      worker().post(this::releaseTracks);
    }
  }

  /** Call from the view's {@code onDraw}, before drawing the state. */
  @UiThread
  public void onDraw () {
    if (!attached || state == null || requestPending || tickScheduled || !state.hasAnimatedLayers()) {
      return;
    }
    applyFrames();
    tickScheduled = true;
    ui.postDelayed(tick, startTime == -1 ? 0 : FRAME_DELAY_MS);
  }

  private void cancelTick () {
    if (tickScheduled) {
      tickScheduled = false;
      ui.removeCallbacks(tick);
    }
  }

  @UiThread
  private void applyFrames () {
    PaintState state = this.state;
    if (state == null || currentFrames.isEmpty()) {
      return;
    }
    for (MediaEntity media : state.collectMedia(true, 0)) {
      media.setFrameOverride(currentFrames.get(media.animationAsset));
    }
  }

  private static void clearOverrides (@Nullable PaintState state) {
    if (state != null) {
      for (MediaEntity media : state.collectMedia(false, 0)) {
        media.setFrameOverride(null);
      }
    }
  }

  @UiThread
  private void requestFrame () {
    tickScheduled = false;
    PaintState state = this.state;
    if (!attached || state == null) {
      return;
    }
    List<MediaEntity> sources = new ArrayList<>();
    List<String> assets = new ArrayList<>();
    for (MediaEntity media : state.collectMedia(true, 0)) {
      if (!assets.contains(media.animationAsset)) {
        assets.add(media.animationAsset);
        sources.add(media);
      }
    }
    if (sources.isEmpty()) {
      return;
    }
    long now = SystemClock.uptimeMillis();
    if (startTime == -1) {
      startTime = now;
    }
    final long timeMs = now - startTime;
    final int requestGeneration = generation;
    requestPending = true;
    worker().post(() -> {
      Map<String, Bitmap> frames = decode(sources, timeMs);
      ui.post(() -> {
        if (generation != requestGeneration) {
          return;
        }
        requestPending = false;
        currentFrames.clear();
        currentFrames.putAll(frames);
        applyFrames();
        view.invalidate();
      });
    });
  }

  private static final class Track {
    final @Nullable PaintLayerAnimation animation;
    final Bitmap[] buffers = new Bitmap[2];
    int nextBuffer;
    long lastTimeMs = -1;

    Track (@Nullable PaintLayerAnimation animation) {
      this.animation = animation;
    }

    void release () {
      if (animation != null) {
        animation.close();
      }
      // Buffers may still be drawn by the view; they are left to the garbage collector.
    }
  }

  @WorkerThread
  private Map<String, Bitmap> decode (List<MediaEntity> sources, long timeMs) {
    Map<String, Bitmap> frames = new HashMap<>();
    List<String> used = new ArrayList<>(sources.size());
    for (MediaEntity source : sources) {
      used.add(source.animationAsset);
      Track track = tracks.get(source.animationAsset);
      if (track == null) {
        PaintLayerAnimation animation = null;
        try {
          animation = PaintLayerAnimation.open(source);
        } catch (Throwable t) {
          Log.e("Unable to play an animated layer", t);
        }
        track = new Track(animation);
        tracks.put(source.animationAsset, track);
      }
      if (track.animation == null || timeMs < track.lastTimeMs) {
        continue;
      }
      Bitmap frame;
      try {
        frame = track.animation.frameAt(timeMs);
      } catch (Throwable t) {
        Log.e("Unable to decode an animated layer", t);
        frame = null;
      }
      if (frame == null) {
        continue;
      }
      track.lastTimeMs = timeMs;
      Bitmap buffer = track.buffers[track.nextBuffer];
      if (buffer == null || buffer.getWidth() != frame.getWidth() || buffer.getHeight() != frame.getHeight()) {
        try {
          buffer = Bitmap.createBitmap(frame.getWidth(), frame.getHeight(), Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
          Log.e("Unable to allocate a layer frame", t);
          continue;
        }
        track.buffers[track.nextBuffer] = buffer;
      }
      buffer.eraseColor(0);
      new Canvas(buffer).drawBitmap(frame, 0, 0, null);
      track.nextBuffer = 1 - track.nextBuffer;
      frames.put(source.animationAsset, buffer);
    }
    Iterator<Map.Entry<String, Track>> it = tracks.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<String, Track> entry = it.next();
      if (!used.contains(entry.getKey())) {
        entry.getValue().release();
        it.remove();
      }
    }
    return frames;
  }

  @WorkerThread
  private void releaseTracks () {
    for (Track track : tracks.values()) {
      track.release();
    }
    tracks.clear();
  }
}
