package com.pinch.engine.benchmark;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.optimizer.SmartCompressionOptimizer;
import com.pinch.engine.resource.ResourceExecutionManager;
import com.pinch.engine.service.AudioCompressionService;
import com.pinch.engine.service.AudioCompressionServiceImpl;
import com.pinch.engine.service.BulkCompressionService;
import com.pinch.engine.service.BulkCompressionServiceImpl;
import com.pinch.engine.service.VideoCompressionService;
import com.pinch.engine.service.VideoCompressionServiceImpl;
import com.pinch.engine.util.BinaryPathResolver;
import com.pinch.engine.util.FFmpegExecutorImpl;
import com.pinch.engine.util.FFprobeAnalyzer;
import com.pinch.engine.util.TempFileManager;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live empirical benchmark comparing Legacy Pinch v1 FFmpeg execution against
 * Pinch Compression Engine v2 across Low-Motion Video, High-Motion Video, Audio,
 * Hardware Acceleration, and Parallel Bulk Compression.
 */
class LiveBenchmarkComparisonTest {

    @TempDir
    Path tempDir;

    @Test
    void benchmarkLegacyVsOptimizedEngine() throws Exception {
        String ffmpegCandidate = System.getProperty("ffmpeg.path", System.getenv("FFMPEG_PATH"));
        if (ffmpegCandidate == null || ffmpegCandidate.isBlank()) {
            ffmpegCandidate = "ffmpeg";
        }

        CompressionProperties props = new CompressionProperties();
        props.getFfmpeg().setPath(ffmpegCandidate);
        props.getStorage().setTempDir(tempDir.toString());

        BinaryPathResolver resolver = new BinaryPathResolver(props);
        ResourceExecutionManager resourceManager = new ResourceExecutionManager(props, resolver);
        var capabilities = resourceManager.getSystemCapabilities();
        Assumptions.assumeTrue(
                capabilities.ffmpegAvailable(),
                "Skipping live FFmpeg benchmark because FFmpeg binary is not installed on PATH"
        );

        TempFileManager tempFileManager = new TempFileManager(props);
        ObjectMapper mapper = new ObjectMapper();
        FFprobeAnalyzer probeAnalyzer = new FFprobeAnalyzer(resolver, mapper);
        FFmpegExecutorImpl executor = new FFmpegExecutorImpl(resolver, props);
        SmartCompressionOptimizer optimizer = new SmartCompressionOptimizer();

        VideoCompressionService videoService = new VideoCompressionServiceImpl(
                tempFileManager, probeAnalyzer, executor, optimizer, resourceManager, props);
        AudioCompressionService audioService = new AudioCompressionServiceImpl(
                tempFileManager, probeAnalyzer, executor, optimizer, resourceManager, props);
        BulkCompressionService bulkService = new BulkCompressionServiceImpl(
                videoService, audioService, tempFileManager, resourceManager, props, mapper);

        // A. Generate 10s 1080p 30fps presentation/UI-style video (smptebars + subtle motion + AAC 128k)
        Path lowMotionVideo = tempDir.resolve("presentation_1080p.mp4");
        runGenerator(resolver.resolveFfmpegPath(),
                "-f", "lavfi", "-i", "smptebars=size=1920x1080:rate=30:duration=10",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=10",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "12",
                "-c:a", "aac", "-b:a", "128k",
                lowMotionVideo.toString());

        // B. Generate 8s 1080p 30fps high-motion video (testsrc2 + AAC 128k)
        Path highMotionVideo = tempDir.resolve("dynamic_1080p.mp4");
        runGenerator(resolver.resolveFfmpegPath(),
                "-f", "lavfi", "-i", "testsrc2=size=1920x1080:rate=30:duration=8",
                "-f", "lavfi", "-i", "sine=frequency=520:duration=8",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "16",
                "-c:a", "aac", "-b:a", "128k",
                highMotionVideo.toString());

        // C. Generate 30s uncompressed PCM WAV audio file
        Path wavAudio = tempDir.resolve("speech_30s.wav");
        runGenerator(resolver.resolveFfmpegPath(),
                "-f", "lavfi", "-i", "sine=frequency=360:sample_rate=44100:duration=30",
                "-c:a", "pcm_s16le",
                wavAudio.toString());

        byte[] lowMotionBytes = Files.readAllBytes(lowMotionVideo);
        byte[] highMotionBytes = Files.readAllBytes(highMotionVideo);
        byte[] wavBytes = Files.readAllBytes(wavAudio);

        // --- Benchmark 1: Presentation/Screen Video (Legacy v1 vs Smart BALANCED vs Smart TURBO) ---
        long legacyLowMs = runLegacyVideo(executor, lowMotionVideo, tempDir.resolve("leg_low.mp4"));
        long legacyLowSize = Files.size(tempDir.resolve("leg_low.mp4"));

        CompressedMediaPayload smartLowBalanced = videoService.compress(
                new MockMultipartFile("file", "presentation.mp4", "video/mp4", lowMotionBytes),
                "28", ComputeProfile.BALANCED, HardwareAccelerator.CPU, true, 1920);
        drain(smartLowBalanced);

        // --- Benchmark 2: High-Motion Video (Legacy v1 vs Smart BALANCED vs Smart TURBO vs AUTO GPU) ---
        long legacyHighMs = runLegacyVideo(executor, highMotionVideo, tempDir.resolve("leg_high.mp4"));
        long legacyHighSize = Files.size(tempDir.resolve("leg_high.mp4"));

        CompressedMediaPayload smartHighBalanced = videoService.compress(
                new MockMultipartFile("file", "dynamic.mp4", "video/mp4", highMotionBytes),
                "28", ComputeProfile.BALANCED, HardwareAccelerator.CPU, true, 1920);
        drain(smartHighBalanced);

        CompressedMediaPayload smartHighTurbo = videoService.compress(
                new MockMultipartFile("file", "dynamic.mp4", "video/mp4", highMotionBytes),
                "28", ComputeProfile.TURBO, HardwareAccelerator.CPU, true, 1920);
        drain(smartHighTurbo);

        CompressedMediaPayload smartHighAutoHw = videoService.compress(
                new MockMultipartFile("file", "dynamic.mp4", "video/mp4", highMotionBytes),
                "28", ComputeProfile.BALANCED, HardwareAccelerator.AUTO, true, 1920);
        drain(smartHighAutoHw);

        // --- Benchmark 3: Audio WAV -> MP3 (Legacy v1 vs Smart LAME Fast-Path) ---
        long legacyAudioStart = System.nanoTime();
        executor.execute(wavAudio, tempDir.resolve("leg_aud.mp3"),
                List.of("-c:a", "libmp3lame", "-b:a", "128k", "-threads", "0"));
        long legacyAudioMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - legacyAudioStart);

