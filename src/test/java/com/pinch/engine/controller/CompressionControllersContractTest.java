package com.pinch.engine.controller;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.exception.GlobalExceptionHandler;
import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.BulkCompressionManifest;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.model.MediaProbeInfo;
import com.pinch.engine.model.MotionComplexity;
import com.pinch.engine.model.OptimizationPlan;
import com.pinch.engine.service.AudioCompressionService;
import com.pinch.engine.service.BulkCompressionService;
import com.pinch.engine.service.VideoCompressionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class CompressionControllersContractTest {

    private MockMvc mockMvc;

    @Mock
    private VideoCompressionService videoService;
    @Mock
    private AudioCompressionService audioService;
    @Mock
    private BulkCompressionService bulkService;

    @BeforeEach
    void setUp() {
        CompressionProperties props = new CompressionProperties();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new VideoCompressionController(videoService, props),
                        new AudioCompressionController(audioService, props),
                        new BulkCompressionController(bulkService, props))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void videoEndpoint_ShouldMaintainBackwardCompatibilityAndReturnTelemetryHeaders() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "lecture.mov", "video/quicktime", new byte[]{1, 2, 3});
        MediaProbeInfo probe = new MediaProbeInfo(
                true, "mov", 10.0, 10000L, "h264", 1920, 1080, 30.0,
                5000000L, "aac", 128000L, 48000, 0.08, 0.05, MotionComplexity.LOW);
        OptimizationPlan plan = new OptimizationPlan(
                true, false, true, 28, 30, "libx264", HardwareAccelerator.CPU,
                ComputeProfile.BALANCED, "veryfast", 4, 4100L, 1920, List.of(), "Low motion pruned");

        CompressedMediaPayload payload = new CompressedMediaPayload(
                new ByteArrayResource(new byte[]{9, 9}),
                "lecture_pinched.mp4",
                "video/mp4",
                10000L, 2500L, 75.0, 120L, probe, plan
        );

        when(videoService.compress(any(), eq("28"), eq(ComputeProfile.BALANCED),
                eq(HardwareAccelerator.CPU), eq(true), isNull()))
                .thenReturn(payload);

        mockMvc.perform(multipart("/api/v1/compress/video").file(file).param("crf", "28"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("video/mp4"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"lecture_pinched.mp4\""))
                .andExpect(header().string("X-Saved-Percent", "75.0"))
                .andExpect(header().string("X-Motion-Complexity", "LOW"))
                .andExpect(header().string("X-Audio-Strategy", "STREAM_COPY"));
    }

    @Test
    void audioEndpoint_ShouldReturnBadRequest_WhenInvalidProfileProvided() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "song.wav", "audio/wav", new byte[]{1, 2, 3});

        mockMvc.perform(multipart("/api/v1/compress/audio")
                        .file(file)
                        .param("profile", "QUANTUM_MODE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void bulkEndpoint_ShouldReturnZipStreamAndSpeedupHeaders() throws Exception {
        MockMultipartFile f1 = new MockMultipartFile("files", "a.mp4", "video/mp4", new byte[]{1});
        BulkCompressionManifest manifest = new BulkCompressionManifest(
                1, 1, 0, 1000L, 300L, 70.0, 80L, 140L, 42.86, ComputeProfile.TURBO, List.of());

        when(bulkService.compressBatch(anyList(), eq("28"), eq("128k"),
                eq(AudioFormat.MP3), eq(ComputeProfile.TURBO), eq(HardwareAccelerator.CPU), eq(true), isNull()))
                .thenReturn(new BulkCompressionService.BulkZipResult(
                        new ByteArrayResource(new byte[]{0x50, 0x4B}), "pinch_bulk_compressed.zip", manifest));

        mockMvc.perform(multipart("/api/v1/compress/bulk")
                        .file(f1)
                        .param("profile", "TURBO"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
                .andExpect(header().string("X-Bulk-Parallel-Speedup-Percent", "42.86"));
    }
}
