package com.pinch.engine.service;

import com.pinch.engine.model.AudioFormat;
import com.pinch.engine.model.BulkCompressionManifest;
import com.pinch.engine.model.ComputeProfile;
import com.pinch.engine.model.HardwareAccelerator;
import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface BulkCompressionService {

    BulkZipResult compressBatch(
            List<MultipartFile> files,
            String crf,
            String audioBitrate,
            AudioFormat audioFormat,
            ComputeProfile profile,
            HardwareAccelerator accelerator,
            boolean smartOptimize,
            Integer maxWidth
    );

    record BulkZipResult(Resource zipResource, String archiveFilename, BulkCompressionManifest manifest) {
    }
}
