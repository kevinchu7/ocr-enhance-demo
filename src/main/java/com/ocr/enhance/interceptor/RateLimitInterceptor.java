package com.ocr.enhance.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ocr.enhance.dto.Result;
import com.ocr.enhance.util.IpLimitUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.concurrent.Semaphore;

/**
 * 全局限流拦截器
 * 两层限流：优先校验并发限流，再校验IP频次限流
 */
@Slf4j
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    @Autowired
    private IpLimitUtil ipLimitUtil;

    @Value("${rate-limit.max-concurrent:5}")
    private int maxConcurrent;

    /** 全局并发信号量，控制单机最大并发数 */
    private final Semaphore semaphore;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public RateLimitInterceptor(@Value("${rate-limit.max-concurrent:5}") int maxConcurrent) {
        this.semaphore = new Semaphore(maxConcurrent);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                             Object handler) throws Exception {
        String clientIp = getClientRealIp(request);

        // 第一层：全局并发限流
        if (!semaphore.tryAcquire()) {
            log.warn("并发超限拦截 - IP: {}, 当前并发数已达上限{}", clientIp, maxConcurrent);
            writeRateLimitResponse(response, "服务器繁忙，请稍后再试");
            return false;
        }
        // 将信号量许可存到request中，待请求完成后释放
        request.setAttribute("rateLimitSemaphore", semaphore);

        // 第二层：防抖检查
        if (ipLimitUtil.isDuplicateRequest(clientIp)) {
            semaphore.release();
            writeRateLimitResponse(response, "请勿重复提交");
            return false;
        }

        // 第三层：IP每日频次限流
        if (!ipLimitUtil.checkAndIncrementDaily(clientIp)) {
            semaphore.release();
            writeRateLimitResponse(response, "今日调用次数已用尽，请明日再来");
            return false;
        }

        // 第四层：IP分钟频次限流
        if (!ipLimitUtil.checkAndIncrementMinute(clientIp)) {
            semaphore.release();
            writeRateLimitResponse(response, "1分钟调用次数超限，请稍后重试");
            return false;
        }

        log.debug("IP[{}]限流检查通过, 分钟剩余:{}, 今日剩余:{}",
                clientIp, ipLimitUtil.getMinuteRemaining(clientIp), ipLimitUtil.getDailyRemaining(clientIp));
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        // 释放并发信号量
        Semaphore sem = (Semaphore) request.getAttribute("rateLimitSemaphore");
        if (sem != null) {
            sem.release();
        }
    }

    /**
     * 获取客户端真实IP（兼容Nginx反向代理、云服务器代理）
     * 优先级: X-Forwarded-For > X-Real-IP > Proxy-Client-IP > WL-Proxy-Client-IP > RemoteAddr
     */
    public static String getClientRealIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            // X-Forwarded-For可能包含多个IP（经过多个代理），取第一个
            int index = ip.indexOf(',');
            if (index > 0) {
                ip = ip.substring(0, index).trim();
            }
            return ip;
        }
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip;
        }
        ip = request.getHeader("Proxy-Client-IP");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip;
        }
        ip = request.getHeader("WL-Proxy-Client-IP");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip;
        }
        return request.getRemoteAddr();
    }

    /**
     * 写限流响应
     */
    private void writeRateLimitResponse(HttpServletResponse response, String msg) throws Exception {
        response.setStatus(200);
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        Result<Void> result = Result.rateLimit(msg);
        response.getWriter().write(objectMapper.writeValueAsString(result));
        response.getWriter().flush();
    }
}
