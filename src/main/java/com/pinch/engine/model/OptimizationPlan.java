package com.pinch.engine.model;

import java.util.List;

/**
 * The concrete, explainable encoding plan synthesized by SmartCompressionOptimizer
 * before FFmpeg is invoked.
 */
public record OptimizationPlan(
        boolean smartModeApplied,
        boolean videoStreamCopy,
        boolean audioStreamCopy,
        int requestedQualityParam,
        int effectiveQualityParam,
        String videoEncoder,
        HardwareAccelerator acceleratorUsed,
        ComputeProfile computeProfile,
        String encoderPreset,
        int threadsAllocated,
        long maxVideoBitrateKbps,
        int targetMaxWidth,
        List<String> ffmpegOptions,
        String rationale
) {
}
