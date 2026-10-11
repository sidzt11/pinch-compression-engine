package com.pinch.engine.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

@Configuration
@RequiredArgsConstructor
public class WebCorsConfig implements WebMvcConfigurer {

    private final CompressionProperties properties;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = Arrays.stream(properties.getCors().getAllowedOrigins().split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);

        registry.addMapping("/**")
                .allowedOriginPatterns(origins.length == 0 ? new String[]{"*"} : origins)
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders(
                        "Content-Disposition",
                        "Content-Length",
                        "X-Original-Size-Bytes",
                        "X-Compressed-Size-Bytes",
                        "X-Saved-Percent",
                        "X-Processing-Time-Ms",
                        "X-Compute-Profile",
                        "X-Accelerator",
                        "X-Motion-Complexity",
                        "X-Effective-Quality",
                        "X-Audio-Strategy",
                        "X-Video-Strategy",
                        "X-Bulk-Wall-Time-Ms",
                        "X-Bulk-Parallel-Speedup-Percent"
                )
                .maxAge(3600);
    }
}
