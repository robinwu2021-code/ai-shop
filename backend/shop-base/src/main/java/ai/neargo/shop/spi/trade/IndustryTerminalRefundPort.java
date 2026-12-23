package ai.neargo.shop.spi.trade;

import java.util.List;

/**
 * 行业单退款里要到刷卡机上退的那几笔，各自走到哪一步（TDD-美业核心流程补齐-第三批）。钱退没退成以
 * {@link IndustryOrderRefundPort.View} 为准，这里只给店员接着做同一笔用的申请号。
 *
 * <p>由零售实现；没有实现时行业侧不给申请号。
 */
public interface IndustryTerminalRefundPort {
    /** 申请已送出，还不知道通道收没收到。 */
    String PREPARING = "PREPARING";
    /** 建申请的结果不明，用申请号查得到。 */
    String UNKNOWN = "UNKNOWN";
    /** 等刷卡。 */
    String PREPARED = "PREPARED";
    /** 刷了，结果还没回来。 */
    String PROCESSING = "PROCESSING";
    String SUCCEEDED = "SUCCEEDED";
    String FAILED = "FAILED";
    /** 过了时限没刷。 */
    String EXPIRED = "EXPIRED";

    /**
     * @param payOrderNo      退的是哪一笔收款，同 {@link IndustryOrderRefundPort.Leg#payOrderNo()}
     * @param refundAttemptNo 终端退款申请号，查询与接着刷都用它
     */
    record Attempt(String payOrderNo, String refundAttemptNo, String status) { }

    /** 这次退款已经建了申请的那几笔；只读本地记录，不去问通道。没有的为空表。 */
    List<Attempt> attempts(String entityNo, String storeNo, String storeOrderNo, String refundNo);
}
