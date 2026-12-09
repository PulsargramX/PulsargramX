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
 * File created on 11/04/2017
 */
package org.thunderdog.challegram.mediaview.paint;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.collection.SparseArrayCompat;

import org.thunderdog.challegram.Log;
import org.thunderdog.challegram.core.Background;
import org.thunderdog.challegram.unsorted.AppContext;
import org.thunderdog.challegram.unsorted.Settings;

import java.io.File;
import java.io.RandomAccessFile;
import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import me.vkryl.core.FileUtils;
import me.vkryl.core.StringUtils;
import me.vkryl.core.reference.ReferenceUtils;
import me.vkryl.core.util.Blob;

/**
 * Editable drawing and layer state of a photo.
 *
 * The paint layer ({@link PaintElement}s, drawn in order) is composited first, then layers
 * ({@link PaintEntity}) in stack order. Every preview, crop view, thumbnail and generated file
 * renders through {@link #draw}, in coordinates where the source image occupies
 * {@code (x, y, width, height)} before orientation and crop are applied.
 */
public class PaintState {
  public interface SimpleDrawingChangeListener {
    void onSimpleDrawingsChanged (PaintState state);
  }

  public interface UndoStateListener {
    void onUndoAvailableStateChanged (PaintState state, boolean isAvailable, int totalActionsCount);
  }

  /** Thrown by strict rendering when a layer or blur sample cannot be produced. */
  public static class RenderException extends RuntimeException {
    public RenderException (String message) {
      super(message);
    }
  }

  /** Where the source image is drawn under the paint, used to sample brush blur. */
  public static final class Source {
    public final Bitmap bitmap;
    public final float left, top, right, bottom;
    public final boolean mirrorHorizontally, mirrorVertically;

    public Source (Bitmap bitmap, float left, float top, float right, float bottom, boolean mirrorHorizontally, boolean mirrorVertically) {
      this.bitmap = bitmap;
      this.left = left;
      this.top = top;
      this.right = right;
      this.bottom = bottom;
      this.mirrorHorizontally = mirrorHorizontally;
      this.mirrorVertically = mirrorVertically;
    }
  }

  // 3: media layers keep their animated original.
  // 4: text layers keep custom emoji.
  private static final int FORMAT_VERSION = 4;
  private static final int FORMAT_VERSION_MIN = 2;
  private static final int ELEMENT_LEGACY = 0;
  private static final int ELEMENT_STROKE = 1;
  private static final int ELEMENT_SHAPE = 2;

  /** Maximum number of undo steps kept by an editing session. */
  private static final int MAX_HISTORY = 200;

  private List<PaintElement> drawingsList;
  private List<PaintEntity> entities;
  private ArrayList<HistoryEntry> history;
  private int contentVersion;
  private int nextEntityId = 1;

  private List<Reference<SimpleDrawingChangeListener>> simpleDrawingListeners;
  private List<Reference<UndoStateListener>> undoStateListeners;

  public PaintState () { }

  /** Copies the content. Shapes and layers are copied, so edits do not affect {@code copy}. */
  public PaintState (PaintState copy) {
    if (copy.drawingsList != null && !copy.drawingsList.isEmpty()) {
      this.drawingsList = new ArrayList<>(copy.drawingsList.size());
      for (PaintElement element : copy.drawingsList) {
        this.drawingsList.add(element instanceof ShapeDrawing ? ((ShapeDrawing) element).copy() : element);
      }
    }
    if (copy.entities != null && !copy.entities.isEmpty()) {
      this.entities = new ArrayList<>(copy.entities.size());
      for (PaintEntity entity : copy.entities) {
        this.entities.add(entity.copy());
      }
    }
    this.nextEntityId = copy.nextEntityId;
  }

  private static SparseArrayCompat<PaintState> pendingPaints;

  public static void putPaintState (int paintId, PaintState paintState) {
    synchronized (PaintState.class) {
      if (pendingPaints == null) {
        pendingPaints = new SparseArrayCompat<>();
      }
      pendingPaints.put(paintId, paintState);
    }
  }

  public static void forgetPaintState (int paintId) {
    synchronized (PaintState.class) {
      if (pendingPaints != null) {
        pendingPaints.remove(paintId);
      }
    }
  }

