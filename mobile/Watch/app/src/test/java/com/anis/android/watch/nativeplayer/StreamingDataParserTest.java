package com.anis.android.watch.nativeplayer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class StreamingDataParserTest {

    @Test
    public void parseAndSelectResolutionAndCodec() throws Exception {
        JSONObject playerJson = buildSamplePlayerResponse();
        StreamingManifest manifest = StreamingDataParser.parse("dQw4w9WgXcQ", playerJson);

        assertTrue(manifest.hasAdaptivePair());
        assertTrue(manifest.hasDirectPlayableStreams());
        assertTrue(manifest.hasAnyPlayableSource());
        assertEquals(1, manifest.muxedFormats.size());
        assertEquals(4, manifest.videoFormats.size());
        assertEquals(2, manifest.audioFormats.size());

        List<String> resolutions = manifest.getAvailableResolutions();
        assertEquals(List.of("2160p60", "1080p60", "720p"), resolutions);

        List<String> videoCodecs = manifest.getAvailableVideoCodecs();
        assertEquals(List.of("VP9", "AV1", "H.264"), videoCodecs);

        // Auto selects <= 1080p highest quality (1080p60 AV1 beats VP9 in rank)
        StreamFormat autoVideo = manifest.selectVideoFormat("auto", "auto");
        assertNotNull(autoVideo);
        assertEquals(1080, autoVideo.height);
        assertEquals("AV1", autoVideo.codecFamily);

        // Exact resolution + specific codec
        StreamFormat vp9_1080 = manifest.selectVideoFormat("1080p60", "VP9");
        assertNotNull(vp9_1080);
        assertEquals(248, vp9_1080.itag);
        assertEquals("VP9", vp9_1080.codecFamily);

        // 4K selection
        StreamFormat uhd = manifest.selectVideoFormat("2160p60", "auto");
        assertNotNull(uhd);
        assertEquals(315, uhd.itag);
        assertEquals(2160, uhd.height);

        // Audio codec selection
        StreamFormat opus = manifest.selectAudioFormat("Opus");
        assertNotNull(opus);
        assertEquals(251, opus.itag);
        assertEquals("Opus", opus.codecFamily);

        StreamFormat aac = manifest.selectAudioFormat("AAC");
        assertNotNull(aac);
        assertEquals(140, aac.itag);
        assertEquals("AAC", aac.codecFamily);
    }

    @Test
    public void skipsCipheredFormatsWithoutDirectUrl() throws Exception {
        JSONObject cipherOnly = new JSONObject()
                .put("itag", 137)
                .put("mimeType", "video/mp4; codecs=\"avc1.640028\"")
                .put("height", 1080)
                .put("qualityLabel", "1080p")
                .put("signatureCipher", "s=abc&url=https://example.com");

        JSONObject streamingData = new JSONObject()
                .put("adaptiveFormats", new JSONArray().put(cipherOnly));
        JSONObject root = new JSONObject().put("streamingData", streamingData);

        StreamingManifest manifest = StreamingDataParser.parse("vid123", root);
        assertFalse(manifest.hasAnyPlayableSource());
        assertTrue(manifest.videoFormats.isEmpty());
    }

    @Test
    public void jsonRoundTripPreservesManifest() throws Exception {
        StreamingManifest original = StreamingDataParser.parse("dQw4w9WgXcQ", buildSamplePlayerResponse());
        JSONObject serialized = original.toJson();
        StreamingManifest restored = StreamingManifest.fromJson(serialized);

        assertNotNull(restored);
        assertEquals(original.videoId, restored.videoId);
        assertEquals(original.videoFormats.size(), restored.videoFormats.size());
        assertEquals(original.audioFormats.size(), restored.audioFormats.size());
        assertEquals(original.muxedFormats.size(), restored.muxedFormats.size());
    }

    private JSONObject buildSamplePlayerResponse() throws Exception {
        JSONArray formats = new JSONArray()
                .put(new JSONObject()
                        .put("itag", 18)
                        .put("url", "https://example.com/muxed_360.mp4")
                        .put("mimeType", "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"")
                        .put("width", 640)
                        .put("height", 360)
                        .put("fps", 30)
                        .put("qualityLabel", "360p")
                        .put("bitrate", 600000));

        JSONArray adaptive = new JSONArray()
                .put(new JSONObject()
                        .put("itag", 315)
                        .put("url", "https://example.com/2160p_vp9.webm")
                        .put("mimeType", "video/webm; codecs=\"vp09.00.51.08\"")
                        .put("width", 3840)
                        .put("height", 2160)
                        .put("fps", 60)
                        .put("qualityLabel", "2160p60")
                        .put("bitrate", 18000000))
                .put(new JSONObject()
                        .put("itag", 399)
                        .put("url", "https://example.com/1080p_av1.mp4")
                        .put("mimeType", "video/mp4; codecs=\"av01.0.09M.08\"")
                        .put("width", 1920)
                        .put("height", 1080)
                        .put("fps", 60)
                        .put("qualityLabel", "1080p60")
                        .put("bitrate", 2400000))
                .put(new JSONObject()
                        .put("itag", 248)
                        .put("url", "https://example.com/1080p_vp9.webm")
                        .put("mimeType", "video/webm; codecs=\"vp09.00.41.08\"")
                        .put("width", 1920)
                        .put("height", 1080)
                        .put("fps", 60)
                        .put("qualityLabel", "1080p60")
                        .put("bitrate", 2400000))
                .put(new JSONObject()
                        .put("itag", 136)
                        .put("url", "https://example.com/720p_avc.mp4")
                        .put("mimeType", "video/mp4; codecs=\"avc1.4d401f\"")
                        .put("width", 1280)
                        .put("height", 720)
                        .put("fps", 30)
                        .put("qualityLabel", "720p")
                        .put("bitrate", 1200000))
                .put(new JSONObject()
                        .put("itag", 251)
                        .put("url", "https://example.com/audio_opus.webm")
                        .put("mimeType", "audio/webm; codecs=\"opus\"")
                        .put("bitrate", 132000)
                        .put("audioChannels", 2)
                        .put("audioSampleRate", "48000"))
                .put(new JSONObject()
                        .put("itag", 140)
                        .put("url", "https://example.com/audio_aac.m4a")
                        .put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"")
                        .put("bitrate", 128000)
                        .put("audioChannels", 2)
                        .put("audioSampleRate", "44100"));

        JSONObject streamingData = new JSONObject()
                .put("expiresInSeconds", "21540")
                .put("formats", formats)
                .put("adaptiveFormats", adaptive);

        return new JSONObject().put("streamingData", streamingData);
    }
}
