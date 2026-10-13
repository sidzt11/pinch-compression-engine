package com.pinch.engine.model;

/**
 * Temporal motion complexity derived from the P-frame to I-frame packet byte ratio.
 *
 * <ul>
 *   <li>{@link #LOW}: Slides, screen recordings, podcasts, static cameras (MotionRatio &lt; 0.10)</li>
 *   <li>{@link #MEDIUM}: Standard vlogs, interviews, general video (0.10 &le; MotionRatio &le; 0.25)</li>
 *   <li>{@link #HIGH}: Sports, gaming, handheld fast action (MotionRatio &gt; 0.25)</li>
 *   <li>{@link #UNKNOWN}: Probe unavailable or insufficient frame data</li>
 * </ul>
 */
public enum MotionComplexity {
    LOW,
    MEDIUM,
    HIGH,
    UNKNOWN
}
