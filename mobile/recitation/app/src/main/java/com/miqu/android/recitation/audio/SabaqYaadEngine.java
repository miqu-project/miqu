package com.miqu.android.recitation.audio;

import com.miqu.android.recitation.util.QuranAudioPlayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure state machine for the Sabaq Yaad memorisation method.
 *
 * <p>For each block of up to {@value #DEFAULT_BLOCK_SIZE} consecutive verses [v1..vn]:
 * <ol>
 *   <li>Play vi, then (in interactive mode) wait silently for duration(vi), repeated 3 times.</li>
 *   <li>If i &gt; 1, play v1..vi back-to-back, then (in interactive mode) wait silently for
 *       sum(duration(v1..vi)), repeated 3 times.</li>
 * </ol>
 * After completing a 15-verse block, accumulation resets for the next block.</p>
 */
public class SabaqYaadEngine {

    public static final int DEFAULT_REPEATS = 3;
    public static final int DEFAULT_BLOCK_SIZE = 15;
    private static final long FALLBACK_VERSE_DURATION_MS = 3_000L;

    public static final String PHASE_PLAY_SINGLE = "PLAY_SINGLE";
    public static final String PHASE_WAIT_SINGLE = "WAIT_SINGLE";
    public static final String PHASE_PLAY_ACCUM = "PLAY_ACCUM";
    public static final String PHASE_WAIT_ACCUM = "WAIT_ACCUM";
    public static final String PHASE_COMPLETED = "COMPLETED";

    public static final class VerseRef {
        public final int surahId;
        public final int verseNumber;

        public VerseRef(int surahId, int verseNumber) {
            this.surahId = surahId;
            this.verseNumber = verseNumber;
        }

        public String key() {
            return surahId + ":" + verseNumber;
        }
    }

    private final List<VerseRef> queue;
    private final boolean interactive;
    private final int repeatsPerStep;
    private final int blockSize;
    private final Map<String, Long> durationCache = new HashMap<>();

    private int blockStart = 0;
    private int currentOffset = 0;
    private int repeatIndex = 1;
    private int accumIndex = 0;
    private String phase = PHASE_PLAY_SINGLE;
    private long lastWaitDurationMs = 0L;

    public SabaqYaadEngine(
            List<VerseRef> verses,
            boolean interactive,
            int repeatsPerStep,
            int blockSize) {
        this.queue = verses != null ? new ArrayList<>(verses) : new ArrayList<>();
        this.interactive = interactive;
        this.repeatsPerStep = Math.max(1, repeatsPerStep);
        this.blockSize = Math.max(1, blockSize);
        if (this.queue.isEmpty()) {
            this.phase = PHASE_COMPLETED;
        }
    }

    public static List<VerseRef> buildContinuousQueue(
            int startSurah,
            int startVerse,
            int endSurah,
            int endVerse) {
        int[] totals = QuranAudioPlayer.SURAH_TOTAL_VERSES;
        int s1 = clamp(startSurah, 1, totals.length);
        int s2 = clamp(endSurah, 1, totals.length);
        if (s2 < s1) {
            int tmpS = s1;
            s1 = s2;
            s2 = tmpS;
            int tmpV = startVerse;
            startVerse = endVerse;
            endVerse = tmpV;
        }

        int v1 = clamp(startVerse, 1, totals[s1 - 1]);
        int v2 = clamp(endVerse, 1, totals[s2 - 1]);
        if (s1 == s2 && v2 < v1) {
            int tmpV = v1;
            v1 = v2;
            v2 = tmpV;
        }

        List<VerseRef> result = new ArrayList<>();
        for (int s = s1; s <= s2; s++) {
            int from = (s == s1) ? v1 : 1;
            int to = (s == s2) ? v2 : totals[s - 1];
            for (int v = from; v <= to; v++) {
                result.add(new VerseRef(s, v));
            }
        }
        return result;
    }

    public static int countVersesInRange(
            int startSurah,
            int startVerse,
            int endSurah,
            int endVerse) {
        return buildContinuousQueue(startSurah, startVerse, endSurah, endVerse).size();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public boolean isInteractive() {
        return interactive;
    }

    public int getRepeatsPerStep() {
        return repeatsPerStep;
    }

    public int getBlockSize() {
        return blockSize;
    }

    public int getTotalVerses() {
        return queue.size();
    }

    public int getBlockIndex() {
        return (blockStart / blockSize) + 1;
    }

    public int getTotalBlocks() {
        if (queue.isEmpty()) return 0;
        return (queue.size() + blockSize - 1) / blockSize;
    }

    public int getCurrentBlockLength() {
        if (queue.isEmpty()) return 0;
        return Math.min(blockSize, queue.size() - blockStart);
    }

    public int getBlockStartIndex() {
        return blockStart;
    }

    /** 1-based position of the verse currently being learned inside its block. */
    public int getLearningPositionInBlock() {
        return currentOffset + 1;
    }

    /** 1-based position of the verse currently being learned across the entire session. */
    public int getGlobalLearningPosition() {
        if (queue.isEmpty()) return 0;
        return Math.min(queue.size(), blockStart + currentOffset + 1);
    }

    public int getRepeatIndex() {
        return repeatIndex;
    }

    public String getPhase() {
        return phase;
    }

    public boolean isCompleted() {
        return PHASE_COMPLETED.equals(phase);
    }

    public boolean isWaitingPhase() {
        return PHASE_WAIT_SINGLE.equals(phase) || PHASE_WAIT_ACCUM.equals(phase);
    }

    public long getLastWaitDurationMs() {
        return lastWaitDurationMs;
    }

    public List<VerseRef> getQueue() {
        return Collections.unmodifiableList(queue);
    }

    public VerseRef getActiveVerse() {
        if (queue.isEmpty() || isCompleted()) return null;
        int idx;
        if (PHASE_PLAY_ACCUM.equals(phase) || PHASE_WAIT_ACCUM.equals(phase)) {
            idx = PHASE_WAIT_ACCUM.equals(phase)
                    ? blockStart + currentOffset
                    : blockStart + accumIndex;
        } else {
            idx = blockStart + currentOffset;
        }
        if (idx < 0 || idx >= queue.size()) return null;
        return queue.get(idx);
    }

    public VerseRef getLearningVerse() {
        if (queue.isEmpty()) return null;
        int idx = clamp(blockStart + currentOffset, 0, queue.size() - 1);
        return queue.get(idx);
    }

    /** Next verse to prewarm during playback, or null if not applicable. */
    public VerseRef getNextVerseToPrewarm() {
        if (isCompleted() || queue.isEmpty()) return null;
        if (PHASE_PLAY_ACCUM.equals(phase) && accumIndex < currentOffset) {
            return queue.get(blockStart + accumIndex + 1);
        }
        if (PHASE_PLAY_SINGLE.equals(phase) && !interactive) {
            if (repeatIndex < repeatsPerStep) {
                return queue.get(blockStart + currentOffset);
            }
            if (currentOffset > 0) {
                return queue.get(blockStart);
            }
            if (blockStart + currentOffset + 1 < queue.size()) {
                return queue.get(blockStart + currentOffset + 1);
            }
        }
        if (PHASE_PLAY_ACCUM.equals(phase) && !interactive && accumIndex == currentOffset) {
            if (repeatIndex < repeatsPerStep) {
                return queue.get(blockStart);
            }
            if (blockStart + currentOffset + 1 < queue.size()) {
                return queue.get(blockStart + currentOffset + 1);
            }
        }
        return null;
    }

    public void recordDuration(int surahId, int verseNumber, long durationMs) {
        if (durationMs > 0) {
            durationCache.put(surahId + ":" + verseNumber, durationMs);
        }
    }

    public long getCachedDuration(VerseRef ref) {
        if (ref == null) return FALLBACK_VERSE_DURATION_MS;
        Long d = durationCache.get(ref.key());
        return (d != null && d > 0) ? d : FALLBACK_VERSE_DURATION_MS;
    }

    public long getAccumulatedDurationMs() {
        long total = 0L;
        int end = Math.min(queue.size() - 1, blockStart + currentOffset);
        for (int i = blockStart; i <= end; i++) {
            total += getCachedDuration(queue.get(i));
        }
        return Math.max(FALLBACK_VERSE_DURATION_MS, total);
    }

    /** Called when the current playing verse completes. */
    public void onVerseCompleted(int surahId, int verseNumber, long durationMs) {
        if (isCompleted() || isWaitingPhase()) return;
        recordDuration(surahId, verseNumber, durationMs);

        if (PHASE_PLAY_SINGLE.equals(phase)) {
            if (interactive) {
                lastWaitDurationMs = getCachedDuration(new VerseRef(surahId, verseNumber));
                phase = PHASE_WAIT_SINGLE;
            } else {
                advanceAfterSingleWait();
            }
        } else if (PHASE_PLAY_ACCUM.equals(phase)) {
            if (accumIndex < currentOffset) {
                accumIndex++;
            } else if (interactive) {
                lastWaitDurationMs = getAccumulatedDurationMs();
                phase = PHASE_WAIT_ACCUM;
            } else {
                advanceAfterAccumWait();
            }
        }
    }

    /** Called when the silent wait countdown finishes in interactive mode. */
    public void onWaitCompleted() {
        if (PHASE_WAIT_SINGLE.equals(phase)) {
            lastWaitDurationMs = 0L;
            advanceAfterSingleWait();
        } else if (PHASE_WAIT_ACCUM.equals(phase)) {
            lastWaitDurationMs = 0L;
            advanceAfterAccumWait();
        }
    }

    /** Skips forward to the next verse in the session (starting from rep 1, single phase). */
    public void skipNextVerse() {
        if (isCompleted()) return;
        lastWaitDurationMs = 0L;
        advanceToNextVerseOrBlock();
    }

    /** Skips back to the previous verse in the session (starting from rep 1, single phase). */
    public void skipPreviousVerse() {
        if (queue.isEmpty()) return;
        lastWaitDurationMs = 0L;
        if (currentOffset > 0) {
            currentOffset--;
        } else if (blockStart >= blockSize) {
            blockStart -= blockSize;
            currentOffset = Math.min(blockSize, queue.size() - blockStart) - 1;
        } else {
            currentOffset = 0;
        }
        repeatIndex = 1;
        accumIndex = 0;
        phase = PHASE_PLAY_SINGLE;
    }

    private void advanceAfterSingleWait() {
        if (repeatIndex < repeatsPerStep) {
            repeatIndex++;
            phase = PHASE_PLAY_SINGLE;
        } else if (currentOffset == 0) {
            // First verse in the block has nothing to accumulate with yet.
            advanceToNextVerseOrBlock();
        } else {
            repeatIndex = 1;
            accumIndex = 0;
            phase = PHASE_PLAY_ACCUM;
        }
    }

    private void advanceAfterAccumWait() {
        if (repeatIndex < repeatsPerStep) {
            repeatIndex++;
            accumIndex = 0;
            phase = PHASE_PLAY_ACCUM;
        } else {
            advanceToNextVerseOrBlock();
        }
    }

    private void advanceToNextVerseOrBlock() {
        if (currentOffset + 1 < getCurrentBlockLength()) {
            currentOffset++;
            repeatIndex = 1;
            accumIndex = 0;
            phase = PHASE_PLAY_SINGLE;
        } else if (blockStart + blockSize < queue.size()) {
            blockStart += blockSize;
            currentOffset = 0;
            repeatIndex = 1;
            accumIndex = 0;
            phase = PHASE_PLAY_SINGLE;
        } else {
            phase = PHASE_COMPLETED;
        }
    }

    /** Human-readable range label for the current accumulation group (e.g. "1–3"). */
    public String getAccumRangeLabel() {
        if (queue.isEmpty()) return "";
        VerseRef first = queue.get(blockStart);
        VerseRef last = queue.get(Math.min(queue.size() - 1, blockStart + currentOffset));
        if (first.surahId == last.surahId) {
            return first.verseNumber + "–" + last.verseNumber;
        }
        return first.surahId + ":" + first.verseNumber + "–" + last.surahId + ":" + last.verseNumber;
    }

    /** Compact status label for PlayerActivity and notifications. */
    public String getStatusLabel() {
        if (isCompleted()) {
            return "Sabaq Yaad completed";
        }
        String modeTag = interactive ? "Sabaq Yaad" : "Sabaq Yaad (Auto)";
        int blockLen = getCurrentBlockLength();
        String blockPart = getTotalBlocks() > 1
                ? " • Block " + getBlockIndex() + "/" + getTotalBlocks()
                : "";
        switch (phase) {
            case PHASE_PLAY_SINGLE:
                return modeTag + " • Verse " + getLearningPositionInBlock() + "/" + blockLen
                        + " • Rep " + repeatIndex + "/" + repeatsPerStep + blockPart;
            case PHASE_WAIT_SINGLE:
                return "Your turn (Verse " + getLearningPositionInBlock() + ")"
                        + " • Rep " + repeatIndex + "/" + repeatsPerStep + blockPart;
            case PHASE_PLAY_ACCUM:
                return "Accumulate " + getAccumRangeLabel()
                        + " • Rep " + repeatIndex + "/" + repeatsPerStep + blockPart;
            case PHASE_WAIT_ACCUM:
                return "Your turn (" + getAccumRangeLabel() + ")"
                        + " • Rep " + repeatIndex + "/" + repeatsPerStep + blockPart;
            default:
                return modeTag;
        }
    }
}
