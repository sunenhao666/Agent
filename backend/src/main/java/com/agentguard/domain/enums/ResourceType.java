package com.agentguard.domain.enums;

public enum ResourceType {
    /** 普通 HTTP 接口形式的工具 */
    HTTP_TOOL,
    /** MCP 工具（模型上下文协议） */
    MCP_TOOL,
    /** 大模型调用 */
    MODEL,
    /** 数据源 */
    DATA
}
