package com.ocr.enhance.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 全局统一返回结果实体
 * code: 200成功、429限流、500业务异常
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Result<T> {

    /** 状态码 */
    private int code;

    /** 提示信息 */
    private String msg;

    /** 返回数据 */
    private T data;

    /** 成功响应 */
    public static <T> Result<T> success(T data) {
        return new Result<>(200, "success", data);
    }

    /** 成功响应(无数据) */
    public static <T> Result<T> success() {
        return new Result<>(200, "success", null);
    }

    /** 限流响应 */
    public static <T> Result<T> rateLimit(String msg) {
        return new Result<>(429, msg, null);
    }

    /** 业务异常响应 */
    public static <T> Result<T> error(String msg) {
        return new Result<>(500, msg, null);
    }

    /** 自定义状态码响应 */
    public static <T> Result<T> of(int code, String msg) {
        return new Result<>(code, msg, null);
    }
}
