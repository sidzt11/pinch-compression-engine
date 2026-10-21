package com.pinch.engine.util;

import org.springframework.web.multipart.MultipartFile;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strict contract & security validator for media uploads and compression parameters.
 * Prevents FFmpeg flag injection and handles browser/CLI MIME variations gracefully.
 */
public final class MediaInputValidator {

    private static final Set<String> VIDEO_CONTENT_TYPES = Set.of(
            "video/mp4", "video/quicktime", "video/x-msvideo", "video/avi",
            "video/x-matroska", "video/webm", "video/x-flv", "video/x-ms-wmv",
            "video/mpeg", "video/3gpp"
    );

    private static final Set<String> VIDEO_EXTENSIONS = Set.of(
            ".mp4", ".mov", ".avi", ".mkv", ".webm", ".flv", ".wmv", ".mpeg", ".mpg", ".m4v", ".3gp"
    );

    private static final Set<String> AUDIO_CONTENT_TYPES = Set.of(
            "audio/mpeg", "audio/mp3", "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave",
            "audio/aac", "audio/mp4", "audio/x-m4a", "audio/flac", "audio/x-flac",
            "audio/ogg", "audio/vorbis", "audio/opus", "audio/webm"
    );

    private static final Set<String> AUDIO_EXTENSIONS = Set.of(
            ".mp3", ".wav", ".aac", ".m4a", ".flac", ".ogg", ".opus", ".wma"
    );

    private static final Pattern BITRATE_PATTERN = Pattern.compile("^(\\d{2,3})[kK]?$");

    private MediaInputValidator() {
    }

    public static void validateVideoUpload(MultipartFile file) {
        ensureNonEmpty(file);
        if (!isVideoFile(file)) {
            throw new IllegalArgumentException(
                    "Invalid video file. Supported types: MP4, MOV, MKV, WEBM, AVI, FLV, WMV. Received content-type: "
                            + file.getContentType());
        }
    }

    public static void validateAudioUpload(MultipartFile file) {
        ensureNonEmpty(file);
        if (!isAudioFile(file)) {
            throw new IllegalArgumentException(
                    "Invalid audio file. Supported types: MP3, WAV, M4A, AAC, FLAC, OGG, OPUS. Received content-type: "
                            + file.getContentType());
        }
    }

    public static boolean isVideoFile(MultipartFile file) {
        String contentType = normalizeType(file.getContentType());
        String ext = TempFileManager.extractExtension(file.getOriginalFilename());
        if (VIDEO_CONTENT_TYPES.contains(contentType)) {
            return true;
        }
        return (contentType.isEmpty() || "application/octet-stream".equals(contentType))
                && VIDEO_EXTENSIONS.contains(ext);
    }

    public static boolean isAudioFile(MultipartFile file) {
        String contentType = normalizeType(file.getContentType());
        String ext = TempFileManager.extractExtension(file.getOriginalFilename());
        if (AUDIO_CONTENT_TYPES.contains(contentType)) {
            return true;
        }
        return (contentType.isEmpty() || "application/octet-stream".equals(contentType))
                && AUDIO_EXTENSIONS.contains(ext);
    }

    public static int parseAndValidateCrf(String crfRaw) {
        if (crfRaw == null || crfRaw.isBlank()) {
            return 28;
        }
        try {
            int crf = Integer.parseInt(crfRaw.trim());
            if (crf < 0 || crf > 51) {
                throw new IllegalArgumentException("CRF must be between 0 and 51. Received: " + crf);
            }
            return crf;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("CRF must be an integer between 0 and 51. Received: '" + crfRaw + "'");
        }
    }

    public static int parseAndValidateBitrateKbps(String bitrateRaw) {
        if (bitrateRaw == null || bitrateRaw.isBlank()) {
            return 128;
        }
        Matcher matcher = BITRATE_PATTERN.matcher(bitrateRaw.trim());
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "Invalid audio bitrate '" + bitrateRaw + "'. Expected values like '64k', '128k', '192k', or '320k'.");
        }
        int kbps = Integer.parseInt(matcher.group(1));
        if (kbps < 32 || kbps > 320) {
            throw new IllegalArgumentException("Audio bitrate must be between 32k and 320k. Received: " + kbps + "k");
        }
        return kbps;
    }

    public static int validateMaxWidth(Integer maxWidth) {
        if (maxWidth == null) {
            return 1920;
        }
        if (maxWidth == 0) {
            return 0; // Preserve original resolution
        }
        if (maxWidth < 240 || maxWidth > 7680) {
            throw new IllegalArgumentException("maxWidth must be 0 (preserve) or between 240 and 7680 pixels.");
        }
        // Ensure divisible by 2 for YUV420p H.264 compatibility
        return (maxWidth % 2 == 0) ? maxWidth : (maxWidth - 1);
    }

    public static void ensureNonEmpty(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded file cannot be empty.");
        }
    }

    private static String normalizeType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int semicolon = contentType.indexOf(';');
        String base = semicolon >= 0 ? contentType.substring(0, semicolon) : contentType;
        return base.trim().toLowerCase(Locale.ROOT);
    }
}
