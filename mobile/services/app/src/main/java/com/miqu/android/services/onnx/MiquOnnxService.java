package com.miqu.android.services.onnx;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import com.miqu.android.services.aidl.IMiquOnnxService;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

/**
 * Generic shared ONNX Runtime host owned by Miqu Services.
 *
 * Callers supply their own model file descriptors (for example zero-copy AssetFileDescriptors)
 * and named input tensors over AIDL. Sessions are isolated per caller UID and evicted on idle.
 * This service has no bundled models, tokenizers, or app-specific assumptions.
 */
public class MiquOnnxService extends Service {
    private static final String TAG = "MiquOnnxService";
    private static final String ERR_MODEL_NOT_LOADED = "MODEL_NOT_LOADED";

    private static final String KEY_DTYPE = "dtype";
    private static final String KEY_SHAPE = "shape";
    private static final String KEY_DATA = "data";

    private static final String DTYPE_FLOAT32 = "float32";
    private static final String DTYPE_INT64 = "int64";
    private static final String DTYPE_INT32 = "int32";
    private static final String DTYPE_BOOL = "bool";

    public static final long IDLE_UNLOAD_MS = 3L * 60L * 1000L;
    public static final int MAX_CACHED_SESSIONS = 4;
    private static final int DEFAULT_INTRA_OP_THREADS = 4;
    public static final long MAX_MODEL_BYTES = 256L * 1024L * 1024L;

    private static volatile int activeSessionCount = 0;

    public static int getActiveSessionCount() {
        return activeSessionCount;
    }

    private static final class SessionEntry {
        final OrtSession session;
        long lastUsedMs;

        SessionEntry(OrtSession session, long nowMs) {
            this.session = session;
            this.lastUsedMs = nowMs;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private final LinkedHashMap<String, SessionEntry> sessions = new LinkedHashMap<>(8, 0.75f, true);
    private OrtEnvironment env;

    private final Runnable idleUnloadRunnable = this::evictIdleSessions;

    private final IMiquOnnxService.Stub binder = new IMiquOnnxService.Stub() {
        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public boolean loadModel(
                String sessionId,
                ParcelFileDescriptor modelFd,
                long offset,
                long length,
                int intraOpThreads) throws RemoteException {
            if (modelFd == null) {
                throw new RemoteException("Model file descriptor is null");
            }
            try {
                String key = scopedKey(sessionId);
                if (offset < 0) {
                    modelFd.close();
                    throw new IllegalArgumentException("Negative model offset: " + offset);
                }
                byte[] modelBytes = readFdSlice(modelFd, offset, length);
                int maxThreads = Math.max(1, Runtime.getRuntime().availableProcessors());
                int threads = intraOpThreads > 0
                        ? Math.min(intraOpThreads, maxThreads)
                        : Math.min(DEFAULT_INTRA_OP_THREADS, maxThreads);

                synchronized (lock) {
                    if (env == null) {
                        env = OrtEnvironment.getEnvironment();
                    }
                    SessionEntry existing = sessions.remove(key);
                    if (existing != null) {
                        closeQuietly(existing.session);
                    }
                    while (sessions.size() >= MAX_CACHED_SESSIONS) {
                        Iterator<Map.Entry<String, SessionEntry>> it = sessions.entrySet().iterator();
                        if (!it.hasNext()) break;
                        Map.Entry<String, SessionEntry> oldest = it.next();
                        it.remove();
                        closeQuietly(oldest.getValue().session);
                        Log.i(TAG, "Evicted LRU ONNX session: " + oldest.getKey());
                    }

                    OrtSession.SessionOptions options = new OrtSession.SessionOptions();
                    try {
                        options.setIntraOpNumThreads(threads);
                        OrtSession session = env.createSession(modelBytes, options);
                        sessions.put(key, new SessionEntry(session, SystemClock.elapsedRealtime()));
                        Log.i(TAG, "Loaded ONNX session " + key + " (" + modelBytes.length + " bytes, threads=" + threads + ")");
                    } finally {
                        options.close();
                    }
                    scheduleIdleSweepLocked();
                }
                return true;
            } catch (Exception e) {
                Log.e(TAG, "Failed to load ONNX model", e);
                throw new RemoteException("Failed to load ONNX model: " + e.getMessage());
            }
        }

        @Override
        public boolean isModelLoaded(String sessionId) throws RemoteException {
            String key = scopedKey(sessionId);
            synchronized (lock) {
                SessionEntry entry = sessions.get(key);
                if (entry != null) {
                    entry.lastUsedMs = SystemClock.elapsedRealtime();
                    return true;
                }
                return false;
            }
        }

        @Override
        public void unloadModel(String sessionId) throws RemoteException {
            String key = scopedKey(sessionId);
            synchronized (lock) {
                SessionEntry entry = sessions.remove(key);
                if (entry != null) {
                    closeQuietly(entry.session);
                    Log.i(TAG, "Unloaded ONNX session: " + key);
                }
                scheduleIdleSweepLocked();
            }
        }

        @Override
        public Bundle run(String sessionId, Bundle inputs, String outputName) throws RemoteException {
            String key = scopedKey(sessionId);
            if (inputs == null || inputs.isEmpty()) {
                throw new RemoteException("ONNX inputs bundle is empty");
            }

            synchronized (lock) {
                SessionEntry entry = sessions.get(key);
                if (entry == null) {
                    throw new RemoteException(ERR_MODEL_NOT_LOADED + ": " + key);
                }
                entry.lastUsedMs = SystemClock.elapsedRealtime();
                scheduleIdleSweepLocked();

                List<OnnxTensor> createdTensors = new ArrayList<>(inputs.size());
                Map<String, OnnxTensor> ortInputs = new HashMap<>(inputs.size());
                try {
                    for (String name : inputs.keySet()) {
                        Bundle spec = inputs.getBundle(name);
                        if (spec == null) {
                            throw new IllegalArgumentException("Missing tensor spec for input: " + name);
                        }
                        OnnxTensor tensor = createTensor(env, name, spec);
                        createdTensors.add(tensor);
                        ortInputs.put(name, tensor);
                    }

                    try (OrtSession.Result result = entry.session.run(ortInputs)) {
                        OnnxValue outVal;
                        if (outputName != null && !outputName.isEmpty()) {
                            Optional<OnnxValue> opt = result.get(outputName);
                            if (!opt.isPresent()) {
                                throw new IllegalArgumentException("Output tensor not found: " + outputName);
                            }
                            outVal = opt.get();
                        } else {
                            outVal = result.get(0);
                        }
                        return extractTensorBundle(outVal);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "ONNX inference failed for " + key, e);
                    throw new RemoteException("ONNX inference failed: " + e.getMessage());
                } finally {
                    for (OnnxTensor t : createdTensors) {
                        try {
                            t.close();
                        } catch (Exception ignored) {}
                    }
                }
            }
        }
    };

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(idleUnloadRunnable);
        synchronized (lock) {
            for (SessionEntry entry : sessions.values()) {
                closeQuietly(entry.session);
            }
            sessions.clear();
            activeSessionCount = 0;
        }
    }

