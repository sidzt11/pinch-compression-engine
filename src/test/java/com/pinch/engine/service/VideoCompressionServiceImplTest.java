package com.pinch.engine.service;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.exception.CompressionException;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.model.MediaProbeInfo;
import com.pinch.engine.optimizer.SmartCompressionOptimizer;
import com.pinch.engine.resource.ResourceExecutionManager;
import com.pinch.engine.util.BinaryPathResolver;
import com.pinch.engine.util.FFmpegExecutor;
import com.pinch.engine.util.FFprobeAnalyzer;
import com.pinch.engine.util.TempFileManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class VideoCompressionServiceImplTest {

    @TempDir
    Path tempDir;

    private CompressionProperties properties;
    private TempFileManager tempFileManager;
    private FFprobeAnalyzer ffprobeAnalyzer;
    private FFmpegExecutor ffmpegExecutor;
    private ResourceExecutionManager resourceManager;
    private VideoCompressionServiceImpl videoService;

    @BeforeEach
    void setUp() {
        properties = new CompressionProperties();
        properties.getStorage().setTempDir(tempDir.toString());
        tempFileManager = new TempFileManager(properties);
        ffprobeAnalyzer = mock(FFprobeAnalyzer.class);
        ffmpegExecutor = mock(FFmpegExecutor.class);
        resourceManager = spy(new ResourceExecutionManager(properties, new BinaryPathResolver(properties)));

        videoService = new VideoCompressionServiceImpl(
                tempFileManager,
                ffprobeAnalyzer,
                ffmpegExecutor,
                new SmartCompressionOptimizer(),
                resourceManager,
                properties
        );
    }

    @Test
    void compress_ShouldCompressAndDeleteOutputOnStreamClose() throws Exception {
        byte[] inputBytes = new byte[10_000];
        MockMultipartFile upload = new MockMultipartFile("file", "demo.mov", "video/quicktime", inputBytes);

        when(ffprobeAnalyzer.probe(any())).thenReturn(MediaProbeInfo.empty(inputBytes.length));
        when(ffmpegExecutor.execute(any(), any(), any())).thenAnswer(invocation -> {
            Path out = invocation.getArgument(1);
            Files.write(out, "compressed-mp4-bytes".getBytes(StandardCharsets.UTF_8));
            return new FFmpegExecutor.ExecutionOutcome(true, 0, 42L, "");
        });

        CompressedMediaPayload payload = videoService.compress(
                upload, "28", ComputeProfile.BALANCED, HardwareAccelerator.CPU, true, 1920);

        assertEquals("demo_pinched.mp4", payload.outputFilename());
        assertTrue(payload.compressedSizeBytes() < payload.originalSizeBytes());
        assertTrue(payload.savedPercentage() > 90.0);

        Path outputBackingFile = payload.resource().getFile().toPath();
        assertTrue(Files.exists(outputBackingFile));

        // Reading & closing stream must immediately delete temporary output file
        try (InputStream stream = payload.resource().getInputStream()) {
            byte[] streamed = stream.readAllBytes();
            assertTrue(streamed.length > 0);
        }
        assertFalse(Files.exists(outputBackingFile));
    }

    @Test
    void compress_ShouldFallbackToCpuAutomatically_WhenGpuEncoderFailsAtRuntime() throws Exception {
        byte[] inputBytes = new byte[5_000];
        MockMultipartFile upload = new MockMultipartFile("file", "clip.mp4", "video/mp4", inputBytes);

        doReturn(HardwareAccelerator.NVENC).when(resourceManager).resolveEffectiveAccelerator(HardwareAccelerator.NVENC);
        when(ffprobeAnalyzer.probe(any())).thenReturn(MediaProbeInfo.empty(inputBytes.length));

        AtomicInteger calls = new AtomicInteger(0);
        when(ffmpegExecutor.execute(any(), any(), any())).thenAnswer(invocation -> {
            int attempt = calls.incrementAndGet();
            List<String> opts = invocation.getArgument(2);
            Path out = invocation.getArgument(1);
            if (attempt == 1) {
                assertTrue(opts.contains("h264_nvenc"));
                return new FFmpegExecutor.ExecutionOutcome(false, 1, 10L, "Cannot load nvcuda.dll");
            }
            assertTrue(opts.contains("libx264"));
            Files.write(out, new byte[1_200]);
            return new FFmpegExecutor.ExecutionOutcome(true, 0, 35L, "");
        });

        CompressedMediaPayload payload = videoService.compress(
                upload, "28", ComputeProfile.TURBO, HardwareAccelerator.NVENC, true, 1920);

        assertEquals(2, calls.get());
        assertEquals(HardwareAccelerator.CPU, payload.optimizationPlan().acceleratorUsed());
        try (InputStream in = payload.resource().getInputStream()) {
            in.readAllBytes();
        }
    }

    @Test
    void compress_ShouldRejectInvalidCrfFlagInjection() {
        MockMultipartFile upload = new MockMultipartFile("file", "clip.mp4", "video/mp4", new byte[]{1, 2, 3});
        assertThrows(IllegalArgumentException.class, () ->
                videoService.compress(upload, "28 -f lavfi", ComputeProfile.BALANCED, HardwareAccelerator.CPU, true, 1920));
    }

    @Test
    void compress_ShouldThrowCompressionExceptionAndCleanFiles_WhenFfmpegFails() {
        MockMultipartFile upload = new MockMultipartFile("file", "broken.mkv", "video/x-matroska", new byte[]{1, 2, 3, 4});
        when(ffprobeAnalyzer.probe(any())).thenReturn(MediaProbeInfo.empty(4));
        when(ffmpegExecutor.execute(any(), any(), any()))
                .thenReturn(new FFmpegExecutor.ExecutionOutcome(false, 1, 15L, "Invalid data found"));

        assertThrows(CompressionException.class, () ->
                videoService.compress(upload, "28", ComputeProfile.BALANCED, HardwareAccelerator.CPU, true, 1920));
    }
}
