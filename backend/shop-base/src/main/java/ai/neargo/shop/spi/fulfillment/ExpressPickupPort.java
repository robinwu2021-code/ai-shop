package ai.neargo.shop.spi.fulfillment;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * 快递代下单通道（TDD-快递100商家寄件）。一期实现是快递100 商家寄件；桩是默认。
 *
 * <p><b>快递公司一律用微信的 {@code delivery_id}</b>（{@code ExpressCompanies}）进出这个接口。
 * 通道自己的公司码只在实现里映射一次 —— 散出去的话，订单上存的码与微信上报的码会对不上。
 */
public interface ExpressPickupPort {

    /** 同一个我方单号重复提交不会重新下单的期限。快递100 文档写 48 小时，这里留 1 小时余量 */
    Duration DEDUPE_WINDOW = Duration.ofHours(47);

    /** 通道通没通。桩返回 false，调用方据此直说「没开通」，不装成下单成功 */
    boolean enabled();

    /** 这个通道能叫的快递公司（微信码），按展示顺序 */
    List<String> carriers();

    /**
     * 查一家的价。查不到（这家不接这条线、通道超时）返回空，调用方跳过这一家 ——
     * 一家查不到不该让整张报价单打不开。
     *
     * @param sandbox true = 走通道的测试环境（快递测试模式，TDD §7 AC9）。调用方按取件单记下的环境传，
     *                不在实现里各自读开关 —— 下单与取消必须落在同一个环境
     */
    Optional<Quote> quote(String carrier, String senderAddress, String receiverAddress, int weightG,
                          boolean sandbox);

    /**
     * 下单。通道拒单时 {@link Booked#ok()} 为 false，{@link Booked#message()} 是通道原话。
     *
     * <p>{@link Booked#unknown()} 为 true 时<b>对方可能已经收单</b>（超时、断线、回应读不懂），
     * 调用方不能当失败、不能换单号再下。同一个 {@code thirdOrderNo} 在 {@link #DEDUPE_WINDOW} 内
     * 重复提交，通道返回第一次的下单内容，不会再下一单。
     */
    Booked create(CreateCmd cmd);

    /** 取消。通道拒绝时返回 false 与原因。{@code sandbox} 取下单时的那个 */
    Booked cancel(String taskId, String providerOrderId, String reason, boolean sandbox);

    /**
     * 解析并验签一条回调。<b>验签不过返回空</b> —— 调用方不落库、不回成功。
     *
     * <p>返回的 {@link Callback#taskId()} / {@link Callback#orderId()} <b>只取签名覆盖到的报文</b>；
     * 入参 {@code taskId} 是不在签名里的表单字段，只用来与签名里的值比对，对不上返回空。
     */
    Optional<Callback> parseCallback(String taskId, String sign, String param);

    /** @param priceMinor 折后价（分），平台实际要付的；@param listPriceMinor 标准价（分），给商家看省了多少 */
    record Quote(String carrier, long priceMinor, long listPriceMinor) {
    }

    record Party(String name, String mobile, String address) {
    }

    /** @param thirdOrderNo 我方取件单号，通道原样带回，对账用 */
    record CreateCmd(String thirdOrderNo, String carrier, int weightG, String cargo, Party sender, Party receiver,
                     boolean sandbox) {
    }

    /** @param unknown 没有得到明确答复，对方可能已收单；此时 {@code ok} 为 false */
    record Booked(boolean ok, boolean unknown, String taskId, String orderId, String trackingNo, String message) {
        public Booked(boolean ok, String taskId, String orderId, String trackingNo, String message) {
            this(ok, false, taskId, orderId, trackingNo, message);
        }

        public static Booked fail(String message) {
            return new Booked(false, null, null, null, message);
        }

        public static Booked unknown(String message) {
            return new Booked(false, true, null, null, null, message);
        }
    }

    /**
     * @param taskId         签名报文里的 taskId；报文不带时为空（<b>不回填未签名的表单字段</b>）
     * @param orderId        签名报文里的通道订单号 —— 认单首选它
     * @param providerStatus 通道的原始状态码（快递100：0 下单成功 / 10 已取件 / 99 已取消 …）
     * @param chargedWeightG 计费重量（克），没给为空
     * @param freightMinor   折后运费（分），没给为空
     * @param thirdOrderNo   签名报文里带回的我方取件单号，没给为空。下单没拿到通道单号时靠它认单
     */
    record Callback(String taskId, String orderId, int providerStatus, String trackingNo,
                    Integer chargedWeightG, Long freightMinor, Long listPriceMinor,
                    String courierName, String courierMobile, String message, String thirdOrderNo) {
    }
}