    private static String scopedKey(String sessionId) throws RemoteException {
        if (sessionId == null || sessionId.trim().isEmpty()) {
            throw new RemoteException("sessionId must not be empty");
        }
        return Binder.getCallingUid() + ":" + sessionId.trim();
    }

    private void evictIdleSessions() {
        long now = SystemClock.elapsedRealtime();
        synchronized (lock) {
            Iterator<Map.Entry<String, SessionEntry>> it = sessions.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, SessionEntry> e = it.next();
                if (now - e.getValue().lastUsedMs >= IDLE_UNLOAD_MS) {
                    it.remove();
                    closeQuietly(e.getValue().session);
                    Log.i(TAG, "Unloaded idle ONNX session: " + e.getKey());
                }
            }
            scheduleIdleSweepLocked();
        }
    }

    private void scheduleIdleSweepLocked() {
        activeSessionCount = sessions.size();
        mainHandler.removeCallbacks(idleUnloadRunnable);
        if (sessions.isEmpty()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long minRemaining = IDLE_UNLOAD_MS;
        for (SessionEntry entry : sessions.values()) {
            long remaining = IDLE_UNLOAD_MS - (now - entry.lastUsedMs);
            if (remaining < minRemaining) {
                minRemaining = remaining;
            }
        }
        mainHandler.postDelayed(idleUnloadRunnable, Math.max(1_000L, minRemaining));
    }

    private static byte[] readFdSlice(ParcelFileDescriptor pfd, long offset, long length) throws IOException {
        try (FileInputStream fis = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
             FileChannel channel = fis.getChannel()) {
            long totalToRead = length >= 0 ? length : (channel.size() - offset);
            if (totalToRead <= 0 || totalToRead > MAX_MODEL_BYTES) {
                throw new IOException("Invalid ONNX model length: " + totalToRead);
            }
            channel.position(offset);
            byte[] bytes = new byte[(int) totalToRead];
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                int n = channel.read(buffer);
                if (n < 0) {
                    throw new IOException("Unexpected EOF while reading ONNX model slice");
                }
            }
            return bytes;
        }
    }

