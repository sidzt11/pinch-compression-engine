package com.pinch.engine.controller;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.service.VideoCompressionService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/compress/video")
@RequiredArgsConstructor
public class VideoCompressionController {

    private final VideoCompressionService videoCompressionService;
    private final CompressionProperties properties;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Resource> compressVideo(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "crf", defaultValue = "28") String crf,
            @RequestParam(value = "profile", required = false) String profile,
            @RequestParam(value = "accelerator", required = false) String accelerator,
            @RequestParam(value = "smartOptimize", defaultValue = "true") boolean smartOptimize,
            @RequestParam(value = "maxWidth", required = false) Integer maxWidth) {

        ComputeProfile resolvedProfile = ComputeProfile.fromStringOrDefault(
                profile, properties.getResources().getDefaultProfile());
        HardwareAccelerator resolvedAccelerator = HardwareAccelerator.fromStringOrDefault(
                accelerator, properties.getResources().getDefaultAccelerator());

        CompressedMediaPayload result = videoCompressionService.compress(
                file, crf, resolvedProfile, resolvedAccelerator, smartOptimize, maxWidth);

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(result.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + result.outputFilename() + "\"")
                .header("X-Original-Size-Bytes", String.valueOf(result.originalSizeBytes()))
                .header("X-Compressed-Size-Bytes", String.valueOf(result.compressedSizeBytes()))
                .header("X-Saved-Percent", String.valueOf(result.savedPercentage()))
                .header("X-Processing-Time-Ms", String.valueOf(result.processingTimeMs()))
                .header("X-Compute-Profile", result.optimizationPlan().computeProfile().name())
                .header("X-Accelerator", result.optimizationPlan().acceleratorUsed().name())
                .header("X-Motion-Complexity", result.probeInfo().motionComplexity().name())
                .header("X-Effective-Quality", String.valueOf(result.optimizationPlan().effectiveQualityParam()))
                .header("X-Video-Strategy", result.optimizationPlan().videoStreamCopy() ? "STREAM_COPY" : "TRANSCODE")
                .header("X-Audio-Strategy", result.optimizationPlan().audioStreamCopy() ? "STREAM_COPY" : "TRANSCODE")
                .body(result.resource());
    }
}
