package com.pinch.engine.optimizer;

import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.model.MediaProbeInfo;
import com.pinch.engine.model.MotionComplexity;
import com.pinch.engine.model.OptimizationPlan;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SmartCompressionOptimizerTest {

    private final SmartCompressionOptimizer optimizer = new SmartCompressionOptimizer();

    @Test
    void buildVideoPlan_ShouldShortCircuitWithStreamCopy_WhenAlreadyLowDensityH264() {
        MediaProbeInfo lowBppH264 = new MediaProbeInfo(
                true, "mov,mp4", 12.0, 1_500_000L,
                "h264", 1280, 720, 30.0, 750_000L,
                "aac", 96_000L, 44100,
                0.0271, 0.08, MotionComplexity.LOW
        );

        OptimizationPlan plan = optimizer.buildVideoPlan(
                lowBppH264, 28, ComputeProfile.BALANCED, HardwareAccelerator.CPU, 8, 4, true, 1920);

        assertTrue(plan.videoStreamCopy());
        assertTrue(plan.audioStreamCopy());
        assertTrue(plan.ffmpegOptions().contains("copy"));
    }

    @Test
    void buildVideoPlan_ShouldPruneMotionSearchAndCopyAudio_WhenLowMotionSlideVideo() {
        MediaProbeInfo slideVideo = new MediaProbeInfo(
                true, "mov,mp4", 30.0, 25_000_000L,
                "h264", 1920, 1080, 30.0, 6_000_000L,
                "aac", 128_000L, 48000,
                0.0964, 0.04, MotionComplexity.LOW
        );

        OptimizationPlan plan = optimizer.buildVideoPlan(
                slideVideo, 28, ComputeProfile.BALANCED, HardwareAccelerator.CPU, 8, 4, true, 1920);

        assertFalse(plan.videoStreamCopy());
        assertTrue(plan.audioStreamCopy());
        assertEquals(30, plan.effectiveQualityParam()); // +2 CRF on LOW motion
        assertEquals("veryfast", plan.encoderPreset());
        assertTrue(plan.maxVideoBitrateKbps() > 0);
        assertTrue(plan.ffmpegOptions().contains("-x264-params"));
        assertTrue(plan.ffmpegOptions().stream().anyMatch(s -> s.contains("me=dia")));
    }

    @Test
    void buildVideoPlan_ShouldDownscale4KAndUseGpuFlags_When4KNvencRequested() {
        MediaProbeInfo raw4k = new MediaProbeInfo(
                true, "matroska,webm", 20.0, 80_000_000L,
                "hevc", 3840, 2160, 60.0, 32_000_000L,
                "pcm_s16le", 1_536_000L, 48000,
                0.0643, 0.31, MotionComplexity.HIGH
        );

        OptimizationPlan plan = optimizer.buildVideoPlan(
                raw4k, 28, ComputeProfile.TURBO, HardwareAccelerator.NVENC, 12, 4, true, 1920);

        assertEquals("h264_nvenc", plan.videoEncoder());
        assertFalse(plan.audioStreamCopy());
        assertTrue(plan.ffmpegOptions().contains("-vf"));
        assertTrue(plan.ffmpegOptions().contains("scale='min(1920,iw)':-2"));
    }

    @Test
    void buildAudioPlan_ShouldStreamCopy_WhenAlreadyMp3AtOrBelowTargetBitrate() {
        MediaProbeInfo mp3Probe = new MediaProbeInfo(
                true, "mp3", 180.0, 2_880_000L,
                null, 0, 0, 0.0, 0L,
                "mp3", 128_000L, 44100,
                0.0, 0.0, MotionComplexity.UNKNOWN
        );

        OptimizationPlan plan = optimizer.buildAudioPlan(
                mp3Probe, 128, AudioFormat.MP3, ComputeProfile.BALANCED, 8, 4, true);

        assertTrue(plan.audioStreamCopy());
        assertTrue(plan.ffmpegOptions().contains("copy"));
    }

    @Test
    void buildAudioPlan_ShouldCapBitrate_WhenLossySourceHasLowerBitrateThanRequested() {
        MediaProbeInfo lowBitrateOgg = new MediaProbeInfo(
                true, "ogg", 60.0, 720_000L,
                null, 0, 0, 0.0, 0L,
                "vorbis", 92_000L, 44100,
                0.0, 0.0, MotionComplexity.UNKNOWN
        );

        OptimizationPlan plan = optimizer.buildAudioPlan(
                lowBitrateOgg, 256, AudioFormat.MP3, ComputeProfile.BALANCED, 8, 4, true);

        assertFalse(plan.audioStreamCopy());
        assertEquals(96, plan.effectiveQualityParam());
    }
}
