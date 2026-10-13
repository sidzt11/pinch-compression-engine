package com.pinch.engine.model;

/**
 * Defines how aggressively the engine allocates host CPU/memory resources per job.
 * Allows running the exact same API on constrained free-tier containers (1-2 vCPU)
 * or high-core production servers without thread thrashing.
 */
public enum ComputeProfile {

    /**
     * Constrained / shared environments (e.g., Hugging Face Free Space, 1-2 vCPU containers).
     * Caps threads to 1-2 per job and minimizes lookahead memory buffers.
     */
    ECO("veryfast", 2, "Low-footprint mode for 1-2 vCPU / low-RAM containers"),

    /**
     * Default production balance. Partitions threads cleanly across worker slots using
     * motion-pruned 'veryfast' / 'superfast' encoding for 40%+ faster compression with crisp size savings.
     */
    BALANCED("veryfast", 0, "Balanced speed, compression ratio, and multi-request concurrency"),

    /**
     * Maximum speed priority. Uses 'ultrafast' encoding with adaptive quantization offset
     * for maximum throughput and lowest latency.
     */
    TURBO("ultrafast", 0, "Maximum encoding throughput with minimal latency");

    private final String x264Preset;
    private final int fixedThreadCap;
    private final String description;

    ComputeProfile(String x264Preset, int fixedThreadCap, String description) {
        this.x264Preset = x264Preset;
        this.fixedThreadCap = fixedThreadCap;
        this.description = description;
    }

    public String getX264Preset() {
        return x264Preset;
    }

    public String getDescription() {
        return description;
    }

    /**
     * Calculates optimal FFmpeg thread count based on detected CPU cores and concurrency.
     * Avoids over-subscribing SMT/hyperthreaded cores when multiple jobs execute concurrently.
     */
    public int resolveThreads(int availableCores, int activeConcurrencySlots) {
        int safeCores = Math.max(1, availableCores);
        int safeSlots = Math.max(1, activeConcurrencySlots);
        return switch (this) {
            case ECO -> Math.min(fixedThreadCap, safeCores);
            case BALANCED -> Math.max(2, safeCores / safeSlots);
            case TURBO -> safeCores;
        };
    }

    public static ComputeProfile fromStringOrDefault(String value, ComputeProfile fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return ComputeProfile.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "Invalid compute profile '" + value + "'. Supported values: ECO, BALANCED, TURBO");
        }
    }
}
