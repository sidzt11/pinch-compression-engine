package com.pinch.engine.service;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.exception.CompressionException;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.model.MediaProbeInfo;
import com.pinch.engine.model.OptimizationPlan;
import com.pinch.engine.optimizer.SmartCompressionOptimizer;
import com.pinch.engine.resource.ResourceExecutionManager;
import com.pinch.engine.util.DeleteOnCloseFileSystemResource;
import com.pinch.engine.util.FFmpegExecutor;
import com.pinch.engine.util.FFprobeAnalyzer;
import com.pinch.engine.util.MediaInputValidator;
import com.pinch.engine.util.TempFileManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class VideoCompressionServiceImpl implements VideoCompressionService {

    private final TempFileManager tempFileManager;
    private final FFprobeAnalyzer ffprobeAnalyzer;
    private final FFmpegExecutor ffmpegExecutor;
    private final SmartCompressionOptimizer smartOptimizer;
    private final ResourceExecutionManager resourceManager;
    private final CompressionProperties properties;

    @Override
    public CompressedMediaPayload compress(
            MultipartFile file,
            String crfRaw,
            ComputeProfile requestedProfile,
            HardwareAccelerator requestedAccelerator,
            boolean smartOptimize,
            Integer maxWidthRaw) {

        MediaInputValidator.validateVideoUpload(file);
        int crf = MediaInputValidator.parseAndValidateCrf(crfRaw);
        int maxWidth = MediaInputValidator.validateMaxWidth(maxWidthRaw);
        ComputeProfile profile = requestedProfile != null
                ? requestedProfile
                : properties.getResources().getDefaultProfile();
        HardwareAccelerator accelerator = requestedAccelerator != null
                ? requestedAccelerator
                : properties.getResources().getDefaultAccelerator();

        Path stagedInput;
        try {
            stagedInput = tempFileManager.saveUpload(file);
        } catch (IOException ex) {
            throw new CompressionException("Failed to stage uploaded video file: " + ex.getMessage(), ex);
        }

        return compressStagedFile(
                stagedInput,
                file.getOriginalFilename(),
                crf,
                profile,
                accelerator,
                smartOptimize,
                maxWidth,
                true
        );
    }

    @Override
    public CompressedMediaPayload compressStagedFile(
            Path stagedInput,
            String originalFilename,
            int crf,
            ComputeProfile profile,
            HardwareAccelerator requestedAccelerator,
            boolean smartOptimize,
            int maxWidth,
            boolean deleteOnStreamClose) {

        long startNanos = System.nanoTime();
        Path outputPath = tempFileManager.createOutputPath(".mp4");

        try {
            return resourceManager.executeBounded(() -> {
                long originalSize = Files.size(stagedInput);
                MediaProbeInfo probe = smartOptimize
                        ? ffprobeAnalyzer.probe(stagedInput)
                        : MediaProbeInfo.empty(originalSize);

                HardwareAccelerator effectiveAccelerator = resourceManager.resolveEffectiveAccelerator(requestedAccelerator);

                OptimizationPlan plan = smartOptimizer.buildVideoPlan(
                        probe,
                        crf,
                        profile,
                        effectiveAccelerator,
                        resourceManager.getAvailableCores(),
                        Math.max(1, resourceManager.getActiveJobs()),
                        smartOptimize,
                        maxWidth
                );

                FFmpegExecutor.ExecutionOutcome outcome = ffmpegExecutor.execute(
                        stagedInput, outputPath, plan.ffmpegOptions());

                // Graceful fallback to CPU (libx264) if hardware GPU initialization failed at runtime
                if (!outcome.success() && effectiveAccelerator.isHardwareGpu()) {
                    log.warn("Hardware encoder {} failed ({}); retrying automatically on CPU libx264",
                            effectiveAccelerator, outcome.diagnosticTail());
                    tempFileManager.deleteQuietly(outputPath);

                    plan = smartOptimizer.buildVideoPlan(
                            probe,
                            crf,
                            profile,
                            HardwareAccelerator.CPU,
                            resourceManager.getAvailableCores(),
                            Math.max(1, resourceManager.getActiveJobs()),
                            smartOptimize,
                            maxWidth
                    );
                    outcome = ffmpegExecutor.execute(stagedInput, outputPath, plan.ffmpegOptions());
                }

                if (!outcome.success()) {
                    tempFileManager.deleteQuietly(outputPath);
                    throw new CompressionException("FFmpeg video compression failed: " + outcome.diagnosticTail());
                }

                long compressedSize = Files.exists(outputPath) ? Files.size(outputPath) : originalSize;

                // Post-Encode Anti-Inflation Guard: never return a larger file if input was already MP4
                String inputExt = TempFileManager.extractExtension(originalFilename);
                if (smartOptimize && compressedSize > originalSize && ".mp4".equals(inputExt)) {
                    log.info("Anti-inflation guard triggered ({}B > {}B); preserving smaller original MP4",
                            compressedSize, originalSize);
                    Files.copy(stagedInput, outputPath, StandardCopyOption.REPLACE_EXISTING);
                    compressedSize = originalSize;
                }

                double savedPct = originalSize > 0
                        ? Math.round(((originalSize - compressedSize) * 10000.0) / originalSize) / 100.0
                        : 0.0;

                long totalMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                Resource resource = deleteOnStreamClose
                        ? new DeleteOnCloseFileSystemResource(outputPath)
                        : new FileSystemResource(outputPath);

                return new CompressedMediaPayload(
                        resource,
                        TempFileManager.buildCompressedFilename(originalFilename, ".mp4"),
                        "video/mp4",
                        originalSize,
                        compressedSize,
                        savedPct,
                        totalMs,
                        probe,
                        plan
                );
            });
        } catch (CompressionException ex) {
            tempFileManager.deleteQuietly(outputPath);
            throw ex;
        } catch (Exception ex) {
            tempFileManager.deleteQuietly(outputPath);
            throw new CompressionException("Unexpected error during video compression: " + ex.getMessage(), ex);
        } finally {
            tempFileManager.deleteQuietly(stagedInput);
        }
    }
}
