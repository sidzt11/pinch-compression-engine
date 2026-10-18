package com.pinch.engine.util;

import com.pinch.engine.config.CompressionProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@Component
@RequiredArgsConstructor
public class TempFileManager {

    private static final Pattern SAFE_EXTENSION = Pattern.compile("^\\.[a-zA-Z0-9]{1,8}$");
    private static final Pattern UNSAFE_FILENAME_CHARS = Pattern.compile("[^a-zA-Z0-9._-]");

    private final CompressionProperties properties;

    public Path saveUpload(MultipartFile file) throws IOException {
        String extension = sanitizeExtension(extractExtension(file.getOriginalFilename()));
        Path target = ensureTempDir().resolve("in_" + UUID.randomUUID() + extension);
        log.debug("Staging uploaded file to: {}", target);
        file.transferTo(target);
        return target;
    }

    public Path createOutputPath(String extension) {
        String normalized = extension.startsWith(".") ? extension : "." + extension;
        return ensureTempDir().resolve("out_" + UUID.randomUUID() + sanitizeExtension(normalized));
    }

    public void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            if (Files.deleteIfExists(path)) {
                log.debug("Deleted temporary file: {}", path);
            }
        } catch (IOException ex) {
            log.warn("Could not delete temporary file {}: {}", path, ex.getMessage());
        }
    }

    public Path ensureTempDir() {
        Path dir = Paths.get(properties.getStorage().getTempDir()).toAbsolutePath().normalize();
        try {
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
                log.info("Initialized temporary storage directory: {}", dir);
            }
            return dir;
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to initialize temp directory: " + dir, ex);
        }
    }

    public static String extractExtension(String filename) {
        if (filename == null) {
            return "";
        }
        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex < 0 || dotIndex == filename.length() - 1) {
            return "";
        }
        return filename.substring(dotIndex).toLowerCase(Locale.ROOT);
    }

    public static String buildCompressedFilename(String originalFilename, String targetExtension) {
        String ext = targetExtension.startsWith(".") ? targetExtension : "." + targetExtension;
        if (originalFilename == null || originalFilename.isBlank()) {
            return "compressed_media" + ext;
        }
        String baseName = Paths.get(originalFilename).getFileName().toString();
        int dotIndex = baseName.lastIndexOf('.');
        if (dotIndex > 0) {
            baseName = baseName.substring(0, dotIndex);
        }
        String sanitizedBase = UNSAFE_FILENAME_CHARS.matcher(baseName).replaceAll("_");
        if (sanitizedBase.isBlank()) {
            sanitizedBase = "media";
        }
        return sanitizedBase + "_pinched" + ext;
    }

    private String sanitizeExtension(String ext) {
        if (ext == null || !SAFE_EXTENSION.matcher(ext).matches()) {
            return ".tmp";
        }
        return ext;
    }
}
