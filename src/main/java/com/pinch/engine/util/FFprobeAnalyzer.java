package com.pinch.engine.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pinch.engine.model.MediaProbeInfo;
import com.pinch.engine.model.MotionComplexity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Single-pass, zero-decode media telemetry &amp; packet complexity analyzer built on FFprobe.
 *
 * <p>Executes <b>one</b> lightweight {@code ffprobe} command that simultaneously extracts
 * container format, audio/video stream headers, and 1.5 seconds of raw demuxed packet sizes
 * ({@code packet=codec_type,flags,size}) without decoding a single pixel.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FFprobeAnalyzer {

    private static final double LOW_MOTION_THRESHOLD = 0.10;
    private static final double HIGH_MOTION_THRESHOLD = 0.25;

    private final BinaryPathResolver binaryResolver;
    private final ObjectMapper objectMapper;

    public MediaProbeInfo probe(Path mediaFile) {
        long fileSize = safeFileSize(mediaFile);
        String ffprobe = binaryResolver.resolveFfprobePath();

        // Single process invocation: streams + format + 1.5s packet header sample!
        List<String> singlePassCmd = List.of(
                ffprobe,
                "-v", "error",
                "-read_intervals", "%+#1.5",
                "-show_format",
                "-show_streams",
                "-show_entries", "packet=codec_type,flags,size",
                "-print_format", "json",
                mediaFile.toAbsolutePath().toString()
        );

        try {
            String jsonOutput = runQuickCommand(singlePassCmd, 8);
            if (jsonOutput == null || jsonOutput.isBlank()) {
                return MediaProbeInfo.empty(fileSize);
            }

            JsonNode root = objectMapper.readTree(jsonOutput);
            JsonNode formatNode = root.path("format");
            String containerFormat = formatNode.path("format_name").asText("unknown");
            double duration = parseDouble(formatNode.path("duration").asText(null), 0.0);
            long totalBitrate = parseLong(formatNode.path("bit_rate").asText(null), 0L);

            String videoCodec = null;
            int width = 0;
            int height = 0;
            double fps = 0.0;
            long videoBitrate = 0L;

            String audioCodec = null;
            long audioBitrate = 0L;
            int sampleRate = 0;

            JsonNode streams = root.path("streams");
            if (streams.isArray()) {
                for (JsonNode stream : streams) {
                    String codecType = stream.path("codec_type").asText("");
                    if ("video".equals(codecType) && videoCodec == null) {
                        if (stream.path("disposition").path("attached_pic").asInt(0) == 1) {
                            continue;
                        }
                        videoCodec = stream.path("codec_name").asText(null);
                        width = stream.path("width").asInt(0);
                        height = stream.path("height").asInt(0);
                        fps = parseFrameRate(stream.path("avg_frame_rate").asText(
                                stream.path("r_frame_rate").asText("0/1")));
                        videoBitrate = parseLong(stream.path("bit_rate").asText(null), 0L);
                    } else if ("audio".equals(codecType) && audioCodec == null) {
                        audioCodec = stream.path("codec_name").asText(null);
                        audioBitrate = parseLong(stream.path("bit_rate").asText(null), 0L);
                        sampleRate = parseInt(stream.path("sample_rate").asText(null), 0);
                    }
                }
            }

            if (videoCodec != null && videoBitrate <= 0) {
                long estimatedTotal = totalBitrate > 0
                        ? totalBitrate
                        : (duration > 0 ? (long) ((fileSize * 8.0) / duration) : 0L);
                videoBitrate = Math.max(0L, estimatedTotal - (audioBitrate > 0 ? audioBitrate : 128_000L));
            }
            if (audioCodec != null && videoCodec == null && audioBitrate <= 0 && totalBitrate > 0) {
                audioBitrate = totalBitrate;
            }

            double safeFps = fps > 0 ? fps : 30.0;
            double bpp = (width > 0 && height > 0 && videoBitrate > 0)
                    ? (double) videoBitrate / ((double) width * height * safeFps)
                    : 0.0;

            double motionRatio = 0.0;
            MotionComplexity complexity = MotionComplexity.UNKNOWN;
            if (videoCodec != null && width > 0 && height > 0) {
                motionRatio = computeMotionRatioFromPackets(root.path("packets"));
                if (motionRatio > 0.0) {
                    complexity = classifyMotion(motionRatio);
                }
            }

            return new MediaProbeInfo(
                    true,
                    containerFormat,
                    round3(duration),
                    fileSize,
                    videoCodec,
                    width,
                    height,
                    round2(fps),
                    videoBitrate,
                    audioCodec,
                    audioBitrate,
                    sampleRate,
                    round4(bpp),
                    round4(motionRatio),
                    complexity
            );

        } catch (Exception ex) {
            log.debug("FFprobe inspection skipped/degraded for {}: {}", mediaFile.getFileName(), ex.getMessage());
            return MediaProbeInfo.empty(fileSize);
        }
    }

    private double computeMotionRatioFromPackets(JsonNode packets) {
        if (!packets.isArray() || packets.isEmpty()) {
            return 0.0;
        }
        long keyframeBytes = 0;
        int keyframeCount = 0;
        long interBytes = 0;
        int interCount = 0;

        for (JsonNode pkt : packets) {
            if (!"video".equals(pkt.path("codec_type").asText("video"))) {
                continue;
            }
            long size = parseLong(pkt.path("size").asText(null), 0L);
            if (size <= 0) {
                continue;
            }
            String flags = pkt.path("flags").asText("");
            if (flags.startsWith("K")) {
                keyframeBytes += size;
                keyframeCount++;
            } else {
                interBytes += size;
                interCount++;
            }
        }

        if (keyframeCount == 0 || interCount == 0) {
            return 0.0;
        }
        double avgKey = (double) keyframeBytes / keyframeCount;
        double avgInter = (double) interBytes / interCount;
        return avgKey > 0 ? (avgInter / avgKey) : 0.0;
    }

    static MotionComplexity classifyMotion(double motionRatio) {
        if (motionRatio <= 0.0) {
            return MotionComplexity.UNKNOWN;
        }
        if (motionRatio < LOW_MOTION_THRESHOLD) {
            return MotionComplexity.LOW;
        }
        if (motionRatio <= HIGH_MOTION_THRESHOLD) {
            return MotionComplexity.MEDIUM;
        }
        return MotionComplexity.HIGH;
    }

    private String runQuickCommand(List<String> command, int timeoutSeconds) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(false);
        Process process = pb.start();

        byte[] stdoutBytes = process.getInputStream().readAllBytes();
        process.getErrorStream().readAllBytes();

        boolean completed = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        if (!completed) {
            process.destroyForcibly();
            return null;
        }
        if (process.exitValue() != 0) {
            return null;
        }
        return new String(stdoutBytes, StandardCharsets.UTF_8);
    }

    private static double parseFrameRate(String ratio) {
        if (ratio == null || ratio.isBlank()) {
            return 0.0;
        }
        if (ratio.contains("/")) {
            String[] parts = ratio.split("/");
            double num = parseDouble(parts[0], 0.0);
            double den = parts.length > 1 ? parseDouble(parts[1], 1.0) : 1.0;
            return den > 0 ? (num / den) : 0.0;
        }
        return parseDouble(ratio, 0.0);
    }

    private static long safeFileSize(Path path) {
        try {
            return Files.exists(path) ? Files.size(path) : 0L;
        } catch (IOException ex) {
            return 0L;
        }
    }

    private static double parseDouble(String s, double fallback) {
        if (s == null || s.isBlank() || "N/A".equalsIgnoreCase(s)) return fallback;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static long parseLong(String s, long fallback) {
        if (s == null || s.isBlank() || "N/A".equalsIgnoreCase(s)) return fallback;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static int parseInt(String s, int fallback) {
        if (s == null || s.isBlank() || "N/A".equalsIgnoreCase(s)) return fallback;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
