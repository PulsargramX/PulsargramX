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
package org.thunderdog.challegram.filegen;

import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Build;
import android.view.Surface;

import androidx.annotation.RequiresApi;
import androidx.annotation.WorkerThread;

import org.thunderdog.challegram.Log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Encodes bitmaps into a silent H.264 MP4 through the encoder's input surface.
 * Use from a single worker thread; always {@link #release()}.
 */
@RequiresApi(Build.VERSION_CODES.JELLY_BEAN_MR2)
final class BitmapVideoEncoder {
  private static final String MIME_TYPE = MediaFormat.MIMETYPE_VIDEO_AVC;
  private static final int EGL_RECORDABLE_ANDROID = 0x3142;
  private static final long DRAIN_TIMEOUT_US = 10_000;
  private static final int MAX_DRAIN_WAITS = 1000;

  private static final String VERTEX_SHADER =
    "attribute vec4 aPosition;\n" +
    "attribute vec2 aTexCoord;\n" +
    "varying vec2 vTexCoord;\n" +
    "void main() {\n" +
    "  gl_Position = aPosition;\n" +
    "  vTexCoord = aTexCoord;\n" +
    "}\n";
  private static final String FRAGMENT_SHADER =
    "precision mediump float;\n" +
    "varying vec2 vTexCoord;\n" +
    "uniform sampler2D uTexture;\n" +
    "void main() {\n" +
    "  gl_FragColor = texture2D(uTexture, vTexCoord);\n" +
    "}\n";
  // x, y, u, v. Bitmap rows start at the top, so v is flipped.
  private static final float[] QUAD = {
    -1f, -1f, 0f, 1f,
    1f, -1f, 1f, 1f,
    -1f, 1f, 0f, 0f,
    1f, 1f, 1f, 0f
  };

  private final int width, height;
  private final MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();

  private MediaCodec codec;
  private boolean codecStarted;
  private MediaMuxer muxer;
  private boolean muxerStarted;
  private int trackIndex = -1;
  private Surface inputSurface;
  private ByteBuffer[] outputBuffers;

  private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
  private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
  private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;

  private int program;
  private int texture;
  private boolean textureAllocated;
  private int positionLocation, texCoordLocation;
  private FloatBuffer quad;

  private long frameCount;

  /** {@code width} and {@code height} should be multiples of 16. */
  @WorkerThread
  BitmapVideoEncoder (String outputPath, int width, int height, int frameRate, int bitrate) throws IOException {
    this.width = width;
    this.height = height;
    boolean ok = false;
    try {
      MediaFormat format = MediaFormat.createVideoFormat(MIME_TYPE, width, height);
      format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
      format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
      format.setInteger(MediaFormat.KEY_FRAME_RATE, frameRate);
      format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
      codec = MediaCodec.createEncoderByType(MIME_TYPE);
      codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
      inputSurface = codec.createInputSurface();
      codec.start();
      codecStarted = true;
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
        //noinspection deprecation
        outputBuffers = codec.getOutputBuffers();
      }
      muxer = new MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
      setupEgl();
      setupGl();
      ok = true;
    } finally {
      if (!ok) {
        release();
      }
    }
  }

  private void setupEgl () {
    eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
    if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
      throw new IllegalStateException("No EGL display");
    }
    int[] version = new int[2];
    if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
      eglDisplay = EGL14.EGL_NO_DISPLAY;
      throw new IllegalStateException("Unable to initialize EGL");
    }
    int[] configAttributes = {
      EGL14.EGL_RED_SIZE, 8,
      EGL14.EGL_GREEN_SIZE, 8,
      EGL14.EGL_BLUE_SIZE, 8,
      EGL14.EGL_ALPHA_SIZE, 8,
      EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
      EGL_RECORDABLE_ANDROID, 1,
      EGL14.EGL_NONE
    };
    EGLConfig[] configs = new EGLConfig[1];
    int[] configCount = new int[1];
    if (!EGL14.eglChooseConfig(eglDisplay, configAttributes, 0, configs, 0, configs.length, configCount, 0) || configCount[0] <= 0) {
      throw new IllegalStateException("No recordable EGL config");
    }
    int[] contextAttributes = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
    eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, contextAttributes, 0);
    if (eglContext == null || eglContext == EGL14.EGL_NO_CONTEXT) {
      eglContext = EGL14.EGL_NO_CONTEXT;
      throw new IllegalStateException("Unable to create EGL context");
    }
    eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], inputSurface, new int[] {EGL14.EGL_NONE}, 0);
    if (eglSurface == null || eglSurface == EGL14.EGL_NO_SURFACE) {
      eglSurface = EGL14.EGL_NO_SURFACE;
      throw new IllegalStateException("Unable to create EGL surface");
    }
    if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
      throw new IllegalStateException("Unable to make EGL context current");
    }
  }

  private static int compileShader (int type, String source) {
    int shader = GLES20.glCreateShader(type);
    GLES20.glShaderSource(shader, source);
    GLES20.glCompileShader(shader);
    int[] status = new int[1];
    GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
    if (status[0] == 0) {
      String log = GLES20.glGetShaderInfoLog(shader);
      GLES20.glDeleteShader(shader);
      throw new IllegalStateException("Unable to compile shader: " + log);
    }
    return shader;
  }

  private void setupGl () {
    int vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
    int fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
    program = GLES20.glCreateProgram();
    GLES20.glAttachShader(program, vertexShader);
    GLES20.glAttachShader(program, fragmentShader);
    GLES20.glLinkProgram(program);
    GLES20.glDeleteShader(vertexShader);
    GLES20.glDeleteShader(fragmentShader);
    int[] status = new int[1];
    GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0);
    if (status[0] == 0) {
      throw new IllegalStateException("Unable to link program: " + GLES20.glGetProgramInfoLog(program));
    }
    positionLocation = GLES20.glGetAttribLocation(program, "aPosition");
    texCoordLocation = GLES20.glGetAttribLocation(program, "aTexCoord");

    quad = ByteBuffer.allocateDirect(QUAD.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    quad.put(QUAD).position(0);

    int[] textures = new int[1];
    GLES20.glGenTextures(1, textures, 0);
    texture = textures[0];
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
    GLES20.glViewport(0, 0, width, height);
  }

  /** Encodes {@code frame}, which must be {@code width}×{@code height}, shown at {@code presentationTimeNs}. */
  @WorkerThread
  void encodeFrame (Bitmap frame, long presentationTimeNs) {
    if (frame.getWidth() != width || frame.getHeight() != height) {
      throw new IllegalArgumentException("Unexpected frame size");
    }
    drain(false);

    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
    if (textureAllocated) {
      GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, frame);
    } else {
      GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, frame, 0);
      textureAllocated = true;
    }

    GLES20.glClearColor(0f, 0f, 0f, 1f);
    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
    GLES20.glUseProgram(program);
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
    quad.position(0);
    GLES20.glVertexAttribPointer(positionLocation, 2, GLES20.GL_FLOAT, false, 16, quad);
    GLES20.glEnableVertexAttribArray(positionLocation);
    quad.position(2);
    GLES20.glVertexAttribPointer(texCoordLocation, 2, GLES20.GL_FLOAT, false, 16, quad);
    GLES20.glEnableVertexAttribArray(texCoordLocation);
    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    int error = GLES20.glGetError();
    if (error != GLES20.GL_NO_ERROR) {
      throw new IllegalStateException("GL error: " + error);
    }

    EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentationTimeNs);
    if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
      throw new IllegalStateException("Unable to submit frame: " + EGL14.eglGetError());
    }
    frameCount++;
  }

  /** Flushes the encoder and completes the file. */
  @WorkerThread
  void finish () {
    if (frameCount == 0) {
      throw new IllegalStateException("No frames");
    }
    drain(true);
    muxer.stop();
    muxerStarted = false;
  }

  private void drain (boolean endOfStream) {
    if (endOfStream) {
      codec.signalEndOfInputStream();
    }
    int waits = 0;
    while (true) {
      int index = codec.dequeueOutputBuffer(bufferInfo, endOfStream ? DRAIN_TIMEOUT_US : 0);
      if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
        if (!endOfStream) {
          return;
        }
        if (++waits > MAX_DRAIN_WAITS) {
          throw new IllegalStateException("Encoder did not finish");
        }
      } else if (index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
          //noinspection deprecation
          outputBuffers = codec.getOutputBuffers();
        }
      } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
        if (muxerStarted) {
          throw new IllegalStateException("Encoder format changed twice");
        }
        trackIndex = muxer.addTrack(codec.getOutputFormat());
        muxer.start();
        muxerStarted = true;
      } else if (index >= 0) {
        ByteBuffer data = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP ?
          codec.getOutputBuffer(index) :
          outputBuffers[index];
        if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
          // Already part of the track format.
          bufferInfo.size = 0;
        }
        if (bufferInfo.size != 0 && data != null) {
          if (!muxerStarted) {
            throw new IllegalStateException("Encoder output before its format");
          }
          data.position(bufferInfo.offset);
          data.limit(bufferInfo.offset + bufferInfo.size);
          muxer.writeSampleData(trackIndex, data, bufferInfo);
        }
        codec.releaseOutputBuffer(index, false);
        if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
          return;
        }
        waits = 0;
      }
    }
  }

  @WorkerThread
  void release () {
    if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
      if (program != 0) {
        GLES20.glDeleteProgram(program);
        program = 0;
      }
      if (texture != 0) {
        GLES20.glDeleteTextures(1, new int[] {texture}, 0);
        texture = 0;
      }
      EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
      if (eglSurface != EGL14.EGL_NO_SURFACE) {
        EGL14.eglDestroySurface(eglDisplay, eglSurface);
      }
      if (eglContext != EGL14.EGL_NO_CONTEXT) {
        EGL14.eglDestroyContext(eglDisplay, eglContext);
      }
      EGL14.eglReleaseThread();
      EGL14.eglTerminate(eglDisplay);
    }
    eglDisplay = EGL14.EGL_NO_DISPLAY;
    eglContext = EGL14.EGL_NO_CONTEXT;
    eglSurface = EGL14.EGL_NO_SURFACE;
    if (codec != null) {
      try {
        if (codecStarted) {
          codec.stop();
        }
      } catch (Throwable t) {
        Log.w("Unable to stop encoder", t);
      }
      try {
        codec.release();
      } catch (Throwable t) {
        Log.w("Unable to release encoder", t);
      }
      codec = null;
    }
    if (inputSurface != null) {
      inputSurface.release();
      inputSurface = null;
    }
    if (muxer != null) {
      try {
        if (muxerStarted) {
          muxer.stop();
        }
      } catch (Throwable t) {
        Log.w("Unable to stop muxer", t);
      }
      try {
        muxer.release();
      } catch (Throwable t) {
        Log.w("Unable to release muxer", t);
      }
      muxer = null;
      muxerStarted = false;
    }
  }
}
