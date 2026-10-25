package com.pinch.engine.resource;

import com.pinch.engine.config.CompressionProperties;
import com.pinch.engine.exception.ResourceBusyException;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import com.pinch.engine.model.SystemCapabilities;
import com.pinch.engine.util.BinaryPathResolver;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Manages host compute resource detection (CPU cores, JVM heap, GPU encoders),
 * enforces bounded concurrency so simultaneous FFmpeg jobs never thrash the CPU,
 * and provides a virtual-thread-backed bulk task executor.
 */
@Slf4j
@Component
public class ResourceExecutionManager {

    private static final long PERMIT_ACQUIRE_TIMEOUT_SECONDS = 180;

    private final CompressionProperties properties;
    private final BinaryPathResolver binaryResolver;
    private final int availableCores;
    private final int maxConcurrentJobs;
    private final Semaphore jobSemaphore;
    private final ExecutorService bulkExecutor;
    private final AtomicReference<CachedCapabilities> cachedCapabilities = new AtomicReference<>();

    public ResourceExecutionManager(CompressionProperties properties, BinaryPathResolver binaryResolver) {
        this.properties = properties;
        this.binaryResolver = binaryResolver;
        this.availableCores = Math.max(1, Runtime.getRuntime().availableProcessors());

        int configuredMax = properties.getResources().getMaxConcurrentJobs();
        // Default: 2-3 bounded worker slots prevent SMT/cache thrashing during multi-file video encodes
        this.maxConcurrentJobs = configuredMax > 0
                ? configuredMax
                : Math.max(2, Math.min(4, availableCores / 4));

        this.jobSemaphore = new Semaphore(this.maxConcurrentJobs, true);
        this.bulkExecutor = Executors.newVirtualThreadPerTaskExecutor();
        log.info("Initialized ResourceExecutionManager: detectedCores={}, maxConcurrentFFmpegJobs={}",
                availableCores, maxConcurrentJobs);
    }

    /**
     * Runs a heavy FFmpeg task inside a fair concurrency slot so concurrent API calls
     * or bulk items queue cleanly instead of causing OS thread thrashing.
     */
    public <T> T executeBounded(Callable<T> task) {
        boolean acquired = false;
        try {
            acquired = jobSemaphore.tryAcquire(PERMIT_ACQUIRE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!acquired) {
                throw new ResourceBusyException(
                        "Server compute slots are saturated. Please retry shortly or use smaller batches.");
            }
            return task.call();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ResourceBusyException("Interrupted while waiting for an available compute slot.");
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        } finally {
            if (acquired) {
                jobSemaphore.release();
            }
        }
    }

    public ExecutorService getBulkExecutor() {
        return bulkExecutor;
    }

    public int getAvailableCores() {
        return availableCores;
    }

    public int getMaxConcurrentJobs() {
        return maxConcurrentJobs;
    }

    public int getActiveJobs() {
        return maxConcurrentJobs - jobSemaphore.availablePermits();
    }

    /**
     * Resolves which hardware accelerator can actually execute on this host.
     * If AUTO is requested, picks the best detected GPU encoder or CPU.
     * If a specific GPU is requested but not compiled into FFmpeg, falls back to CPU safely.
     */
    public HardwareAccelerator resolveEffectiveAccelerator(HardwareAccelerator requested) {
        HardwareAccelerator target = requested != null
                ? requested
                : properties.getResources().getDefaultAccelerator();

        if (target == HardwareAccelerator.CPU) {
            return HardwareAccelerator.CPU;
        }

        List<HardwareAccelerator> detected = getDetectedAccelerators();
        if (target == HardwareAccelerator.AUTO) {
            for (HardwareAccelerator candidate : List.of(
                    HardwareAccelerator.NVENC,
                    HardwareAccelerator.VIDEOTOOLBOX,
                    HardwareAccelerator.QSV,
                    HardwareAccelerator.AMF,
                    HardwareAccelerator.VAAPI)) {
                if (detected.contains(candidate)) {
                    return candidate;
                }
            }
            return HardwareAccelerator.CPU;
        }

        if (detected.contains(target)) {
            return target;
        }

        log.warn("Requested accelerator {} is not available on this host; falling back to CPU (libx264)", target);
        return HardwareAccelerator.CPU;
    }

    public List<HardwareAccelerator> getDetectedAccelerators() {
        return getOrDetectCapabilities().accelerators();
    }

    public SystemCapabilities getSystemCapabilities() {
        CachedCapabilities caps = getOrDetectCapabilities();
        Map<String, String> profiles = new LinkedHashMap<>();
        for (ComputeProfile profile : ComputeProfile.values()) {
            profiles.put(profile.name(), profile.getDescription());
        }

        long maxMemoryMb = Runtime.getRuntime().maxMemory() / (1024 * 1024);
        return new SystemCapabilities(
                "pinch-compression-engine",
                "1.0.0",
                availableCores,
                maxMemoryMb,
                caps.ffmpegAvailable(),
                caps.ffprobeAvailable(),
                caps.accelerators(),
                properties.getResources().getDefaultAccelerator(),
                properties.getResources().getDefaultProfile(),
                maxConcurrentJobs,
                getActiveJobs(),
                profiles
        );
    }

    private CachedCapabilities getOrDetectCapabilities() {
        CachedCapabilities existing = cachedCapabilities.get();
        if (existing != null) {
            return existing;
        }

        List<HardwareAccelerator> accelerators = new ArrayList<>();
        accelerators.add(HardwareAccelerator.CPU);

        boolean ffmpegOk = false;
        String encodersOutput = runVersionOrEncoders(List.of(binaryResolver.resolveFfmpegPath(), "-hide_banner", "-encoders"));
        if (encodersOutput != null) {
            ffmpegOk = true;
            for (HardwareAccelerator candidate : HardwareAccelerator.values()) {
                if (candidate.isHardwareGpu() && encodersOutput.contains(candidate.getFfmpegEncoder())) {
                    accelerators.add(candidate);
                }
            }
        }

        boolean ffprobeOk = runVersionOrEncoders(List.of(binaryResolver.resolveFfprobePath(), "-version")) != null;

        CachedCapabilities detected = new CachedCapabilities(
                ffmpegOk,
                ffprobeOk,
                Collections.unmodifiableList(accelerators)
        );
        cachedCapabilities.compareAndSet(null, detected);
        return cachedCapabilities.get();
    }

    private String runVersionOrEncoders(List<String> cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            byte[] bytes = p.getInputStream().readAllBytes();
            if (p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0) {
                return new String(bytes, StandardCharsets.UTF_8);
            }
            p.destroyForcibly();
        } catch (Exception ignored) {
            // Binary not installed or unreachable
        }
        return null;
    }

    @PreDestroy
    public void shutdown() {
        bulkExecutor.shutdown();
    }

    private record CachedCapabilities(
            boolean ffmpegAvailable,
            boolean ffprobeAvailable,
            List<HardwareAccelerator> accelerators
    ) {
    }
}
