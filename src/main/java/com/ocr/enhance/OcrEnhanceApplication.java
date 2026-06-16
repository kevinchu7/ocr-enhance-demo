package com.ocr.enhance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * OCR文本识别增强工具Demo - 启动类
 */
@SpringBootApplication
@EnableScheduling
public class OcrEnhanceApplication {

    public static void main(String[] args) {
        SpringApplication.run(OcrEnhanceApplication.class, args);
    }
}
