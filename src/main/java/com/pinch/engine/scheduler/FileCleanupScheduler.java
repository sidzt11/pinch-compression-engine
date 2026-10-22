package com.pinch.engine.scheduler;

import com.pinch.engine.config.CompressionProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.TimeUnit;

/**
 * Safety-net background sweeper that removes any orphaned temporary files
 * older than the configured TTL (default: 15 minutes).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FileCleanupScheduler {

    private final CompressionProperties properties;

    @Scheduled(fixedRate = 10, timeUnit = TimeUnit.MINUTES)
    public void sweepOrphanedTempFiles() {
        Path tempDir = Paths.get(properties.getStorage().getTempDir());
        if (!Files.exists(tempDir)) {
            return;
        }

        int maxAgeMinutes = Math.max(1, properties.getStorage().getCleanupMaxAgeMinutes());
        Instant cutoff = Instant.now().minus(maxAgeMinutes, ChronoUnit.MINUTES);

        try (var paths = Files.list(tempDir)) {
            paths.filter(Files::isRegularFile)
                    .filter(path -> isOlderThan(path, cutoff))
                    .forEach(path -> {
                        try {
                            if (Files.deleteIfExists(path)) {
                                log.info("Swept orphaned temporary file: {}", path.getFileName());
                            }
                        } catch (IOException ex) {
                            log.debug("Skipping locked temporary file {}: {}", path.getFileName(), ex.getMessage());
                        }
                    });
        } catch (IOException ex) {
            log.warn("Error scanning temporary directory {} during cleanup", tempDir, ex);
        }
    }

    private boolean isOlderThan(Path path, Instant cutoff) {
        try {
            return Files.getLastModifiedTime(path).toInstant().isBefore(cutoff);
        } catch (IOException ex) {
            return false;
        }
    }
}
