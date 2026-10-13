package com.pinch.engine.model;

/**
 * Target compute hardware for H.264 video encoding.
 * Supports CPU (libx264) as well as vendor GPU encoders with graceful CPU fallback.
 */
public enum HardwareAccelerator {

    AUTO("auto", "Automatically selects available GPU encoder or falls back to CPU"),
    CPU("libx264", "Software x264 CPU encoder (universal compatibility)"),
    NVENC("h264_nvenc", "NVIDIA NVENC GPU hardware encoder"),
    QSV("h264_qsv", "Intel QuickSync Video hardware encoder"),
    AMF("h264_amf", "AMD Advanced Media Framework GPU encoder"),
    VIDEOTOOLBOX("h264_videotoolbox", "Apple Silicon / macOS VideoToolbox hardware encoder"),
    VAAPI("h264_vaapi", "Linux VA-API hardware encoder");

    private final String ffmpegEncoder;
    private final String description;

    HardwareAccelerator(String ffmpegEncoder, String description) {
        this.ffmpegEncoder = ffmpegEncoder;
        this.description = description;
    }

    public String getFfmpegEncoder() {
        return ffmpegEncoder;
    }

    public String getDescription() {
        return description;
    }

    public boolean isHardwareGpu() {
        return this != CPU && this != AUTO;
    }

    public static HardwareAccelerator fromStringOrDefault(String value, HardwareAccelerator fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return HardwareAccelerator.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "Invalid accelerator '" + value + "'. Supported: AUTO, CPU, NVENC, QSV, AMF, VIDEOTOOLBOX, VAAPI");
        }
    }
}
