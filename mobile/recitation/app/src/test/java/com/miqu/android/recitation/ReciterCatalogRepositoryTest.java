package com.miqu.android.recitation;

import com.miqu.android.recitation.data.ReciterCatalogRepository;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class ReciterCatalogRepositoryTest {

    @Test
    public void pickBestBitrate_returnsPreferredWhenAvailable() {
        int result = ReciterCatalogRepository.pickBestBitrate(
                Arrays.asList(192, 128, 64), 128, 64);
        assertEquals(128, result);
    }

    @Test
    public void pickBestBitrate_picksClosestWhenPreferredUnavailable() {
        int result = ReciterCatalogRepository.pickBestBitrate(
                Arrays.asList(64, 48, 32), 128, 64);
        assertEquals(64, result);
    }

    @Test
    public void pickNextFallbackBitrate_skipsFailedBitratesFromProbedList() {
        Set<Integer> tried = new HashSet<>(Collections.singletonList(128));
        int next = ReciterCatalogRepository.pickNextFallbackBitrate(
                128, 64, Arrays.asList(64, 48), tried);
        assertEquals(64, next);

        tried.add(64);
        int second = ReciterCatalogRepository.pickNextFallbackBitrate(
                128, 64, Arrays.asList(64, 48), tried);
        assertEquals(48, second);

        tried.add(48);
        int exhausted = ReciterCatalogRepository.pickNextFallbackBitrate(
                128, 64, Arrays.asList(64, 48), tried);
        assertEquals(-1, exhausted);
    }

    @Test
    public void pickNextFallbackBitrate_returnsMinusOneWhenNoneAvailable() {
        Set<Integer> tried = new HashSet<>(Collections.singletonList(128));
        int next = ReciterCatalogRepository.pickNextFallbackBitrate(
                128, 64, Collections.emptyList(), tried);
        assertEquals(-1, next);
    }
}
