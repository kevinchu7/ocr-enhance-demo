package com.ocr.enhance.config;

import com.ocr.enhance.util.ImageUtil;
import com.ocr.enhance.util.IpLimitUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;

/**
 * 临时文件清理配置
 * - JVM钩子兜底清理
 * - 定时清理过期临时图片
 * - IP限流数据定时清理
 */
@Slf4j
@Configuration
public class TempFileCleanupConfig {

    @Autowired
    private ImageUtil imageUtil;

    @Autowired
    private IpLimitUtil ipLimitUtil;

    @Value("${image.temp-cleanup-interval:30}")
    private int cleanupIntervalMinutes;

    /**
     * JVM关闭钩子 - 兜底清理临时目录残留图片
     */
    @PostConstruct
    public void registerShutdownHook() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("JVM关闭钩子: 开始清理临时图片...");
            try {
                imageUtil.cleanupTempImages();
            } catch (Exception e) {
                log.warn("JVM钩子清理异常: {}", e.getMessage());
            }
            log.info("JVM关闭钩子: 清理完成");
        }, "TempFileCleanupHook"));
        log.info("JVM关闭钩子已注册");
    }

    /**
     * 定时清理过期临时图片（每N分钟执行一次）
     * 仅清理系统tmp目录中本项目生成的残留图片
     */
    @Scheduled(fixedDelayString = "${image.temp-cleanup-interval:30}000")
    public void scheduledTempFileCleanup() {
        try {
            imageUtil.cleanupTempImages();
        } catch (Exception e) {
            log.warn("定时清理临时文件异常: {}", e.getMessage());
        }
    }

    /**
     * 定时清理IP限流过期数据（每分钟执行一次）
     */
    @Scheduled(fixedDelay = 60000)
    public void scheduledIpLimitCleanup() {
        try {
            ipLimitUtil.scheduledCleanup();
        } catch (Exception e) {
            log.warn("定时清理IP限流数据异常: {}", e.getMessage());
        }
    }

    @PreDestroy
    public void onDestroy() {
        log.info("应用关闭，执行最终清理...");
        imageUtil.cleanupTempImages();
    }
}
