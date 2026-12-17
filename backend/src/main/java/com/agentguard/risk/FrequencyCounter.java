package com.agentguard.risk;

/**
 * 频率计数器抽象。风控的"高频调用""多次越权"都依赖它。
 *
 * <p>单机用进程内窗口计数；多实例必须外置到 Redis，否则每个节点各算各的，
 * 攻击者只要把请求打散到不同节点就能绕过阈值。
 */
public interface FrequencyCounter {

    /**
     * 计数 +1，返回当前窗口内的累计次数。
     */
    long increment(String key, long windowSeconds);

    void reset(String key);
}
