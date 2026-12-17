package com.anis.android.watch.pipes;

import androidx.annotation.NonNull;

/**
 * Strategy contract for a Watch playback + metadata pipeline.
 * Each implementation encapsulates both how video playback starts and how details / "More" work.
 */
public interface PlaybackPipe {

    @NonNull
    PipeMode getMode();

    /** Starts playback and any eager metadata strategy defined by this pipe. */
    void startPlayback(@NonNull PipePlayRequest request, @NonNull PipeHost host);

    /** Handles a user tap on the "More" (Description) button for the active video. */
    void onMoreClicked(@NonNull PipePlayRequest request, @NonNull PipeHost host);
}
