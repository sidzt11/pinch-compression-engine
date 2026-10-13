package com.pinch.engine.model;

import org.springframework.core.io.Resource;

/**
 * Encapsulates a compressed output stream alongside full telemetry metrics
 * for response headers and bulk manifests.
 */
public record CompressedMediaPayload(
        Resource resource,
        String outputFilename,
        String contentType,
        long originalSizeBytes,
        long compressedSizeBytes,
        double savedPercentage,
        long processingTimeMs,
        MediaProbeInfo probeInfo,
        OptimizationPlan optimizationPlan
) {
}
