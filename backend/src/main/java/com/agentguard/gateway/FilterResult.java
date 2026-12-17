package com.agentguard.gateway;

/**
 * 过滤器执行结果。
 *
 * @param proceed 是否继续走下一个过滤器
 * @param status  拦截时的 HTTP 状态码
 * @param reason  拦截原因（会写入审计日志与响应体）
 */
public record FilterResult(boolean proceed, int status, String reason) {

    public static FilterResult continueChain() {
        return new FilterResult(true, 0, null);
    }

    public static FilterResult reject(int status, String reason) {
        return new FilterResult(false, status, reason);
    }
}
