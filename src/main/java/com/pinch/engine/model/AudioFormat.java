package com.pinch.engine.model;

/**
 * Supported target audio codecs and container metadata.
 */
public enum AudioFormat {

    MP3("libmp3lame", ".mp3", "audio/mpeg", "mp3"),
    AAC("aac", ".m4a", "audio/mp4", "aac"),
    OPUS("libopus", ".opus", "audio/opus", "opus");

    private final String ffmpegCodec;
    private final String extension;
    private final String contentType;
    private final String probeCodecName;

    AudioFormat(String ffmpegCodec, String extension, String contentType, String probeCodecName) {
        this.ffmpegCodec = ffmpegCodec;
        this.extension = extension;
        this.contentType = contentType;
        this.probeCodecName = probeCodecName;
    }

    public String getFfmpegCodec() {
        return ffmpegCodec;
    }

    public String getExtension() {
        return extension;
    }

    public String getContentType() {
        return contentType;
    }

    public String getProbeCodecName() {
        return probeCodecName;
    }

    public static AudioFormat fromStringOrDefault(String value, AudioFormat fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return AudioFormat.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "Invalid audio format '" + value + "'. Supported formats: mp3, aac, opus");
        }
    }
}