        CompressedMediaPayload smartAudio = audioService.compress(
                new MockMultipartFile("file", "speech.wav", "audio/wav", wavBytes),
                "128k", AudioFormat.MP3, ComputeProfile.BALANCED, true);
        drain(smartAudio);

        // --- Benchmark 4: Mixed 4-File Batch (Actual Legacy Sequential vs Pinch v2 Parallel Bulk) ---
        long seqStart = System.nanoTime();
        runLegacyVideo(executor, lowMotionVideo, tempDir.resolve("seq1.mp4"));
        runLegacyVideo(executor, highMotionVideo, tempDir.resolve("seq2.mp4"));
        runLegacyVideo(executor, lowMotionVideo, tempDir.resolve("seq3.mp4"));
        executor.execute(wavAudio, tempDir.resolve("seq4.mp3"),
                List.of("-c:a", "libmp3lame", "-b:a", "128k", "-threads", "0"));
        long legacyBatchSequentialMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - seqStart);

        List<MultipartFile> batchUploads = List.of(
                new MockMultipartFile("files", "p1.mp4", "video/mp4", lowMotionBytes),
                new MockMultipartFile("files", "d2.mp4", "video/mp4", highMotionBytes),
                new MockMultipartFile("files", "p3.mp4", "video/mp4", lowMotionBytes),
                new MockMultipartFile("files", "s4.wav", "audio/wav", wavBytes)
        );
        BulkCompressionService.BulkZipResult bulkRes = bulkService.compressBatch(
                batchUploads, "28", "128k", AudioFormat.MP3, ComputeProfile.BALANCED, HardwareAccelerator.AUTO, true, 1920);
        try (InputStream in = bulkRes.zipResource().getInputStream()) {
            in.readAllBytes();
        }
        long bulkWallMs = bulkRes.manifest().wallClockTimeMs();

        String report = String.format(
                """
                ================================================================================
                LIVE EMPIRICAL BENCHMARK REPORT (Cores: %d | Detected Accelerators: %s)
                ================================================================================
                [1] Low-Motion 1080p Video (10s, %d KB):
                    - Legacy v1 (preset=fast, audio re-encode) : %d ms (%d KB)
                    - Pinch v2 Smart BALANCED (motion=%s)      : %d ms (%d KB) -> %.1f%% FASTER
                [2] High-Motion 1080p Video (8s, %d KB):
                    - Legacy v1 (preset=fast, audio re-encode) : %d ms (%d KB)
                    - Pinch v2 Smart BALANCED (CPU)            : %d ms (%d KB) -> %.1f%% FASTER
                    - Pinch v2 Smart TURBO (CPU)               : %d ms (%d KB) -> %.1f%% FASTER
                    - Pinch v2 Smart AUTO-HW (used=%s)         : %d ms (%d KB) -> %.1f%% FASTER
                [3] Audio 30s WAV -> MP3 (%d KB):
                    - Legacy v1 (default LAME)                 : %d ms
                    - Pinch v2 Smart LAME Fast-Path            : %d ms -> %.1f%% FASTER
                [4] 4-File Mixed Batch (2x Low-Motion + 1x High-Motion + 1x WAV Audio):
                    - Legacy v1 Sequential Execution           : %d ms
                    - Pinch v2 Parallel Bulk + ZIP Stream      : %d ms -> %.1f%% FASTER
                ================================================================================
                """,
                capabilities.availableCpuCores(), capabilities.detectedAccelerators(),
                lowMotionBytes.length / 1024,
                legacyLowMs, legacyLowSize / 1024,
                smartLowBalanced.probeInfo().motionComplexity(),
                smartLowBalanced.processingTimeMs(), smartLowBalanced.compressedSizeBytes() / 1024,
                pctFaster(legacyLowMs, smartLowBalanced.processingTimeMs()),
                highMotionBytes.length / 1024,
                legacyHighMs, legacyHighSize / 1024,
                smartHighBalanced.processingTimeMs(), smartHighBalanced.compressedSizeBytes() / 1024,
                pctFaster(legacyHighMs, smartHighBalanced.processingTimeMs()),
                smartHighTurbo.processingTimeMs(), smartHighTurbo.compressedSizeBytes() / 1024,
                pctFaster(legacyHighMs, smartHighTurbo.processingTimeMs()),
                smartHighAutoHw.optimizationPlan().acceleratorUsed(),
                smartHighAutoHw.processingTimeMs(), smartHighAutoHw.compressedSizeBytes() / 1024,
                pctFaster(legacyHighMs, smartHighAutoHw.processingTimeMs()),
                wavBytes.length / 1024,
                legacyAudioMs,
                smartAudio.processingTimeMs(),
                pctFaster(legacyAudioMs, smartAudio.processingTimeMs()),
                legacyBatchSequentialMs,
                bulkWallMs,
                pctFaster(legacyBatchSequentialMs, bulkWallMs)
        );

        System.out.println(report);
        Files.createDirectories(Paths.get("build"));
        Files.writeString(Paths.get("build/benchmark-report.txt"), report);

        assertTrue(bulkWallMs < legacyBatchSequentialMs, "Parallel bulk pipeline should beat sequential legacy execution");
    }

    private void runGenerator(String ffmpeg, String... args) throws Exception {
        var cmd = new java.util.ArrayList<String>();
        cmd.addAll(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-y"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        Assumptions.assumeTrue(p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0);
    }

    private long runLegacyVideo(FFmpegExecutorImpl executor, Path input, Path output) {
        long start = System.nanoTime();
        var res = executor.execute(input, output, List.of(
                "-c:v", "libx264", "-crf", "28", "-preset", "fast",
                "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", "-threads", "0"
        ));
        assertTrue(res.success());
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private void drain(CompressedMediaPayload payload) throws Exception {
        try (InputStream in = payload.resource().getInputStream()) {
            in.readAllBytes();
        }
    }

    private double pctFaster(long baselineMs, long newMs) {
        return ((baselineMs - newMs) * 100.0) / Math.max(1L, baselineMs);
    }
}
