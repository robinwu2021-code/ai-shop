package ai.neargo.shop.print.api;

/** 设备协议请求的用途（Pocket《05-打印模块需求与设计》10.3、决定 P1）。 */
public enum AgentRequestPurpose {
    OPEN_SESSION,
    HEARTBEAT,
    CLAIM,
    READ_ATTEMPT,
    REPORT_RESULT
}
