package ai.neargo.shop.invoice.gateway;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 上传之后的处理结果（TDD-发票中等项 §2.3）：送达只说明对方收下了报文，退件、确认要另外回来。
 * 两条来路，厂商实现自己有的那条：
 * <ul>
 *   <li>主动拉取 {@link #pollReceipts}：Turnkey 扫错误目录；</li>
 *   <li>厂商推送 {@link #acceptCallback}：{@code POST /callback/invoice/{gatewayCode}}。</li>
 * </ul>
 * 回执靠 {@link Receipt#gatewayRef()} 对回上传任务（送达时通道回给我们的回执号，即 {@code ivc_transmission.gateway_ref}）。
 * 状态只由 {@code InvoiceTransmissionService#applyReceipts} 推进，厂商实现只负责解析。
 */
public interface ReceiptCapability {

    /** {@code since} 之后产生的回执；默认没有。 */
    default List<Receipt> pollReceipts(Instant since) {
        return List.of();
    }

    /**
     * 验签并解析一次推送。验签失败抛 {@link SecurityException}；不支持推送抛 {@link UnsupportedOperationException}。
     *
     * @param headers 请求头（名字小写）
     * @param body    请求体原文
     */
    default List<Receipt> acceptCallback(Map<String, String> headers, String body) {
        throw new UnsupportedOperationException("callback not supported");
    }

    /**
     * @param error 退件原因（给人看，截断到 512），确认时为空
     * @param at    回执产生时间；早于任务最后一次更新的视为旧回执，不处理
     */
    record Receipt(String gatewayRef, Result result, String error, Instant at) {
        public enum Result { CONFIRMED, REJECTED }
    }
}
