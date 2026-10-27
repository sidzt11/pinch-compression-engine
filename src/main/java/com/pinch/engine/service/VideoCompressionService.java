package com.pinch.engine.service;

import com.pinch.engine.model.CompressedMediaPayload;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;

public interface VideoCompressionService {

    CompressedMediaPayload compress(
            MultipartFile file,
            String crf,
            ComputeProfile profile,
            HardwareAccelerator accelerator,
            boolean smartOptimize,
            Integer maxWidth
    );

    CompressedMediaPayload compressStagedFile(
            Path stagedInput,
            String originalFilename,
            int crf,
            ComputeProfile profile,
            HardwareAccelerator accelerator,
            boolean smartOptimize,
            int maxWidth,
            boolean deleteOnStreamClose
    );
}
