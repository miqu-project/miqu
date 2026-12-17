package com.anis.android.watch.pipes;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.EnumMap;
import java.util.Map;

/**
 * Central registry resolving Watch's configured {@link PipeMode} into a modular {@link PlaybackPipe}.
 */
public final class PipeRegistry {

    public static final String PREF_KEY_PIPE_ALGORITHM = "pref_pipe_algorithm";

    private static final Map<PipeMode, PlaybackPipe> PIPES = new EnumMap<>(PipeMode.class);

    static {
        register(new GoodCitizenPipe());
        register(new ModerateIframePipe());
        register(new NerdyExoPlayerPipe());
    }

    private PipeRegistry() {}

    private static void register(@NonNull PlaybackPipe pipe) {
        PIPES.put(pipe.getMode(), pipe);
    }

    @NonNull
    public static PipeMode resolveMode(@Nullable SharedPreferences prefs) {
        if (prefs == null) {
            return PipeMode.DEFAULT;
        }
        return PipeMode.fromPrefValue(prefs.getString(PREF_KEY_PIPE_ALGORITHM, PipeMode.DEFAULT.getPrefValue()));
    }

    @NonNull
    public static PlaybackPipe getPipe(@Nullable SharedPreferences prefs) {
        return getPipe(resolveMode(prefs));
    }

    @NonNull
    public static PlaybackPipe getPipe(@NonNull PipeMode mode) {
        PlaybackPipe pipe = PIPES.get(mode);
        if (pipe != null) {
            return pipe;
        }
        PlaybackPipe fallback = PIPES.get(PipeMode.DEFAULT);
        if (fallback != null) {
            return fallback;
        }
        return new GoodCitizenPipe();
    }
}
