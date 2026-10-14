package com.pinch.engine.model;

import java.util.List;

/**
 * Dry-run media analysis response returned by POST /api/v1/analyze.
 */
public record MediaAnalysisResponse(
        String filename,
        String detectedMediaCategory,
        MediaProbeInfo probe,
        OptimizationPlan recommendedPlan
) {
}
