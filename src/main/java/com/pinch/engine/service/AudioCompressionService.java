package com.pinch.engine.service;

import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;

public interface AudioCompressionService {

    CompressedMediaPayload compress(
            MultipartFile file,
            String bitrate,
            AudioFormat format,
            ComputeProfile profile,
            boolean smartOptimize
    );

    CompressedMediaPayload compressStagedFile(
            Path stagedInput,
            String originalFilename,
            int bitrateKbps,
            AudioFormat format,
            ComputeProfile profile,
            boolean smartOptimize,
            boolean deleteOnStreamClose
    );
}
