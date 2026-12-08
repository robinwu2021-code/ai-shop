package ai.neargo.shop.print.agent;

import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;

/** 设备协议客户端（Pocket《05-打印模块需求与设计》10.3，决定 P1）。 */
public interface AgentHttpClient {
    DeviceEnrollVO enroll(DeviceEnrollReq request);

    DeviceOpenSessionVO openSession(DeviceOpenSessionReq request);

    /** 心跳兼续租；回复里带探测目标和要取消的投递。 */
    DeviceHeartbeatVO heartbeat(DeviceHeartbeatReq request);

    /** 领取即受理。 */
    DeviceClaimVO claim(DeviceClaimReq request);

    /** 执行前确认还能不能打；新会话接着上一会话的投递也走这里。 */
    DeviceAttemptVO getAttempt(String attemptNo);

    DeviceResultVO reportResult(String attemptNo, DeviceResultReq request);
}
