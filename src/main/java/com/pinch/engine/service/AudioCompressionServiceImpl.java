package com.pinch.engine.service;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.exception.CompressionException;
import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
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
public class AudioCompressionServiceImpl implements AudioCompressionService {

    private final TempFileManager tempFileManager;
    private final FFprobeAnalyzer ffprobeAnalyzer;
    private final FFmpegExecutor ffmpegExecutor;
    private final SmartCompressionOptimizer smartOptimizer;
    private final ResourceExecutionManager resourceManager;
    private final CompressionProperties properties;

    @Override
    public CompressedMediaPayload compress(
            MultipartFile file,
            String bitrateRaw,
            AudioFormat requestedFormat,
            ComputeProfile requestedProfile,
            boolean smartOptimize) {

        MediaInputValidator.validateAudioUpload(file);
        int bitrateKbps = MediaInputValidator.parseAndValidateBitrateKbps(bitrateRaw);
        AudioFormat format = requestedFormat != null ? requestedFormat : AudioFormat.MP3;
        ComputeProfile profile = requestedProfile != null
                ? requestedProfile
                : properties.getResources().getDefaultProfile();

        Path stagedInput;
        try {
            stagedInput = tempFileManager.saveUpload(file);
        } catch (IOException ex) {
            throw new CompressionException("Failed to stage uploaded audio file: " + ex.getMessage(), ex);
        }

        return compressStagedFile(
                stagedInput,
                file.getOriginalFilename(),
                bitrateKbps,
                format,
                profile,
                smartOptimize,
                true
        );
    }

    @Override
    public CompressedMediaPayload compressStagedFile(
            Path stagedInput,
            String originalFilename,
            int bitrateKbps,
            AudioFormat format,
            ComputeProfile profile,
            boolean smartOptimize,
            boolean deleteOnStreamClose) {

        long startNanos = System.nanoTime();
        Path outputPath = tempFileManager.createOutputPath(format.getExtension());

        try {
            return resourceManager.executeBounded(() -> {
                long originalSize = Files.size(stagedInput);
                String inputExt = TempFileManager.extractExtension(originalFilename);
                boolean isUncompressedPcm = ".wav".equals(inputExt) || ".flac".equals(inputExt);

                // Skip external ffprobe spawn for uncompressed PCM (.wav/.flac), saving ~150ms process overhead
                MediaProbeInfo probe = (smartOptimize && !isUncompressedPcm)
                        ? ffprobeAnalyzer.probe(stagedInput)
                        : MediaProbeInfo.empty(originalSize);

                OptimizationPlan plan = smartOptimizer.buildAudioPlan(
                        probe,
                        bitrateKbps,
                        format,
                        profile,
                        resourceManager.getAvailableCores(),
                        Math.max(1, resourceManager.getActiveJobs()),
                        smartOptimize
                );

                FFmpegExecutor.ExecutionOutcome outcome = ffmpegExecutor.execute(
                        stagedInput, outputPath, plan.ffmpegOptions());

                if (!outcome.success()) {
                    tempFileManager.deleteQuietly(outputPath);
                    throw new CompressionException("FFmpeg audio compression failed: " + outcome.diagnosticTail());
                }

                long compressedSize = Files.exists(outputPath) ? Files.size(outputPath) : originalSize;

                // Post-Encode Anti-Inflation Guard for matching container extension
                if (smartOptimize && compressedSize > originalSize && format.getExtension().equals(inputExt)) {
                    log.info("Audio anti-inflation guard triggered ({}B > {}B); preserving smaller source",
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
                        TempFileManager.buildCompressedFilename(originalFilename, format.getExtension()),
                        format.getContentType(),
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
            throw new CompressionException("Unexpected error during audio compression: " + ex.getMessage(), ex);
        } finally {
            tempFileManager.deleteQuietly(stagedInput);
        }
    }
}
