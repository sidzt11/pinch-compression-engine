package com.pinch.engine.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A FileSystemResource that preserves Content-Length discovery prior to streaming,
 * and automatically deletes the backing temporary file immediately after the HTTP
 * response stream closes. Prevents /tmp disk exhaustion under heavy load.
 */
@Slf4j
public class DeleteOnCloseFileSystemResource extends FileSystemResource {

    private final Path filePath;
    private final AtomicBoolean deleted = new AtomicBoolean(false);

    public DeleteOnCloseFileSystemResource(Path filePath) {
        super(filePath);
        this.filePath = filePath;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return new FilterInputStream(super.getInputStream()) {
            @Override
            public void close() throws IOException {
                try {
                    super.close();
                } finally {
                    deleteBackingFile();
                }
            }
        };
    }

    private void deleteBackingFile() {
        if (deleted.compareAndSet(false, true)) {
            try {
                if (Files.deleteIfExists(filePath)) {
                    log.debug("Cleaned up streamed output file immediately: {}", filePath);
                }
            } catch (IOException ex) {
                log.warn("Deferred cleanup to scheduler for temporary file: {}", filePath);
            }
        }
    }
}
