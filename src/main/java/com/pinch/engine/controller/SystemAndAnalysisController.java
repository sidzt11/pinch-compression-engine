package com.pinch.engine.controller;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.model.MediaAnalysisResponse;
import com.pinch.engine.model.SystemCapabilities;
import com.pinch.engine.resource.ResourceExecutionManager;
import com.pinch.engine.service.MediaAnalysisService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class SystemAndAnalysisController {

    private final ResourceExecutionManager resourceManager;
    private final MediaAnalysisService mediaAnalysisService;
    private final CompressionProperties properties;

    @GetMapping("/")
    public ResponseEntity<Map<String, Object>> rootStatus() {
        return ResponseEntity.ok(Map.of(
                "service", "Pinch Compression Engine",
                "version", "1.0.0",
                "status", "UP",
                "browserTestUIs", Map.of(
                        "liveTestConsole", "http://localhost:8080/console.html",
                        "swaggerUi", "http://localhost:8080/swagger.html",
                        "openApiYaml", "http://localhost:8080/openapi.yaml"
                ),
                "endpoints", Map.of(
                        "videoCompression", "POST /api/v1/compress/video",
                        "audioCompression", "POST /api/v1/compress/audio",
                        "bulkCompression", "POST /api/v1/compress/bulk",
                        "mediaDryRunAnalyze", "POST /api/v1/analyze",
                        "systemCapabilities", "GET /api/v1/system/resources",
                        "actuatorHealth", "GET /actuator/health"
                )
        ));
    }

    @GetMapping("/api/v1/system/resources")
    public ResponseEntity<SystemCapabilities> getSystemResources() {
        return ResponseEntity.ok(resourceManager.getSystemCapabilities());
    }

    @PostMapping(value = "/api/v1/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<MediaAnalysisResponse> analyzeMedia(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "crf", defaultValue = "28") String crf,
            @RequestParam(value = "bitrate", defaultValue = "128k") String bitrate,
            @RequestParam(value = "profile", required = false) String profile,
            @RequestParam(value = "accelerator", required = false) String accelerator) {

        ComputeProfile resolvedProfile = ComputeProfile.fromStringOrDefault(
                profile, properties.getResources().getDefaultProfile());
        HardwareAccelerator resolvedAccelerator = HardwareAccelerator.fromStringOrDefault(
                accelerator, properties.getResources().getDefaultAccelerator());

        return ResponseEntity.ok(mediaAnalysisService.analyze(
                file, crf, bitrate, resolvedProfile, resolvedAccelerator));
    }
}
