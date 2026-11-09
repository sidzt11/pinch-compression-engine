package com.pinch.engine.service;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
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
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AudioCompressionServiceImplTest {

    @TempDir
    Path tempDir;

    private AudioCompressionServiceImpl audioService;
    private FFprobeAnalyzer ffprobeAnalyzer;
    private FFmpegExecutor ffmpegExecutor;

    @BeforeEach
    void setUp() {
        CompressionProperties properties = new CompressionProperties();
        properties.getStorage().setTempDir(tempDir.toString());
        TempFileManager tempFileManager = new TempFileManager(properties);
        ffprobeAnalyzer = mock(FFprobeAnalyzer.class);
        ffmpegExecutor = mock(FFmpegExecutor.class);
        ResourceExecutionManager resourceManager = new ResourceExecutionManager(
                properties, new BinaryPathResolver(properties));

        audioService = new AudioCompressionServiceImpl(
                tempFileManager,
                ffprobeAnalyzer,
                ffmpegExecutor,
                new SmartCompressionOptimizer(),
                resourceManager,
                properties
        );
    }

    @Test
    void compress_ShouldSupportMultipleFormatsAndCleanUpTempFiles() throws Exception {
        byte[] wavBytes = new byte[12_000];
        MockMultipartFile upload = new MockMultipartFile("file", "podcast.wav", "audio/wav", wavBytes);

        when(ffmpegExecutor.execute(any(), any(), any())).thenAnswer(invocation -> {
            Path out = invocation.getArgument(1);
            Files.write(out, new byte[2_400]);
            return new FFmpegExecutor.ExecutionOutcome(true, 0, 18L, "");
        });

        CompressedMediaPayload payload = audioService.compress(
                upload, "96k", AudioFormat.OPUS, ComputeProfile.BALANCED, true);

        assertEquals("podcast_pinched.opus", payload.outputFilename());
        assertEquals("audio/opus", payload.contentType());
        assertEquals(80.0, payload.savedPercentage());

        Path outPath = payload.resource().getFile().toPath();
        try (InputStream in = payload.resource().getInputStream()) {
            in.readAllBytes();
        }
        assertFalse(Files.exists(outPath));
    }

    @Test
    void compress_ShouldRejectOutOfRangeBitrate() {
        MockMultipartFile upload = new MockMultipartFile("file", "podcast.wav", "audio/wav", new byte[]{1, 2});
        assertThrows(IllegalArgumentException.class, () ->
                audioService.compress(upload, "999k", AudioFormat.MP3, ComputeProfile.BALANCED, true));
    }
}
