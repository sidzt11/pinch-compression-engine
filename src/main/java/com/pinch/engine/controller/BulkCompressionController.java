package com.pinch.engine.controller;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.BulkCompressionManifest;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.service.BulkCompressionService;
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

import java.util.List;

@RestController
@RequestMapping("/api/v1/compress/bulk")
@RequiredArgsConstructor
public class BulkCompressionController {

    private final BulkCompressionService bulkCompressionService;
    private final CompressionProperties properties;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Resource> compressBulk(
            @RequestParam("files") List<MultipartFile> files,
            @RequestParam(value = "crf", defaultValue = "28") String crf,
            @RequestParam(value = "bitrate", defaultValue = "128k") String bitrate,
            @RequestParam(value = "audioFormat", defaultValue = "mp3") String audioFormat,
            @RequestParam(value = "profile", required = false) String profile,
            @RequestParam(value = "accelerator", required = false) String accelerator,
            @RequestParam(value = "smartOptimize", defaultValue = "true") boolean smartOptimize,
            @RequestParam(value = "maxWidth", required = false) Integer maxWidth) {

        AudioFormat resolvedAudioFormat = AudioFormat.fromStringOrDefault(audioFormat, AudioFormat.MP3);
        ComputeProfile resolvedProfile = ComputeProfile.fromStringOrDefault(
                profile, properties.getResources().getDefaultProfile());
        HardwareAccelerator resolvedAccelerator = HardwareAccelerator.fromStringOrDefault(
                accelerator, properties.getResources().getDefaultAccelerator());

        BulkCompressionService.BulkZipResult result = bulkCompressionService.compressBatch(
                files, crf, bitrate, resolvedAudioFormat, resolvedProfile,
                resolvedAccelerator, smartOptimize, maxWidth
        );

        BulkCompressionManifest manifest = result.manifest();

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + result.archiveFilename() + "\"")
                .header("X-Original-Size-Bytes", String.valueOf(manifest.totalOriginalBytes()))
                .header("X-Compressed-Size-Bytes", String.valueOf(manifest.totalCompressedBytes()))
                .header("X-Saved-Percent", String.valueOf(manifest.overallSavedPercentage()))
                .header("X-Bulk-Wall-Time-Ms", String.valueOf(manifest.wallClockTimeMs()))
                .header("X-Bulk-Parallel-Speedup-Percent", String.valueOf(manifest.parallelSpeedupPercentage()))
                .header("X-Compute-Profile", manifest.computeProfile().name())
                .body(result.zipResource());
    }
}
