package com.agentguard.policy;

import java.util.List;

/**
 * 策略条件（存在 policy.conditions_json 里）。
 *
 * <p>示例：{"startTime":"09:00","endTime":"18:00","daysOfWeek":[1,2,3,4,5],
 * "ipCidrs":["127.0.0.1/32","10.0.0.0/8"],"maxQps":20}
 */
public record PolicyConditions(
        /** 生效开始时间 HH:mm */
        String startTime,
        /** 生效结束时间 HH:mm，支持跨零点（start > end） */
        String endTime,
        /** ISO 星期：1=周一 ... 7=周日 */
        List<Integer> daysOfWeek,
        /** 允许的客户端网段 */
        List<String> ipCidrs,
        /** 该策略授予的 QPS 上限（多条命中取最小值） */
        Integer maxQps
) {
    public static PolicyConditions empty() {
        return new PolicyConditions(null, null, null, null, null);
    }
}
