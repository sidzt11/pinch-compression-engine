# Contributing to Pinch Compression Engine

Thank you for your interest in contributing to **Pinch Compression Engine**!

## Prerequisites

- **JDK 21** (Eclipse Temurin recommended)
- **FFmpeg & FFprobe** (optional for unit tests, required for live media processing & benchmarks)
- **Docker** (optional, for containerized builds)

## Local Setup

1. Clone the repository:
   ```bash
   git clone <your-repo-url>
   cd pinch-compression-engine
   ```

2. Run the test suite:
   ```bash
   ./gradlew test
   ```
   *(If FFmpeg is installed at a custom location, pass `-Dffmpeg.path=/path/to/ffmpeg` to also run the live benchmark test.)*

3. Start the service locally:
   ```bash
   FFMPEG_PATH=/path/to/ffmpeg ./gradlew bootRun
   ```

## Architectural Guidelines

- **Keep dependencies minimal**: Rely on standard JDK 21 features (`record`, `CompletableFuture`, virtual threads, `java.util.zip`) and core Spring Boot starters.
- **Never hardcode host paths**: All paths and limits must flow through `CompressionProperties` with sensible environment variable defaults.
- **Validate every external input**: Any parameter forwarded to `ProcessBuilder` must be strictly validated in `MediaInputValidator` before reaching `FFmpegExecutor`.
- **Clean up temporary files**: Always stream outputs via `DeleteOnCloseFileSystemResource` or explicit `finally` blocks so `/tmp` never leaks disk space.
