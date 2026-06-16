package com.ocr.enhance.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * IP频次限流工具
 * 基于JVM内存ConcurrentHashMap做内存计数，服务重启清空计数
 */
@Slf4j
@Component
public class IpLimitUtil {

    @Value("${rate-limit.per-minute:3}")
    private int perMinuteLimit;

    @Value("${rate-limit.per-day:30}")
    private int perDayLimit;

    @Value("${rate-limit.dedup-window:5}")
    private int dedupWindow;

    /** IP每分钟调用时间戳记录: IP -> List<timestamp_ms> */
    private final ConcurrentHashMap<String, List<Long>> minuteCountMap = new ConcurrentHashMap<>();

    /** IP每日调用计数: IP -> AtomicInteger */
    private final ConcurrentHashMap<String, AtomicInteger> dailyCountMap = new ConcurrentHashMap<>();

    /** 当天日期标记(用于跨天清零) */
    private volatile int currentDay = -1;

    /** 重复请求记录: IP -> 上次提交时间戳 */
    private final ConcurrentHashMap<String, Long> dedupMap = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        currentDay = Calendar.getInstance().get(Calendar.DAY_OF_YEAR);
        log.info("IP限流工具初始化完成: 每分钟{}次, 每日{}次, 防抖窗口{}秒", perMinuteLimit, perDayLimit, dedupWindow);
    }

    /**
     * 检查并记录IP分钟限流
     * @return true=允许通过, false=超限
     */
    public synchronized boolean checkAndIncrementMinute(String ip) {
        checkDayReset();
        cleanExpiredMinuteEntries(ip);
        List<Long> timestamps = minuteCountMap.computeIfAbsent(ip, k -> new ArrayList<>());
        if (timestamps.size() >= perMinuteLimit) {
            log.warn("IP[{}] 1分钟内调用次数超限, 当前次数: {}", ip, timestamps.size());
            return false;
        }
        timestamps.add(System.currentTimeMillis());
        return true;
    }

    /**
     * 检查并记录IP每日限流
     * @return true=允许通过, false=超限
     */
    public synchronized boolean checkAndIncrementDaily(String ip) {
        checkDayReset();
        AtomicInteger count = dailyCountMap.computeIfAbsent(ip, k -> new AtomicInteger(0));
        int current = count.incrementAndGet();
        if (current > perDayLimit) {
            count.decrementAndGet(); // 回退，因为超限了
            log.warn("IP[{}] 每日调用次数已用尽, 当前次数: {}", ip, current - 1);
            return false;
        }
        return true;
    }

    /**
     * 获取IP当前分钟已调用次数
     */
    public int getMinuteCount(String ip) {
        cleanExpiredMinuteEntries(ip);
        List<Long> timestamps = minuteCountMap.get(ip);
        return timestamps == null ? 0 : timestamps.size();
    }

    /**
     * 获取IP今日已调用次数
     */
    public int getDailyCount(String ip) {
        checkDayReset();
        AtomicInteger count = dailyCountMap.get(ip);
        return count == null ? 0 : count.get();
    }

    /**
     * 获取分钟剩余调用次数
     */
    public int getMinuteRemaining(String ip) {
        return Math.max(0, perMinuteLimit - getMinuteCount(ip));
    }

    /**
     * 获取今日剩余调用次数
     */
    public int getDailyRemaining(String ip) {
        return Math.max(0, perDayLimit - getDailyCount(ip));
    }

    /**
     * 检查是否为重复请求(防抖)，并记录
     * @return true=重复请求应拦截, false=非重复
     */
    public boolean isDuplicateRequest(String ip) {
        Long lastTime = dedupMap.get(ip);
        long now = System.currentTimeMillis();
        if (lastTime != null && (now - lastTime) < dedupWindow * 1000L) {
            log.warn("IP[{}] 重复提交请求，防抖拦截, 距上次: {}ms", ip, now - lastTime);
            return true;
        }
        dedupMap.put(ip, now);
        return false;
    }

    /**
     * 清理过期的分钟计数记录（超过60秒的时间戳）
     */
    private void cleanExpiredMinuteEntries(String ip) {
        List<Long> timestamps = minuteCountMap.get(ip);
        if (timestamps == null) {
            return;
        }
        long oneMinuteAgo = System.currentTimeMillis() - 60_000L;
        timestamps.removeIf(ts -> ts < oneMinuteAgo);
        if (timestamps.isEmpty()) {
            minuteCountMap.remove(ip);
        }
    }

    /**
     * 跨天清零检查
     */
    private void checkDayReset() {
        int today = Calendar.getInstance().get(Calendar.DAY_OF_YEAR);
        if (today != currentDay) {
            synchronized (this) {
                if (today != currentDay) {
                    log.info("跨天清零: 清除{}个IP的每日计数", dailyCountMap.size());
                    dailyCountMap.clear();
                    minuteCountMap.clear();
                    dedupMap.clear();
                    currentDay = today;
                }
            }
        }
    }

    /**
     * 定时清理过期数据（降低内存占用）
     */
    public void scheduledCleanup() {
        checkDayReset();
        // 清理所有IP的过期分钟计数
        long oneMinuteAgo = System.currentTimeMillis() - 60_000L;
        Iterator<Map.Entry<String, List<Long>>> it = minuteCountMap.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, List<Long>> entry = it.next();
            entry.getValue().removeIf(ts -> ts < oneMinuteAgo);
            if (entry.getValue().isEmpty()) {
                it.remove();
            }
        }
        // 清理过期防抖记录
        long dedupExpire = System.currentTimeMillis() - dedupWindow * 2000L;
        dedupMap.entrySet().removeIf(e -> e.getValue() < dedupExpire);
    }
}