    private static OnnxTensor createTensor(OrtEnvironment env, String name, Bundle spec) throws Exception {
        String dtype = spec.getString(KEY_DTYPE);
        long[] shape = spec.getLongArray(KEY_SHAPE);
        if (dtype == null || shape == null) {
            throw new IllegalArgumentException("Tensor '" + name + "' requires dtype and shape");
        }
        long expectedLen = elementCount(name, shape);

        switch (dtype) {
            case DTYPE_INT64: {
                long[] data = spec.getLongArray(KEY_DATA);
                if (data == null || data.length != expectedLen) {
                    throw new IllegalArgumentException("Tensor '" + name + "' int64 data length mismatch");
                }
                return OnnxTensor.createTensor(env, LongBuffer.wrap(data), shape);
            }
            case DTYPE_FLOAT32: {
                float[] data = spec.getFloatArray(KEY_DATA);
                if (data == null || data.length != expectedLen) {
                    throw new IllegalArgumentException("Tensor '" + name + "' float32 data length mismatch");
                }
                return OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape);
            }
            case DTYPE_INT32: {
                int[] data = spec.getIntArray(KEY_DATA);
                if (data == null || data.length != expectedLen) {
                    throw new IllegalArgumentException("Tensor '" + name + "' int32 data length mismatch");
                }
                return OnnxTensor.createTensor(env, IntBuffer.wrap(data), shape);
            }
            case DTYPE_BOOL: {
                boolean[] data = spec.getBooleanArray(KEY_DATA);
                if (data == null || data.length != expectedLen) {
                    throw new IllegalArgumentException("Tensor '" + name + "' bool data length mismatch");
                }
                byte[] bytes = new byte[data.length];
                for (int i = 0; i < data.length; i++) {
                    bytes[i] = (byte) (data[i] ? 1 : 0);
                }
                return OnnxTensor.createTensor(env, ByteBuffer.wrap(bytes), shape, OnnxJavaType.BOOL);
            }
            default:
                throw new IllegalArgumentException("Unsupported input dtype '" + dtype + "' for tensor '" + name + "'");
        }
    }

    private static long elementCount(String name, long[] shape) {
        long count = 1L;
        for (long dim : shape) {
            if (dim < 0) {
                throw new IllegalArgumentException("Negative shape dim for tensor '" + name + "'");
            }
            count = Math.multiplyExact(count, dim);
        }
        return count;
    }

    private static Bundle extractTensorBundle(OnnxValue value) {
        if (!(value instanceof OnnxTensor)) {
            throw new IllegalArgumentException("ONNX output is not a tensor: " + value.getType());
        }
        OnnxTensor tensor = (OnnxTensor) value;
        TensorInfo info = tensor.getInfo();
        Bundle out = new Bundle();
        out.putLongArray(KEY_SHAPE, info.getShape());

        switch (info.type) {
            case FLOAT: {
                FloatBuffer fb = tensor.getFloatBuffer();
                float[] data = new float[fb.remaining()];
                fb.get(data);
                out.putString(KEY_DTYPE, DTYPE_FLOAT32);
                out.putFloatArray(KEY_DATA, data);
                return out;
            }
            case INT64: {
                LongBuffer lb = tensor.getLongBuffer();
                long[] data = new long[lb.remaining()];
                lb.get(data);
                out.putString(KEY_DTYPE, DTYPE_INT64);
                out.putLongArray(KEY_DATA, data);
                return out;
            }
            case INT32: {
                IntBuffer ib = tensor.getIntBuffer();
                int[] data = new int[ib.remaining()];
                ib.get(data);
                out.putString(KEY_DTYPE, DTYPE_INT32);
                out.putIntArray(KEY_DATA, data);
                return out;
            }
            case BOOL: {
                ByteBuffer bb = tensor.getByteBuffer();
                boolean[] data = new boolean[bb.remaining()];
                for (int i = 0; i < data.length; i++) {
                    data[i] = bb.get() != 0;
                }
                out.putString(KEY_DTYPE, DTYPE_BOOL);
                out.putBooleanArray(KEY_DATA, data);
                return out;
            }
            default:
                throw new IllegalArgumentException("Unsupported ONNX output type: " + info.type);
        }
    }

    private static void closeQuietly(OrtSession session) {
        try {
            session.close();
        } catch (Exception ignored) {}
    }
}
