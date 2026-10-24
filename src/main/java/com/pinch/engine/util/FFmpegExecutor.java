package com.pinch.engine.util;

import java.nio.file.Path;
import java.util.List;

public interface FFmpegExecutor {

    /**
     * Executes FFmpeg to transform {@code inputPath} into {@code outputPath} using the supplied flags.
     */
    ExecutionOutcome execute(Path inputPath, Path outputPath, List<String> options);

    record ExecutionOutcome(boolean success, int exitCode, long elapsedMs, String diagnosticTail) {
    }
}
