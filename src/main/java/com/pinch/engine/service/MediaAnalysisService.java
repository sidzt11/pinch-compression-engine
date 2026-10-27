package com.pinch.engine.service;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.exception.CompressionException;
import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.model.MediaAnalysisResponse;
import com.pinch.engine.model.MediaProbeInfo;
import com.pinch.engine.model.OptimizationPlan;
import com.pinch.engine.optimizer.SmartCompressionOptimizer;
import com.pinch.engine.resource.ResourceExecutionManager;
import com.pinch.engine.util.FFprobeAnalyzer;
import com.pinch.engine.util.MediaInputValidator;
import com.pinch.engine.util.TempFileManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Dry-run inspection service that probes an uploaded media file (~40ms) and returns
 * its spatial/temporal complexity metrics plus the exact optimization plan the engine
 * will execute—without running a full encode.
 */
@Service
@RequiredArgsConstructor
public class MediaAnalysisService {

    private final TempFileManager tempFileManager;
    private final FFprobeAnalyzer ffprobeAnalyzer;
    private final SmartCompressionOptimizer smartOptimizer;
    private final ResourceExecutionManager resourceManager;
    private final CompressionProperties properties;

    public MediaAnalysisResponse analyze(
            MultipartFile file,
            String crfRaw,
            String bitrateRaw,
            ComputeProfile requestedProfile,
            HardwareAccelerator requestedAccelerator) {

        MediaInputValidator.ensureNonEmpty(file);
        boolean isVideo = MediaInputValidator.isVideoFile(file);
        boolean isAudio = !isVideo && MediaInputValidator.isAudioFile(file);
        if (!isVideo && !isAudio) {
            throw new IllegalArgumentException(
                    "Unsupported file type for media analysis. Upload a valid audio or video file.");
        }

        ComputeProfile profile = requestedProfile != null
                ? requestedProfile
                : properties.getResources().getDefaultProfile();
        HardwareAccelerator accelerator = resourceManager.resolveEffectiveAccelerator(requestedAccelerator);

        Path staged = null;
        try {
            staged = tempFileManager.saveUpload(file);
            MediaProbeInfo probe = ffprobeAnalyzer.probe(staged);

            OptimizationPlan plan = isVideo
                    ? smartOptimizer.buildVideoPlan(
                            probe,
                            MediaInputValidator.parseAndValidateCrf(crfRaw),
                            profile,
                            accelerator,
                            resourceManager.getAvailableCores(),
                            resourceManager.getMaxConcurrentJobs(),
                            true,
                            1920)
                    : smartOptimizer.buildAudioPlan(
                            probe,
                            MediaInputValidator.parseAndValidateBitrateKbps(bitrateRaw),
                            AudioFormat.MP3,
                            profile,
                            resourceManager.getAvailableCores(),
                            resourceManager.getMaxConcurrentJobs(),
                            true);

            return new MediaAnalysisResponse(
                    file.getOriginalFilename(),
                    isVideo ? "VIDEO" : "AUDIO",
                    probe,
                    plan
            );
        } catch (IOException ex) {
            throw new CompressionException("Failed to stage file for analysis: " + ex.getMessage(), ex);
        } finally {
            tempFileManager.deleteQuietly(staged);
        }
    }
}
