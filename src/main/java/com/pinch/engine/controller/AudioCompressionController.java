package com.pinch.engine.controller;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.service.AudioCompressionService;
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
@RequestMapping("/api/v1/compress/audio")
@RequiredArgsConstructor
public class AudioCompressionController {

    private final AudioCompressionService audioCompressionService;
    private final CompressionProperties properties;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Resource> compressAudio(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "bitrate", defaultValue = "128k") String bitrate,
            @RequestParam(value = "format", defaultValue = "mp3") String format,
            @RequestParam(value = "profile", required = false) String profile,
            @RequestParam(value = "smartOptimize", defaultValue = "true") boolean smartOptimize) {

        AudioFormat resolvedFormat = AudioFormat.fromStringOrDefault(format, AudioFormat.MP3);
        ComputeProfile resolvedProfile = ComputeProfile.fromStringOrDefault(
                profile, properties.getResources().getDefaultProfile());

        CompressedMediaPayload result = audioCompressionService.compress(
                file, bitrate, resolvedFormat, resolvedProfile, smartOptimize);

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(result.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + result.outputFilename() + "\"")
                .header("X-Original-Size-Bytes", String.valueOf(result.originalSizeBytes()))
                .header("X-Compressed-Size-Bytes", String.valueOf(result.compressedSizeBytes()))
                .header("X-Saved-Percent", String.valueOf(result.savedPercentage()))
                .header("X-Processing-Time-Ms", String.valueOf(result.processingTimeMs()))
                .header("X-Compute-Profile", result.optimizationPlan().computeProfile().name())
                .header("X-Effective-Quality", result.optimizationPlan().effectiveQualityParam() + "k")
                .header("X-Audio-Strategy", result.optimizationPlan().audioStreamCopy() ? "STREAM_COPY" : "TRANSCODE")
                .body(result.resource());
    }
}
