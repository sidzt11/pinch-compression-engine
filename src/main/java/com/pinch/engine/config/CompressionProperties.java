package com.pinch.engine.config;

import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "compression")
public class CompressionProperties {

    private Ffmpeg ffmpeg = new Ffmpeg();
    private Storage storage = new Storage();
    private Resources resources = new Resources();
    private Cors cors = new Cors();

    @Data
    public static class Ffmpeg {
        private String path = "ffmpeg";
        private String ffprobePath = "ffprobe";
        private long timeoutSeconds = 300;
    }

    @Data
    public static class Storage {
        private String tempDir = System.getProperty("java.io.tmpdir") + "/pinch-compression-engine";
        private int cleanupMaxAgeMinutes = 15;
    }

    @Data
    public static class Resources {
        private ComputeProfile defaultProfile = ComputeProfile.BALANCED;
        private HardwareAccelerator defaultAccelerator = HardwareAccelerator.CPU;
        private int maxConcurrentJobs = 0;
        private int maxBulkFiles = 20;
    }

    @Data
    public static class Cors {
        private String allowedOrigins = "*";
    }
}