  public static PaintState obtainPaintState (int paintId) {
    synchronized (PaintState.class) {
      return pendingPaints != null ? pendingPaints.get(paintId) : null;
    }
  }

  public static File getPaintsDir () {
    return new File(AppContext.get().getFilesDir(), "paints");
  }

  // Parsing

  public static PaintState parse (String in) {
    if (StringUtils.isEmpty(in)) {
      return null;
    }
    byte[] data;
    try {
      data = Base64.decode(in, Base64.NO_PADDING);
    } catch (Throwable t) {
      Log.e("Unable to decode painting", t);
      return null;
    }
    if (data == null || data.length == 0) {
      Log.w("Decoded painting is null");
      return null;
    }
    try {
      Blob blob = new Blob(data);
      int paintId = blob.readVarint();
      if (paintId != 0) {
        PaintState cachedState = obtainPaintState(paintId);
        if (cachedState != null) {
          return cachedState;
        }
        File file = new File(getPaintsDir(), paintId + ".bin");
        if (!file.exists()) {
          throw new IllegalStateException("Unable to find paints/" + paintId + ".bin");
        }
        return readFile(file);
      }

      int count = blob.readVarint();
      if (count == 0) {
        return readPayload(blob);
      }
      if (count < 0) {
        Log.w("Decoded painting count is invalid: %d", count);
        return null;
      }
      final ArrayList<PaintElement> drawings = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        drawings.add(SimpleDrawing.restore(blob));
      }
      PaintState state = new PaintState();
      state.drawingsList = drawings;
      return state;
    } catch (Throwable t) {
      Log.e("Unable to decode painting: %s", t, in);
    }
    return null;
  }

  private static PaintState readFile (File file) throws Exception {
    try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
      int count = Blob.readVarint(f);
      if (count == 0) {
        long remaining = f.length() - f.getFilePointer();
        if (remaining <= 0 || remaining > 64L * 1024 * 1024) {
          throw new IllegalStateException("Invalid paint file size: " + remaining);
        }
        byte[] payload = new byte[(int) remaining];
        f.readFully(payload);
        return readPayload(new Blob(payload));
      }
      // Files written before layers were supported: drawings only.
      final ArrayList<PaintElement> drawings = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        drawings.add(SimpleDrawing.restore(f));
      }
      PaintState state = new PaintState();
      state.drawingsList = drawings;
      return state;
    }
  }

  private static PaintState readPayload (Blob blob) {
    int version = blob.readVarint();
    if (version < FORMAT_VERSION_MIN || version > FORMAT_VERSION) {
      throw new IllegalStateException("Unsupported paint format: " + version);
    }
    PaintState state = new PaintState();
    int drawingCount = blob.readVarint();
    if (drawingCount < 0 || drawingCount > 100_000) {
      throw new IllegalStateException("Invalid drawing count: " + drawingCount);
    }
    if (drawingCount > 0) {
      state.drawingsList = new ArrayList<>(drawingCount);
      for (int i = 0; i < drawingCount; i++) {
        int kind = blob.readByte();
        switch (kind) {
          case ELEMENT_LEGACY:
            state.drawingsList.add(SimpleDrawing.restore(blob));
            break;
          case ELEMENT_STROKE:
            state.drawingsList.add(BrushStroke.restore(blob));
            break;
          case ELEMENT_SHAPE:
            state.drawingsList.add(ShapeDrawing.restore(blob));
            break;
          default:
            throw new IllegalStateException("Unknown drawing kind: " + kind);
        }
      }
    }
    int entityCount = blob.readVarint();
    if (entityCount < 0 || entityCount > 10_000) {
      throw new IllegalStateException("Invalid layer count: " + entityCount);
    }
    if (entityCount > 0) {
      state.entities = new ArrayList<>(entityCount);
      for (int i = 0; i < entityCount; i++) {
        PaintEntity entity = PaintEntity.restore(blob, version);
        state.entities.add(entity);
        state.nextEntityId = Math.max(state.nextEntityId, entity.id + 1);
      }
    }
    return state;
  }

  // Saving

  private boolean isLegacyCompatible () {
    if (entities != null && !entities.isEmpty()) {
      return false;
    }
    if (drawingsList != null) {
      for (PaintElement element : drawingsList) {
        if (!(element instanceof SimpleDrawing)) {
          return false;
        }
      }
    }
    return true;
  }

  private byte[] savePayload () {
    Blob b = new Blob(256);
    b.writeVarint(FORMAT_VERSION);
    int drawingCount = drawingsList != null ? drawingsList.size() : 0;
    b.writeVarint(drawingCount);
    for (int i = 0; i < drawingCount; i++) {
      PaintElement element = drawingsList.get(i);
      if (element instanceof SimpleDrawing) {
        b.writeByte((byte) ELEMENT_LEGACY);
        ((SimpleDrawing) element).save(b);
      } else if (element instanceof BrushStroke) {
        b.writeByte((byte) ELEMENT_STROKE);
        ((BrushStroke) element).save(b);
      } else if (element instanceof ShapeDrawing) {
        b.writeByte((byte) ELEMENT_SHAPE);
        ((ShapeDrawing) element).save(b);
      } else {
        throw new IllegalStateException();
      }
    }
    int entityCount = entities != null ? entities.size() : 0;
    b.writeVarint(entityCount);
    for (int i = 0; i < entityCount; i++) {
      entities.get(i).save(b);
    }
    return Arrays.copyOf(b.toByteArray(), b.size());
  }

  public byte[] save () {
    if (isLegacyCompatible()) {
      return saveLegacy();
    }
    byte[] payload = savePayload();
    if (payload.length >= 256) {
      int paintId = allocatePaintFile(payload.length + 1);
      if (paintId != 0) {
        final File file = new File(getPaintsDir(), paintId + ".bin");
        final int paintIdFinal = paintId;
        Background.instance().post(() -> {
          try (RandomAccessFile f = new RandomAccessFile(file, "rw")) {
            f.setLength(0);
            Blob.writeVarint(f, 0);
            f.write(payload);
            forgetPaintState(paintIdFinal);
          } catch (Throwable t) {
            Log.w("Cannot save paint file: %s", t, file.getName());
          }
        });
        Blob b = new Blob(Blob.sizeOf(paintId));
        b.writeVarint(paintId);
        return b.toByteArray();
      }
    }
    Blob b = new Blob(payload.length + 2);
    b.writeVarint(0);
    b.writeVarint(0);
    b.writeRaw(payload);
    return b.toByteArray();
  }

  /** Reserves a new paint file and keeps this state available in memory until it is written. */
  private int allocatePaintFile (int size) {
    synchronized (PaintState.class) {
      int paintId = Settings.instance().getPaintId();
      File paintCacheDirectory = getPaintsDir();
      if (!FileUtils.createDirectory(paintCacheDirectory)) {
        return 0;
      }
      File file;
      do {
        paintId++;
        Settings.instance().setPaintId(paintId);
        file = new File(paintCacheDirectory, paintId + ".bin");
      } while (file.exists());
      boolean ok = false;
      try {
        ok = file.createNewFile();
      } catch (Throwable t) {
        Log.w("Cannot create %d.bin paint file", t, paintId);
      }
      if (!ok) {
        return 0;
      }
      putPaintState(paintId, this);
      return paintId;
    }
  }

  private byte[] saveLegacy () {
    int size = Blob.sizeOf(drawingsList.size());
    for (PaintElement drawing : drawingsList) {
      size += ((SimpleDrawing) drawing).getEstimatedOutputSize();
    }

    if (size >= 256) {
      int paintId = allocatePaintFile(size);
      if (paintId != 0) {
        final File fileFinal = new File(getPaintsDir(), paintId + ".bin");
        final int paintIdFinal = paintId;
        final int sizeFinal = size;
        final List<PaintElement> drawings = new ArrayList<>(drawingsList);
        Background.instance().post(() -> {
          try (RandomAccessFile f = new RandomAccessFile(fileFinal, "rw")) {
            f.setLength(sizeFinal);
            Blob.writeVarint(f, drawings.size());
            for (PaintElement drawing : drawings) {
              ((SimpleDrawing) drawing).save(f);
            }
            forgetPaintState(paintIdFinal);
          } catch (Throwable t) {
            Log.w("Cannot save paint file: %s", t, fileFinal.getName());
          }
        });
        Blob b = new Blob(Blob.sizeOf(paintId));
        b.writeVarint(paintId);
        return b.toByteArray();
      }
    }

    Blob b = new Blob(size + 1);
    b.writeVarint(0);
    b.writeVarint(drawingsList.size());
    for (PaintElement drawing : drawingsList) {
      ((SimpleDrawing) drawing).save(b);
    }
    return b.toByteArray();
  }

  public String saveAndSerializeToString () {
    if (isEmpty()) {
      return "";
    }
    byte[] data = save();
    return Base64.encodeToString(data, Base64.NO_PADDING | Base64.NO_WRAP);
  }

  // Listeners

  public void addUndoStateListener (UndoStateListener listener) {
    if (this.undoStateListeners == null) {
      this.undoStateListeners = new ArrayList<>();
    }
    ReferenceUtils.addReference(undoStateListeners, listener);
  }

  public void removeUndoStateListener (UndoStateListener listener) {
    if (undoStateListeners != null) {
      ReferenceUtils.removeReference(undoStateListeners, listener);
    }
  }

  public void notifyUndoStateChanged () {
    if (undoStateListeners != null) {
      final int count = history != null ? history.size() : 0;
      final int size = undoStateListeners.size();
      for (int i = size - 1; i >= 0; i--) {
        UndoStateListener listener = undoStateListeners.get(i).get();
        if (listener != null) {
          listener.onUndoAvailableStateChanged(this, count > 0, count);
        } else {
          undoStateListeners.remove(i);
        }
      }
    }
  }

  public void addSimpleDrawingChangeListener (SimpleDrawingChangeListener listener) {
    if (this.simpleDrawingListeners == null) {
      this.simpleDrawingListeners = new ArrayList<>();
    }
    ReferenceUtils.addReference(simpleDrawingListeners, listener);
  }

  public void removeSimpleDrawingChangeListener (SimpleDrawingChangeListener listener) {
    if (simpleDrawingListeners != null) {
      ReferenceUtils.removeReference(simpleDrawingListeners, listener);
    }
  }

  /** Redraws views of this state, such as for an animated placeholder, without a content change. */
  public void requestRedraw () {
    dispatchSimpleDrawingChanged();
  }

  public void notifySimpleDrawingChanged () {
    contentVersion++;
    dispatchSimpleDrawingChanged();
  }

  private void dispatchSimpleDrawingChanged () {
    if (simpleDrawingListeners != null) {
      final int size = simpleDrawingListeners.size();
      for (int i = size - 1; i >= 0; i--) {
        SimpleDrawingChangeListener listener = simpleDrawingListeners.get(i).get();
        if (listener != null) {
          listener.onSimpleDrawingsChanged(this);
        } else {
          simpleDrawingListeners.remove(i);
        }
      }
    }
  }

  // History

  private interface HistoryEntry {
    void undo (PaintState state);
  }

  private void track (HistoryEntry entry) {
    if (history == null) {
      history = new ArrayList<>();
    }
    history.add(entry);
    if (history.size() > MAX_HISTORY) {
      history.remove(0);
    }
    notifyUndoStateChanged();
  }

  public boolean canUndo () {
    return history != null && !history.isEmpty();
  }

  public int getHistorySize () {
    return history != null ? history.size() : 0;
  }

  public void undoLastAction () {
    if (history != null && !history.isEmpty()) {
      HistoryEntry entry = history.remove(history.size() - 1);
      entry.undo(this);
      notifySimpleDrawingChanged();
      notifyUndoStateChanged();
    }
  }

  public void undoAllActions () {
    if (history != null && !history.isEmpty()) {
      for (int i = history.size() - 1; i >= 0; i--) {
        history.get(i).undo(this);
      }
      history.clear();
      notifySimpleDrawingChanged();
      notifyUndoStateChanged();
    }
  }

  // Drawings

  public void addSimpleDrawing (PaintElement drawing) {
    if (drawingsList == null) {
      drawingsList = new ArrayList<>();
    }
    drawingsList.add(drawing);
    notifySimpleDrawingChanged();
  }

  public void removeSimpleDrawing (PaintElement drawing) {
    if (drawingsList != null && drawingsList.remove(drawing)) {
      notifySimpleDrawingChanged();
    }
  }

  /** Records that {@code drawing}, already added with {@link #addSimpleDrawing}, can be undone. */
  public void trackSimpleDrawingAction (PaintElement drawing) {
    track(state -> {
      if (state.drawingsList != null) {
        state.drawingsList.remove(drawing);
      }
    });
  }

  /** Records a change of {@code shape}; {@code before} holds its previous values. */
  public void trackShapeChange (ShapeDrawing shape, ShapeDrawing before) {
    if (shape.compareElement(before)) {
      return;
    }
    final ShapeDrawing snapshot = before.copy();
    track(state -> shape.set(snapshot));
    notifySimpleDrawingChanged();
  }

  public void removeDrawingTracked (PaintElement drawing) {
    if (drawingsList == null) {
      return;
    }
    final int index = drawingsList.indexOf(drawing);
    if (index == -1) {
      return;
    }
    drawingsList.remove(index);
    track(state -> {
      if (state.drawingsList == null) {
        state.drawingsList = new ArrayList<>();
      }
      state.drawingsList.add(Math.min(index, state.drawingsList.size()), drawing);
    });
    notifySimpleDrawingChanged();
  }

  public boolean hasDrawings () {
    return drawingsList != null && !drawingsList.isEmpty();
  }

  public List<PaintElement> getDrawings () {
    return drawingsList != null ? drawingsList : new ArrayList<>();
  }

  // Layers

  public List<PaintEntity> getEntities () {
    return entities != null ? entities : new ArrayList<>();
  }

  public boolean hasEntities () {
    return entities != null && !entities.isEmpty();
  }

  public int obtainEntityId () {
    return nextEntityId++;
  }

  public void addEntity (PaintEntity entity) {
    if (entities == null) {
      entities = new ArrayList<>();
    }
    if (entity.id == 0) {
      entity.id = obtainEntityId();
    }
    entities.add(entity);
    track(state -> {
      if (state.entities != null) {
        state.entities.remove(entity);
      }
    });
    notifySimpleDrawingChanged();
  }

  public void removeEntity (PaintEntity entity) {
    if (entities == null) {
      return;
    }
    final int index = entities.indexOf(entity);
    if (index == -1) {
      return;
    }
    entities.remove(index);
    track(state -> {
      if (state.entities == null) {
        state.entities = new ArrayList<>();
      }
      state.entities.add(Math.min(index, state.entities.size()), entity);
    });
    notifySimpleDrawingChanged();
  }

  /** Removes a layer that was never committed, for example an empty text that was just added. */
  public void discardEntity (PaintEntity entity) {
    if (entities != null && entities.remove(entity)) {
      if (history != null && !history.isEmpty()) {
        // The last entry is the addition of this layer.
        history.remove(history.size() - 1);
        notifyUndoStateChanged();
      }
      notifySimpleDrawingChanged();
    }
  }

  public void bringEntityToFront (PaintEntity entity) {
    if (entities == null) {
      return;
    }
    final int index = entities.indexOf(entity);
    if (index == -1 || index == entities.size() - 1) {
      return;
    }
    entities.remove(index);
    entities.add(entity);
    track(state -> {
      if (state.entities != null && state.entities.remove(entity)) {
        state.entities.add(Math.min(index, state.entities.size()), entity);
      }
    });
    notifySimpleDrawingChanged();
  }

  /** Records a change of {@code entity}; {@code before} is a copy taken before the change. */
  public void trackEntityChange (PaintEntity entity, PaintEntity before) {
    if (entity.compareEntity(before)) {
      return;
    }
    final PaintEntity snapshot = before.copy();
    track(state -> {
      entity.setTransform(snapshot);
      if (entity instanceof TextEntity && snapshot instanceof TextEntity) {
        ((TextEntity) entity).setContent((TextEntity) snapshot);
      }
    });
    notifySimpleDrawingChanged();
  }

  /** Removes all drawings and layers as one undoable step. */
  public void clearAll () {
    if (isEmpty()) {
      return;
    }
    final List<PaintElement> oldDrawings = drawingsList;
    final List<PaintEntity> oldEntities = entities;
    drawingsList = null;
    entities = null;
    track(state -> {
      state.drawingsList = oldDrawings;
      state.entities = oldEntities;
    });
    notifySimpleDrawingChanged();
  }

  /** TDLib sticker file identifiers used by layers, for photo sticker metadata. */
  public int[] getStickerFileIds () {
    if (entities == null) {
      return null;
    }
    ArrayList<Integer> ids = null;
    for (PaintEntity entity : entities) {
      if (entity instanceof MediaEntity) {
        MediaEntity media = (MediaEntity) entity;
        if (media.stickerFileId != 0 && media.kind == MediaEntity.KIND_STICKER) {
          if (ids == null) {
            ids = new ArrayList<>();
          }
          if (!ids.contains(media.stickerFileId)) {
            ids.add(media.stickerFileId);
          }
        }
      }
    }
    if (ids == null) {
      return null;
    }
    int[] result = new int[ids.size()];
    for (int i = 0; i < result.length; i++) {
      result[i] = ids.get(i);
    }
    return result;
  }

  /** Asset names referenced by layers. */
  public List<String> getAssets () {
    List<String> assets = new ArrayList<>();
    for (MediaEntity media : collectMedia(false, 0)) {
      assets.addAll(media.getAssetNames());
    }
    return assets;
  }

  public boolean hasAnimatedLayers () {
    return getFirstAnimatedLayerIndex() != -1;
  }

  /** Index of the lowest animated layer, or -1. */
  public int getFirstAnimatedLayerIndex () {
    if (entities != null) {
      for (int i = 0; i < entities.size(); i++) {
        if (entities.get(i).isAnimated()) {
          return i;
        }
      }
    }
    return -1;
  }

  /** Images drawn by the layers from {@code fromLayer} on, including custom emoji of text layers. */
  public List<MediaEntity> collectMedia (boolean animatedOnly, int fromLayer) {
    List<MediaEntity> media = new ArrayList<>();
    if (entities != null) {
      for (int i = Math.max(0, fromLayer); i < entities.size(); i++) {
        entities.get(i).collectMedia(media, animatedOnly);
      }
    }
    return media;
  }

  public static final int MAX_ANIMATION_DURATION_MS = 3000;
  private static final int MIN_ANIMATION_DURATION_MS = 1000;

  /**
   * Length of the animation made from this state: the least common multiple of the layers' loops,
   * at most {@link #MAX_ANIMATION_DURATION_MS}, doubled while shorter than a second.
   * Returns 0 without animated layers.
   */
  public int getAnimationDurationMs () {
    long lcm = 0;
    for (MediaEntity media : collectMedia(true, 0)) {
      long duration = media.animationDurationMs;
      if (duration <= 0) {
        continue;
      }
      if (lcm == 0) {
        lcm = duration;
      } else {
        long a = lcm, b = duration;
        while (b != 0) {
          long t = a % b;
          a = b;
          b = t;
        }
        lcm = lcm / a * duration;
      }
      if (lcm >= MAX_ANIMATION_DURATION_MS) {
        lcm = MAX_ANIMATION_DURATION_MS;
        break;
      }
    }
    int duration = (int) lcm;
    while (duration > 0 && duration < MIN_ANIMATION_DURATION_MS) {
      duration *= 2;
    }
    return duration;
  }

  // Comparison

  private static boolean compareDrawings (List<PaintElement> a, List<PaintElement> b) {
    boolean aEmpty = a == null || a.isEmpty();
    boolean bEmpty = b == null || b.isEmpty();
    if (aEmpty != bEmpty) {
      return false;
    }
    if (aEmpty) {
      return true;
    }
    final int size = a.size();
    if (size != b.size()) {
      return false;
    }
    for (int i = 0; i < size; i++) {
      if (!a.get(i).compareElement(b.get(i))) {
        return false;
      }
    }
    return true;
  }

  private static boolean compareEntities (List<PaintEntity> a, List<PaintEntity> b) {
    boolean aEmpty = a == null || a.isEmpty();
    boolean bEmpty = b == null || b.isEmpty();
    if (aEmpty != bEmpty) {
      return false;
    }
    if (aEmpty) {
      return true;
    }
    final int size = a.size();
    if (size != b.size()) {
      return false;
    }
    for (int i = 0; i < size; i++) {
      if (!a.get(i).compareEntity(b.get(i))) {
        return false;
      }
    }
    return true;
  }

  public boolean compare (PaintState b) {
    if (b == null) {
      return false;
    }
    if (b == this) {
      return true;
    }
    if (isEmpty() != b.isEmpty()) {
      return false;
    }
    if (isEmpty()) {
      return true;
    }
    return compareDrawings(b.drawingsList, drawingsList) && compareEntities(b.entities, entities);
  }

  // Getters

  public boolean isEmpty () {
    return (drawingsList == null || drawingsList.isEmpty()) && (entities == null || entities.isEmpty());
  }

  // Drawing

  public void draw (Canvas c, final int x, final int y, final int viewWidth, final int viewHeight) {
    draw(c, x, y, viewWidth, viewHeight, null, false);
  }

  /**
   * Draws the paint layer and layers.
   *
   * @param source image drawn under the paint, used for brush blur. Without it, blur strokes are skipped.
   * @param strict throw {@link RenderException} instead of skipping content that cannot be rendered.
   */
  public void draw (Canvas c, final int x, final int y, final int viewWidth, final int viewHeight, @Nullable Source source, boolean strict) {
    draw(c, x, y, viewWidth, viewHeight, source, strict, Integer.MAX_VALUE);
  }

  /** Same as {@link #draw(Canvas, int, int, int, int, Source, boolean)}, drawing only the layers below {@code layerEnd}. */
  public void draw (Canvas c, final int x, final int y, final int viewWidth, final int viewHeight, @Nullable Source source, boolean strict, int layerEnd) {
    if (viewWidth <= 0 || viewHeight <= 0) {
      return;
    }
    final List<PaintElement> drawings = drawingsList;
    if (drawings != null && !drawings.isEmpty()) {
      boolean needLayer = false;
      for (PaintElement element : drawings) {
        if (element instanceof BrushStroke && ((BrushStroke) element).isEraser()) {
          needLayer = true;
          break;
        }
      }
      int saveCount;
      if (needLayer) {
        RectF bounds = new RectF(x, y, x + viewWidth, y + viewHeight);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
          saveCount = c.saveLayer(bounds, null);
        } else {
          //noinspection deprecation
          saveCount = c.saveLayer(bounds, null, Canvas.ALL_SAVE_FLAG);
        }
      } else {
        saveCount = c.save();
      }
      final int size = drawings.size();
      for (int i = 0; i < size; i++) {
        PaintElement element = drawings.get(i);
        if (element instanceof BrushStroke && ((BrushStroke) element).isBlur()) {
          Bitmap sample = obtainBlurSample(drawings, i, x, y, viewWidth, viewHeight, source);
          if (sample == null && strict) {
            throw new RenderException("Unable to prepare blur");
          }
          ((BrushStroke) element).renderBlur(c, x, y, viewWidth, viewHeight, sample);
        } else {
          element.render(c, x, y, viewWidth, viewHeight);
        }
      }
      c.restoreToCount(saveCount);
    }
    drawLayers(c, x, y, viewWidth, viewHeight, 0, layerEnd, strict);
  }

  /** Draws the layers from {@code layerStart} (inclusive) to {@code layerEnd} (exclusive), without drawings. */
  public void drawLayers (Canvas c, final int x, final int y, final int viewWidth, final int viewHeight, int layerStart, int layerEnd, boolean strict) {
    final List<PaintEntity> entities = this.entities;
    if (entities == null || viewWidth <= 0 || viewHeight <= 0) {
      return;
    }
    final int end = Math.min(layerEnd, entities.size());
    for (int i = Math.max(0, layerStart); i < end; i++) {
      entities.get(i).draw(c, x, y, viewWidth, viewHeight, strict);
    }
  }

  // Blur samples

  private static final class BlurSample {
    final int index, version, width, height;
    // Identity only: the sample must not keep large source bitmaps alive.
    final int sourceIdentity, sourceWidth, sourceHeight;
    final int sourceGenerationId;
    final float left, top, right, bottom;
    final boolean mirrorHorizontally, mirrorVertically;
    final Bitmap sample;

    BlurSample (int index, int version, int width, int height, Source source, Bitmap sample) {
      this.index = index;
      this.version = version;
      this.width = width;
      this.height = height;
      this.sourceIdentity = System.identityHashCode(source.bitmap);
      this.sourceWidth = source.bitmap.getWidth();
      this.sourceHeight = source.bitmap.getHeight();
      this.sourceGenerationId = source.bitmap.getGenerationId();
      this.left = source.left;
      this.top = source.top;
      this.right = source.right;
      this.bottom = source.bottom;
      this.mirrorHorizontally = source.mirrorHorizontally;
      this.mirrorVertically = source.mirrorVertically;
      this.sample = sample;
    }

    boolean matches (int index, int version, int width, int height, Source source) {
      return this.index == index && this.version == version && this.width == width && this.height == height &&
        this.sourceIdentity == System.identityHashCode(source.bitmap) &&
        this.sourceWidth == source.bitmap.getWidth() && this.sourceHeight == source.bitmap.getHeight() &&
        this.sourceGenerationId == source.bitmap.getGenerationId() &&
        this.left == source.left && this.top == source.top && this.right == source.right && this.bottom == source.bottom &&
        this.mirrorHorizontally == source.mirrorHorizontally && this.mirrorVertically == source.mirrorVertically;
    }
  }

  private final ArrayList<BlurSample> blurSamples = new ArrayList<>();
  private static final int MAX_BLUR_SAMPLES = 8;

  @Nullable
  private Bitmap obtainBlurSample (List<PaintElement> drawings, int index, int x, int y, int width, int height, @Nullable Source source) {
    if (source == null || source.bitmap == null || source.bitmap.isRecycled()) {
      return null;
    }
    final int version = contentVersion;
    synchronized (blurSamples) {
      for (BlurSample sample : blurSamples) {
        if (sample.matches(index, version, width, height, source)) {
          return sample.sample;
        }
      }
    }
    Bitmap sample;
    try {
      sample = createBlurSample(drawings, index, x, y, width, height, source);
    } catch (Throwable t) {
      Log.e("Unable to prepare blur sample", t);
      return null;
    }
    synchronized (blurSamples) {
      blurSamples.add(new BlurSample(index, version, width, height, source, sample));
      while (blurSamples.size() > MAX_BLUR_SAMPLES) {
        blurSamples.remove(0);
      }
    }
    return sample;
  }

  private static Bitmap createBlurSample (List<PaintElement> drawings, int index, int x, int y, int width, int height, @NonNull Source source) {
    int sampleWidth, sampleHeight;
    if (width >= height) {
      sampleWidth = PaintBlur.SAMPLE_SIZE;
      sampleHeight = Math.max(4, Math.round((float) PaintBlur.SAMPLE_SIZE * height / width));
    } else {
      sampleHeight = PaintBlur.SAMPLE_SIZE;
      sampleWidth = Math.max(4, Math.round((float) PaintBlur.SAMPLE_SIZE * width / height));
    }
    Bitmap sourceBitmap = source.bitmap;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && sourceBitmap.getConfig() == Bitmap.Config.HARDWARE) {
      sourceBitmap = sourceBitmap.copy(Bitmap.Config.ARGB_8888, false);
    }
    Bitmap sample = Bitmap.createBitmap(sampleWidth, sampleHeight, Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(sample);
    c.scale((float) sampleWidth / width, (float) sampleHeight / height);
    c.translate(-x, -y);
    RectF dst = new RectF(source.left, source.top, source.right, source.bottom);
    c.save();
    if (source.mirrorHorizontally || source.mirrorVertically) {
      c.scale(source.mirrorHorizontally ? -1f : 1f, source.mirrorVertically ? -1f : 1f, dst.centerX(), dst.centerY());
    }
    c.drawBitmap(sourceBitmap, null, dst, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG));
    c.restore();
    // The blurred area also shows paint drawn before the stroke.
    for (int i = 0; i < index; i++) {
      PaintElement element = drawings.get(i);
      if (element instanceof BrushStroke && (((BrushStroke) element).isBlur() || ((BrushStroke) element).isEraser())) {
        continue;
      }
      element.render(c, x, y, width, height);
    }
    if (sourceBitmap != source.bitmap) {
      sourceBitmap.recycle();
    }
    PaintBlur.blur(sample, PaintBlur.RADIUS);
    return sample;
  }
}
