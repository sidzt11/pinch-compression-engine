package com.pinch.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.model.AudioFormat;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BulkCompressionServiceImplTest {

    @TempDir
    Path tempDir;

    private BulkCompressionServiceImpl bulkService;
    private FFprobeAnalyzer ffprobeAnalyzer;
    private FFmpegExecutor ffmpegExecutor;

    @BeforeEach
    void setUp() {
        CompressionProperties properties = new CompressionProperties();
        properties.getStorage().setTempDir(tempDir.toString());
        TempFileManager tempFileManager = new TempFileManager(properties);
        ffprobeAnalyzer = mock(FFprobeAnalyzer.class);
        ffmpegExecutor = mock(FFmpegExecutor.class);
        SmartCompressionOptimizer optimizer = new SmartCompressionOptimizer();
        ResourceExecutionManager resourceManager = new ResourceExecutionManager(
                properties, new BinaryPathResolver(properties));
        ObjectMapper objectMapper = new ObjectMapper();

        VideoCompressionService videoService = new VideoCompressionServiceImpl(
                tempFileManager, ffprobeAnalyzer, ffmpegExecutor, optimizer, resourceManager, properties);
        AudioCompressionService audioService = new AudioCompressionServiceImpl(
                tempFileManager, ffprobeAnalyzer, ffmpegExecutor, optimizer, resourceManager, properties);

        bulkService = new BulkCompressionServiceImpl(
                videoService, audioService, tempFileManager, resourceManager, properties, objectMapper);
    }

    @Test
    void compressBatch_ShouldCompressMixedFilesInParallelAndPackageZipWithManifest() throws Exception {
        MockMultipartFile vid1 = new MockMultipartFile("files", "clip.mp4", "video/mp4", new byte[8_000]);
        MockMultipartFile vidDup = new MockMultipartFile("files", "clip.mp4", "video/mp4", new byte[9_000]);
        MockMultipartFile aud1 = new MockMultipartFile("files", "voice.wav", "audio/wav", new byte[6_000]);

        when(ffprobeAnalyzer.probe(any())).thenReturn(MediaProbeInfo.empty(8_000));
        when(ffmpegExecutor.execute(any(), any(), any())).thenAnswer(invocation -> {
            Path out = invocation.getArgument(1);
            Files.write(out, new byte[2_000]);
            return new FFmpegExecutor.ExecutionOutcome(true, 0, 25L, "");
        });

        BulkCompressionService.BulkZipResult result = bulkService.compressBatch(
                List.of(vid1, vidDup, aud1),
                "28", "128k", AudioFormat.MP3, ComputeProfile.TURBO, HardwareAccelerator.CPU, true, 1920
        );

        assertEquals(3, result.manifest().totalFiles());
        assertEquals(3, result.manifest().succeeded());
        assertEquals(0, result.manifest().failed());
        assertTrue(result.manifest().overallSavedPercentage() > 70.0);

        Set<String> zipEntries = new HashSet<>();
        try (ZipInputStream zis = new ZipInputStream(result.zipResource().getInputStream())) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                zipEntries.add(entry.getName());
            }
        }

        assertTrue(zipEntries.contains("clip_pinched.mp4"));
        assertTrue(zipEntries.contains("clip_pinched_2.mp4")); // Duplicate names safely disambiguated
        assertTrue(zipEntries.contains("voice_pinched.mp3"));
        assertTrue(zipEntries.contains("manifest.json"));
    }
}
