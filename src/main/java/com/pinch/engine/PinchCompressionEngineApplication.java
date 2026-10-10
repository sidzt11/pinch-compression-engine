package com.pinch.engine;

import com.pinch.engine.config.CompressionProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(CompressionProperties.class)
public class PinchCompressionEngineApplication {

    public static void main(String[] args) {
        SpringApplication.run(PinchCompressionEngineApplication.class, args);
    }
}
