package com.pinch.engine.util;

import com.pinch.engine.config.CompressionProperties;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Resolves FFmpeg and FFprobe executable paths cleanly across Linux, macOS, Windows, and Docker.
 * If FFMPEG_PATH points to a custom directory (e.g. C:/ffmpeg/bin/ffmpeg.exe) and FFPROBE_PATH
 * was left as default 'ffprobe', automatically discovers sibling ffprobe(.exe) in that folder.
 */
@Component
public class BinaryPathResolver {

    private final CompressionProperties properties;

    public BinaryPathResolver(CompressionProperties properties) {
        this.properties = properties;
    }

    public String resolveFfmpegPath() {
        String configured = properties.getFfmpeg().getPath();
        return (configured == null || configured.isBlank()) ? "ffmpeg" : configured.trim();
    }

    public String resolveFfprobePath() {
        String configuredProbe = properties.getFfmpeg().getFfprobePath();
        if (configuredProbe != null && !configuredProbe.isBlank() && !"ffprobe".equalsIgnoreCase(configuredProbe.trim())) {
            return configuredProbe.trim();
        }

        // Check sibling binary next to configured ffmpeg path
        String ffmpeg = resolveFfmpegPath();
        try {
            Path ffmpegPath = Paths.get(ffmpeg);
            Path parent = ffmpegPath.getParent();
            if (parent != null && Files.isDirectory(parent)) {
                String probeName = ffmpeg.toLowerCase().endsWith(".exe") ? "ffprobe.exe" : "ffprobe";
                Path sibling = parent.resolve(probeName);
                if (Files.isRegularFile(sibling)) {
                    return sibling.toAbsolutePath().toString();
                }
            }
        } catch (Exception ignored) {
            // Fall back to system PATH lookup
        }

        return "ffprobe";
    }
}
