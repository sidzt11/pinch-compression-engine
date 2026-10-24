package com.pinch.engine.util;

import com.pinch.engine.config.CompressionProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class FFmpegExecutorImpl implements FFmpegExecutor {

    private static final int DIAGNOSTIC_RING_BUFFER_LINES = 15;

    private final BinaryPathResolver binaryResolver;
    private final CompressionProperties properties;

    @Override
    public ExecutionOutcome execute(Path inputPath, Path outputPath, List<String> options) {
        long startNanos = System.nanoTime();

        List<String> command = new ArrayList<>(options.size() + 8);
        command.add(binaryResolver.resolveFfmpegPath());
        command.add("-hide_banner");
        command.add("-loglevel");
        command.add("warning");
        command.add("-y");
        command.add("-i");
        command.add(inputPath.toAbsolutePath().toString());
        if (options != null && !options.isEmpty()) {
            command.addAll(options);
        }
        command.add(outputPath.toAbsolutePath().toString());

        log.info("Executing FFmpeg: {}", String.join(" ", command));

        ProcessBuilder processBuilder = new ProcessBuilder(command);
        processBuilder.redirectErrorStream(true);

        Deque<String> tailLines = new ArrayDeque<>(DIAGNOSTIC_RING_BUFFER_LINES);

        try {
            Process process = processBuilder.start();

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (tailLines.size() >= DIAGNOSTIC_RING_BUFFER_LINES) {
                        tailLines.pollFirst();
                    }
                    tailLines.addLast(line);
                    log.debug("[FFmpeg] {}", line);
                }
            }

            long timeoutSec = Math.max(10L, properties.getFfmpeg().getTimeoutSeconds());
            boolean finished = process.waitFor(timeoutSec, TimeUnit.SECONDS);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

            if (!finished) {
                process.destroyForcibly();
                log.error("FFmpeg timed out after {}s", timeoutSec);
                return new ExecutionOutcome(false, -1, elapsedMs, "Timed out after " + timeoutSec + "s");
            }

            int exitCode = process.exitValue();
            String diagnostic = String.join(" | ", tailLines);
            if (exitCode != 0) {
                log.error("FFmpeg exited with code {}: {}", exitCode, diagnostic);
                return new ExecutionOutcome(false, exitCode, elapsedMs, diagnostic);
            }

            log.info("FFmpeg finished in {} ms", elapsedMs);
            return new ExecutionOutcome(true, 0, elapsedMs, diagnostic);

        } catch (IOException | InterruptedException ex) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.error("FFmpeg process execution failed: {}", ex.getMessage());
            return new ExecutionOutcome(false, -2, elapsedMs, ex.getMessage());
        }
    }
}
