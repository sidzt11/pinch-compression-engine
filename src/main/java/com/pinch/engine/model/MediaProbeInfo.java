package com.pinch.engine.model;

/**
 * Rich stream and temporal-complexity telemetry extracted via FFprobe in ~50-100ms
 * without decoding pixels.
 */
public record MediaProbeInfo(
        boolean probedSuccessfully,
        String containerFormat,
        double durationSeconds,
        long fileSizeBytes,
        String videoCodec,
        int width,
        int height,
        double fps,
        long videoBitrateBps,
        String audioCodec,
        long audioBitrateBps,
        int audioSampleRate,
        double bitsPerPixel,
        double motionRatio,
        MotionComplexity motionComplexity
) {
    public boolean hasVideo() {
        return videoCodec != null && !videoCodec.isBlank() && width > 0 && height > 0;
    }

    public boolean hasAudio() {
        return audioCodec != null && !audioCodec.isBlank();
    }

    public static MediaProbeInfo empty(long fileSizeBytes) {
        return new MediaProbeInfo(
                false, "unknown", 0.0, fileSizeBytes,
                null, 0, 0, 0.0, 0L,
                null, 0L, 0,
                0.0, 0.0, MotionComplexity.UNKNOWN
        );
    }
}
