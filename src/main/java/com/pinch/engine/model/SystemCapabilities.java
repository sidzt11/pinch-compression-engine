package com.pinch.engine.model;

import java.util.List;
import java.util.Map;

/**
 * Host compute and hardware encoder capabilities exposed via GET /api/v1/system/resources.
 */
public record SystemCapabilities(
        String service,
        String version,
        int availableCpuCores,
        long maxJvmMemoryMb,
        boolean ffmpegAvailable,
        boolean ffprobeAvailable,
        List<HardwareAccelerator> detectedAccelerators,
        HardwareAccelerator defaultAccelerator,
        ComputeProfile defaultProfile,
        int maxConcurrentJobs,
        int activeJobs,
        Map<String, String> computeProfiles
) {
}
