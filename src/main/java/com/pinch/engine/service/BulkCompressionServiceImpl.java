package com.pinch.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.exception.CompressionException;
import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.BulkCompressionManifest;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.resource.ResourceExecutionManager;
import com.pinch.engine.util.DeleteOnCloseFileSystemResource;
import com.pinch.engine.util.MediaInputValidator;
import com.pinch.engine.util.TempFileManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Parallel batch media compression pipeline.
 *
 * <p>Stages uploaded files on the HTTP thread, dispatches mixed audio &amp; video jobs in parallel
 * across {@link ResourceExecutionManager}'s bounded worker semaphore, and packages all outputs
 * alongside an explainable {@code manifest.json} into a single streamable ZIP archive.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BulkCompressionServiceImpl implements BulkCompressionService {

    private final VideoCompressionService videoService;
    private final AudioCompressionService audioService;
    private final TempFileManager tempFileManager;
    private final ResourceExecutionManager resourceManager;
    private final CompressionProperties properties;
    private final ObjectMapper objectMapper;

    @Override
    public BulkZipResult compressBatch(
            List<MultipartFile> files,
            String crfRaw,
            String bitrateRaw,
            AudioFormat requestedAudioFormat,
            ComputeProfile requestedProfile,
            HardwareAccelerator requestedAccelerator,
            boolean smartOptimize,
            Integer maxWidthRaw) {

        if (files == null || files.isEmpty()) {
            throw new IllegalArgumentException("At least one media file must be uploaded for bulk compression.");
        }
        int maxFiles = Math.max(1, properties.getResources().getMaxBulkFiles());
        if (files.size() > maxFiles) {
            throw new IllegalArgumentException(
                    "Bulk upload exceeds maximum batch size of " + maxFiles + " files. Uploaded: " + files.size());
        }

        int crf = MediaInputValidator.parseAndValidateCrf(crfRaw);
        int bitrateKbps = MediaInputValidator.parseAndValidateBitrateKbps(bitrateRaw);
        int maxWidth = MediaInputValidator.validateMaxWidth(maxWidthRaw);
        AudioFormat audioFormat = requestedAudioFormat != null ? requestedAudioFormat : AudioFormat.MP3;
        ComputeProfile profile = requestedProfile != null
                ? requestedProfile
                : properties.getResources().getDefaultProfile();
        HardwareAccelerator accelerator = requestedAccelerator != null
                ? requestedAccelerator
                : properties.getResources().getDefaultAccelerator();

        long batchStartNanos = System.nanoTime();

        // 1. Stage multipart files eagerly on request thread so servlet cleanup cannot race async workers
        List<StagedBatchItem> stagedItems = new ArrayList<>(files.size());
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) {
                stagedItems.add(new StagedBatchItem(
                        file != null ? file.getOriginalFilename() : "empty",
                        "NONE", null, "Uploaded file was empty"));
                continue;
            }
            boolean isVideo = MediaInputValidator.isVideoFile(file);
            boolean isAudio = !isVideo && MediaInputValidator.isAudioFile(file);
            if (!isVideo && !isAudio) {
                stagedItems.add(new StagedBatchItem(
                        file.getOriginalFilename(), "UNSUPPORTED", null,
                        "Unsupported media type: " + file.getContentType()));
                continue;
            }
            try {
                Path staged = tempFileManager.saveUpload(file);
                stagedItems.add(new StagedBatchItem(
                        file.getOriginalFilename(), isVideo ? "VIDEO" : "AUDIO", staged, null));
            } catch (IOException ex) {
                stagedItems.add(new StagedBatchItem(
                        file.getOriginalFilename(), "IO_ERROR", null, ex.getMessage()));
            }
        }

        // 2. Dispatch all valid items concurrently on virtual threads backed by bounded CPU permits
        List<CompletableFuture<CompletedBatchItem>> futures = stagedItems.stream()
                .map(item -> CompletableFuture.supplyAsync(
                        () -> processItem(item, crf, bitrateKbps, audioFormat, profile, accelerator, smartOptimize, maxWidth),
                        resourceManager.getBulkExecutor()
                ))
                .toList();

        List<CompletedBatchItem> results = futures.stream()
                .map(CompletableFuture::join)
                .toList();

        long wallClockMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - batchStartNanos));

        // 3. Package compressed files + manifest.json into a fast-deflate ZIP archive
        Path zipPath = tempFileManager.createOutputPath(".zip");
        List<BulkCompressionManifest.ItemReport> reports = new ArrayList<>(results.size());
        Set<String> usedEntryNames = new HashSet<>();

        int succeeded = 0;
        int failed = 0;
        long totalOriginal = 0L;
        long totalCompressed = 0L;
        long cumulativeWorkerMs = 0L;

        try (ZipOutputStream zipOut = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(zipPath)))) {
            // Media streams (.mp4/.mp3/.opus) are already entropy-coded; NO_COMPRESSION avoids redundant LZ77 CPU burn
            zipOut.setLevel(Deflater.NO_COMPRESSION);

            for (CompletedBatchItem completed : results) {
                if (completed.payload() != null) {
                    CompressedMediaPayload payload = completed.payload();
                    Path outputFile = payload.resource().getFile().toPath();
                    try {
                        String uniqueEntryName = deduplicateEntryName(payload.outputFilename(), usedEntryNames);
                        zipOut.putNextEntry(new ZipEntry(uniqueEntryName));
                        try (InputStream in = Files.newInputStream(outputFile)) {
                            in.transferTo(zipOut);
                        }
                        zipOut.closeEntry();

                        succeeded++;
                        totalOriginal += payload.originalSizeBytes();
                        totalCompressed += payload.compressedSizeBytes();
                        cumulativeWorkerMs += payload.processingTimeMs();

                        reports.add(new BulkCompressionManifest.ItemReport(
                                completed.originalFilename(),
                                uniqueEntryName,
                                completed.category(),
                                true,
                                payload.originalSizeBytes(),
                                payload.compressedSizeBytes(),
                                payload.savedPercentage(),
                                payload.processingTimeMs(),
                                payload.optimizationPlan().rationale(),
                                null
                        ));
                    } finally {
                        tempFileManager.deleteQuietly(outputFile);
                    }
                } else {
                    failed++;
                    reports.add(new BulkCompressionManifest.ItemReport(
                            completed.originalFilename(),
                            null,
                            completed.category(),
                            false,
                            0L,
                            0L,
                            0.0,
                            0L,
                            null,
                            completed.errorMessage()
                    ));
                }
            }

            if (succeeded == 0) {
                throw new IllegalArgumentException(
                        "All " + failed + " files in bulk request failed validation or compression: "
                                + reports.getFirst().errorMessage());
            }

            double overallSaved = totalOriginal > 0
                    ? Math.round(((totalOriginal - totalCompressed) * 10000.0) / totalOriginal) / 100.0
                    : 0.0;
            double speedupPct = cumulativeWorkerMs > wallClockMs
                    ? Math.round(((cumulativeWorkerMs - wallClockMs) * 10000.0) / cumulativeWorkerMs) / 100.0
                    : 0.0;

            BulkCompressionManifest manifest = new BulkCompressionManifest(
                    results.size(),
                    succeeded,
                    failed,
                    totalOriginal,
                    totalCompressed,
                    overallSaved,
                    wallClockMs,
                    cumulativeWorkerMs,
                    speedupPct,
                    profile,
                    List.copyOf(reports)
            );

            zipOut.putNextEntry(new ZipEntry("manifest.json"));
            byte[] manifestBytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest);
            zipOut.write(manifestBytes);
            zipOut.closeEntry();
            zipOut.finish();

            return new BulkZipResult(
                    new DeleteOnCloseFileSystemResource(zipPath),
                    "pinch_bulk_compressed.zip",
                    manifest
            );

        } catch (IllegalArgumentException ex) {
            tempFileManager.deleteQuietly(zipPath);
            throw ex;
        } catch (IOException ex) {
            tempFileManager.deleteQuietly(zipPath);
            throw new CompressionException("Failed to build bulk ZIP archive: " + ex.getMessage(), ex);
        }
    }

    private CompletedBatchItem processItem(
            StagedBatchItem item,
            int crf,
            int bitrateKbps,
            AudioFormat audioFormat,
            ComputeProfile profile,
            HardwareAccelerator accelerator,
            boolean smartOptimize,
            int maxWidth) {

        if (item.stagedPath() == null) {
            return new CompletedBatchItem(item.originalFilename(), item.category(), null, item.stageError());
        }

        try {
            CompressedMediaPayload payload = "VIDEO".equals(item.category())
                    ? videoService.compressStagedFile(
                            item.stagedPath(), item.originalFilename(),
                            crf, profile, accelerator, smartOptimize, maxWidth, false)
                    : audioService.compressStagedFile(
                            item.stagedPath(), item.originalFilename(),
                            bitrateKbps, audioFormat, profile, smartOptimize, false);

            return new CompletedBatchItem(item.originalFilename(), item.category(), payload, null);
        } catch (Exception ex) {
            log.warn("Bulk item '{}' failed: {}", item.originalFilename(), ex.getMessage());
            return new CompletedBatchItem(item.originalFilename(), item.category(), null, ex.getMessage());
        }
    }

    private String deduplicateEntryName(String candidate, Set<String> used) {
        if (used.add(candidate)) {
            return candidate;
        }
        int dot = candidate.lastIndexOf('.');
        String base = dot > 0 ? candidate.substring(0, dot) : candidate;
        String ext = dot > 0 ? candidate.substring(dot) : "";
        int counter = 2;
        while (true) {
            String next = base + "_" + counter + ext;
            if (used.add(next)) {
                return next;
            }
            counter++;
        }
    }

    private record StagedBatchItem(String originalFilename, String category, Path stagedPath, String stageError) {
    }

    private record CompletedBatchItem(
            String originalFilename,
            String category,
            CompressedMediaPayload payload,
            String errorMessage
    ) {
    }
}
