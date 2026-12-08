package ai.neargo.shop.print.api;

import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;

/**
 * 设备协议（{@code /device/print/v1}，桌面代理与 Pocket），见 Pocket《05-打印模块需求与设计》10.3 与决定 P1–P4。
 *
 * <p>投递以 {@code attemptNo} 为主键。旧执行方按三道条件挡：请求的会话代数须等于代理当前代数；
 * 写回须打印机仍由本代理持有且当前投递就是这一条；投递须属于本代理的打印机。
 * 不带请求号，靠状态幂等：重复领取拿回同一投递，重复回报按事件号去重，心跳可重放。
 */
public interface PrintAgentProtocolService {
    /** {@code POST /pair}：配对码换凭据，凭据只返回一次。 */
    DeviceEnrollVO enroll(DeviceEnrollReq request);

    /** {@code POST /sessions}：开新会话，会话代数加一。 */
    DeviceOpenSessionVO openSession(DeviceOpenSessionReq request, PrintAgentIdentity identity);

    /** {@code POST /heartbeat}：回报健康；顺延本代理持有的租约；下发要探测的打印机与要取消的投递（由状态推出）。 */
    DeviceHeartbeatVO heartbeat(DeviceHeartbeatReq request, PrintAgentIdentity identity);

    /** {@code POST /claims}：按打印机领取待打任务；领取即受理。 */
    DeviceClaimVO claim(DeviceClaimReq request, PrintAgentIdentity identity);

    /** {@code GET /attempts/{attemptNo}}：重取文档与当前状态，供恢复时判断继续还是只查询。 */
    DeviceAttemptVO getAttempt(String attemptNo, PrintAgentIdentity identity);

    /** {@code POST /attempts/{attemptNo}/result}：按投递号回报一条结果事件。 */
    DeviceResultVO reportResult(String attemptNo, DeviceResultReq request, PrintAgentIdentity identity);
}
