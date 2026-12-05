# Pinch Compression Engine

[![Java 21](https://img.shields.io/badge/Java-21%20LTS-orange.svg)](https://adoptium.net/)
[![Spring Boot 3.5](https://img.shields.io/badge/Spring%20Boot-3.5-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![OpenAPI 3.1](https://img.shields.io/badge/OpenAPI-3.1-blue.svg)](./OPENAPI.yaml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](./LICENSE)

**Pinch Compression Engine** is a standalone, open-source, high-performance media compression REST API built with **Java 21**, **Spring Boot 3.5**, and **FFmpeg**.

Unlike thin CLI wrappers that blindly execute static FFmpeg flags on every upload, Pinch implements a **Zero-Decode Content-Aware Rate-Distortion Optimizer** in Java—inspecting container packet headers in milliseconds to measure spatial pixel density (`BPP`) and temporal motion complexity (`I-frame` vs `P-frame` byte ratios), pruning encoder search space, short-circuiting already-optimal streams, preventing file-size inflation, and scaling seamlessly across constrained CPUs, multi-core servers, and hardware GPUs (`NVENC`, `QSV`, `AMF`, `VideoToolbox`, `VAAPI`).

---

## Key Highlights

- **Content-Aware Algorithmic Optimization (`SmartCompressionOptimizer`)**:
  - **Zero-Decode Motion Analysis**: Samples 1.5s of raw container packet headers via single-pass `ffprobe` (~30ms, zero pixel decoding) to compute $\text{MotionRatio} = \overline{S_{\text{inter}}} / \overline{S_{\text{key}}}$.
  - **Motion-Pruned x264 Search**: Shrinks reference frames, subpixel motion search, and lookahead buffers on low-motion videos (slides, UI captures, talking heads) while calibrating CRF dynamically.
  - **Zero-Loss Stream Copy (`-c copy`)**: Skips audio re-encoding when input audio is already AAC/MP3 $\le$ target bitrate, and fast-remuxes already-compressed low-BPP H.264 videos in ~170ms.
  - **Anti-Inflation VBV Guard**: Enforces a bitrate ceiling below source bitrate plus a post-encode size check so compressed files never balloon larger than the original upload.
- **Multi-Resource Compute & GPU Profiles**:
  - Switch per-request or globally between **`ECO`** (1–2 vCPU free-tier containers), **`BALANCED`** (dynamic core partitioning), and **`TURBO`** (lowest-latency throughput).
  - Supports **`CPU`**, **`AUTO`**, **`NVENC`**, **`QSV`**, **`AMF`**, **`VIDEOTOOLBOX`**, and **`VAAPI`** with **automatic CPU fallback** if GPU initialization fails at runtime.
- **Parallel Bulk Compression Pipeline (`POST /api/v1/compress/bulk`)**:
  - Uses **Java 21 Virtual Threads** gated by a fair concurrency `Semaphore` to process mixed video + audio batches in parallel without CPU cache thrashing, streaming back a zero-recompression `.zip` archive with an embedded `manifest.json` report.
- **Zero Temp-Disk Bloat**:
  - `DeleteOnCloseFileSystemResource` preserves `Content-Length` headers while deleting temporary output files immediately upon HTTP stream completion.
- **100% Drop-In Compatible with Pinch UI** *and* ready as a detached headless API (see [`OPENAPI.yaml`](./OPENAPI.yaml)).

---

## System Architecture

```mermaid
flowchart LR
    subgraph Client ["Client"]
        UI["Pinch UI / REST / Bruno"]
    end

    subgraph Gateway ["API Gateway (Java 21)"]
        CTRL["REST Controllers"]
        VAL["MediaInputValidator"]
        CTRL --> VAL
    end

    subgraph Intelligence ["Zero-Decode Optimizer"]
        PROBE["FFprobeAnalyzer (~30ms)"]
        PLAN["SmartCompressionOptimizer"]
        PROBE --> PLAN
    end

    subgraph Execution ["Execution Plane"]
        RES["ResourceExecutionManager"]
        GPU["GPU (NVENC / QSV / AMF)"]
        CPU["CPU (libx264 / LAME / Opus)"]
        RES --> GPU
        GPU -.->|"Auto Fallback"| CPU
        RES --> CPU
    end

    subgraph Storage ["Zero-Leak I/O"]
        STREAM["DeleteOnClose Stream"]
        ZIP["Bulk ZIP + manifest.json"]
    end

    UI --> CTRL
    VAL --> PROBE
    PLAN --> RES
    GPU --> STREAM
    CPU --> STREAM
    STREAM --> ZIP

    style Intelligence fill:#141b2d,stroke:#38bdf8,stroke-width:2px,color:#f8fafc
    style Execution fill:#1c1917,stroke:#f59e0b,stroke-width:2px,color:#f8fafc
    style Storage fill:#0f2419,stroke:#10b981,stroke-width:2px,color:#f8fafc
```

### Request & Adaptive Optimization Lifecycle

```mermaid
sequenceDiagram
    autonumber
    actor Caller
    participant API as VideoController
    participant Probe as FFprobeAnalyzer
    participant Optimizer as SmartOptimizer
    participant Exec as ResourceManager
    participant FF as FFmpeg

    Caller->>API: POST /api/v1/compress/video (file, crf, profile, accelerator)
    API->>Exec: Acquire fair Semaphore slot
    Exec->>Probe: Single-pass ffprobe (headers + 1.5s packets)
    Probe-->>Optimizer: MediaProbeInfo (BPP, MotionRatio, Codecs)
    Optimizer-->>Exec: OptimizationPlan (Stream-Copy / Pruned x264 / VBV Cap)
    Exec->>FF: Run with dynamic threads (cores / activeJobs)
    alt GPU init fails at runtime
        FF-->>Exec: Non-zero exit
        Exec->>FF: Seamless retry on CPU (libx264)
    end
    FF-->>Exec: Compressed MP4 artifact
    Exec-->>Caller: 200 OK + X-* Telemetry Headers + DeleteOnClose Stream
    Note over Exec,Caller: Temp file deleted immediately on stream close
```

---

## Live Benchmark Results

Measured via [`LiveBenchmarkComparisonTest`](./src/test/java/com/pinch/engine/benchmark/LiveBenchmarkComparisonTest.java) (16-thread host with NVIDIA NVENC) against Legacy static FFmpeg execution (`-c:v libx264 -crf 28 -preset fast -c:a aac -b:a 128k -movflags +faststart -threads 0`):

| Scenario | Static Wrapper Baseline | Pinch Engine | Speedup |
| :--- | :---: | :---: | :---: |
| **Low-Motion 1080p Video (10s)** | `1,445 ms` *(inflated 185→189 KB)* | **`172 ms`** *(185 KB)* | **88.1% Faster** |
| **High-Motion 1080p Video (CPU `BALANCED`)** | `1,846 ms` | **`1,220 – 1,341 ms`** | **27.4% – 33.3% Faster** |
| **High-Motion 1080p Video (CPU `TURBO`)** | `1,846 ms` | **`932 ms`** | **49.5% Faster** |
| **High-Motion 1080p Video (`AUTO` / `NVENC` GPU)** | `1,846 ms` | **`810 ms`** | **56.1% Faster** |
| **Audio 30s PCM WAV → MP3** | `212 ms` | **`146 ms`** | **31.1% Faster** |
| **4-File Mixed Batch (3 Videos + 1 Audio)** | `4,734 ms` *(sequential)* | **`942 ms`** *(parallel ZIP)* | **80.1% Faster** |

---

## Quick Start

### Option 1: Docker Compose (Zero Host Setup)
```bash
docker compose up --build
```
The API will be live at `http://localhost:8080`:
- **Live Browser Test Console**: `http://localhost:8080/console.html`
- **Interactive Swagger UI**: `http://localhost:8080/swagger.html`
- **Raw OpenAPI 3.1 Spec**: `http://localhost:8080/openapi.yaml`

### Option 2: Local Java 21 + FFmpeg
1. Ensure **Java 21** and **FFmpeg** (`ffmpeg` + `ffprobe`) are installed.
2. Start the server:
   ```bash
   # If ffmpeg is on your system PATH:
   ./gradlew bootRun

   # Or point to a custom binary path via environment variable:
   FFMPEG_PATH="/path/to/ffmpeg" ./gradlew bootRun
   ```

---

## API Contract & Usage Examples

Full machine-readable specification: **[`OPENAPI.yaml`](./OPENAPI.yaml)**.

### 1. Inspect Host Compute & GPU Capabilities
```bash
curl http://localhost:8080/api/v1/system/resources
```

### 2. Dry-Run Media Analysis (~40ms, No Encoding)
Inspect stream telemetry, Bits-Per-Pixel (`bitsPerPixel`), Keyframe/Inter-frame `motionRatio`, and the exact `OptimizationPlan` before compressing:
```bash
curl -X POST http://localhost:8080/api/v1/analyze \
  -F "file=@./recording.mp4" \
  -F "profile=BALANCED"
```

### 3. Compress Video (`POST /api/v1/compress/video`)
```bash
curl -i -X POST http://localhost:8080/api/v1/compress/video \
  -F "file=@./input.mov" \
  -F "crf=28" \
  -F "profile=BALANCED" \
  -F "accelerator=AUTO" \
  --output pinched_video.mp4
```
*Optional form fields*: `crf` (`0..51`, default `28`), `profile` (`ECO` | `BALANCED` | `TURBO`), `accelerator` (`AUTO` | `CPU` | `NVENC` | `QSV` | `AMF` | `VIDEOTOOLBOX` | `VAAPI`), `smartOptimize` (`true` | `false`), `maxWidth` (`1920` default, `0` to keep original 4K/8K width).

### 4. Compress Audio (`POST /api/v1/compress/audio`)
```bash
curl -X POST http://localhost:8080/api/v1/compress/audio \
  -F "file=@./podcast.wav" \
  -F "bitrate=128k" \
  -F "format=mp3" \
  --output pinched_audio.mp3
```
*Supported output formats*: `mp3` (default), `aac` (`.m4a`), `opus` (`.opus`).

### 5. Parallel Bulk Compression (`POST /api/v1/compress/bulk`)
Upload mixed video and audio files in one request; receives a streamed `.zip` containing every compressed output plus `manifest.json`:
```bash
curl -X POST http://localhost:8080/api/v1/compress/bulk \
  -F "files=@./lecture_part1.mp4" \
  -F "files=@./lecture_part2.mov" \
  -F "files=@./voiceover.wav" \
  -F "profile=BALANCED" \
  -F "accelerator=AUTO" \
  --output pinch_batch.zip
```

---

## Project Architecture

```text
src/main/java/com/pinch/engine/
├── config/       # Type-safe CompressionProperties & CORS telemetry header exposure
├── controller/   # REST API layer (Video, Audio, Bulk ZIP, System & Dry-Run Analyze)
├── exception/    # Global @RestControllerAdvice contract & custom exceptions
├── model/        # Immutable Java 21 records & resource/accelerator enums
├── optimizer/    # SmartCompressionOptimizer (BPP + MotionRatio rate-distortion engine)
├── resource/     # ResourceExecutionManager (CPU/GPU detection, bounded semaphore, Virtual Threads)
├── scheduler/    # Safety-net orphan temp file sweeper
├── service/      # Core orchestration, GPU->CPU automatic fallback, parallel ZIP muxer
└── util/         # Single-pass FFprobeAnalyzer, FFmpegExecutor, DeleteOnCloseFileSystemResource
```

---

## Configuration (Environment Variables)

| Variable | Default | Description |
| :--- | :--- | :--- |
| `SERVER_PORT` | `8080` | HTTP port (`7860` for Hugging Face Spaces) |
| `FFMPEG_PATH` | `ffmpeg` | Path to `ffmpeg` executable |
| `FFPROBE_PATH` | `ffprobe` | Path to `ffprobe` (auto-detected alongside `FFMPEG_PATH` if omitted) |
| `DEFAULT_COMPUTE_PROFILE` | `BALANCED` | `ECO`, `BALANCED`, or `TURBO` |
| `DEFAULT_ACCELERATOR` | `CPU` | `AUTO`, `CPU`, `NVENC`, `QSV`, `AMF`, `VIDEOTOOLBOX`, `VAAPI` |
| `MAX_CONCURRENT_JOBS` | `0` *(auto)* | Bounded simultaneous FFmpeg worker processes (`0` = auto-tuned from CPU cores) |
| `MAX_BULK_FILES` | `20` | Max files accepted in a single `/api/v1/compress/bulk` call |
| `MAX_FILE_SIZE` | `500MB` | Max individual upload size |
| `MAX_REQUEST_SIZE` | `1GB` | Max total multipart request payload size |
| `CORS_ALLOWED_ORIGINS` | `*` | Comma-separated allowed CORS origins |

---

## Testing & Live Benchmarking

```bash
# Run unit & API contract tests (runs anywhere, even without FFmpeg installed)
./gradlew test

# Include the live empirical FFmpeg benchmark report (writes build/benchmark-report.txt)
./gradlew test -Dffmpeg.path=/path/to/ffmpeg
```

## License

Released under the [MIT License](./LICENSE).
