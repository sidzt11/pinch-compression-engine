package com.pinch.engine.model;

import java.util.List;

/**
 * Per-file and aggregate telemetry written as manifest.json inside bulk ZIP responses.
 */
public record BulkCompressionManifest(
        int totalFiles,
        int succeeded,
        int failed,
        long totalOriginalBytes,
        long totalCompressedBytes,
        double overallSavedPercentage,
        long wallClockTimeMs,
        long cumulativeWorkerTimeMs,
        double parallelSpeedupPercentage,
        ComputeProfile computeProfile,
        List<ItemReport> items
) {
    public record ItemReport(
            String originalFilename,
            String archiveEntryName,
            String mediaCategory,
            boolean success,
            long originalSizeBytes,
            long compressedSizeBytes,
            double savedPercentage,
            long processingTimeMs,
            String optimizationSummary,
            String errorMessage
    ) {
    }
}
