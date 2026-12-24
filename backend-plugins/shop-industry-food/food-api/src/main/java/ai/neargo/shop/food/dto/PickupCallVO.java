package ai.neargo.shop.food.dto;

/**
 * 叫号的结果。
 *
 * @param reason 没叫的原因：{@code NOT_READY} 还没全部做好、{@code COLLECTED} 已取走、{@code CANCELLED} 已取消或全退、
 *     {@code INBOX_OFF} 门店推送没开；叫了为空
 * @param callName 念的称呼；下单时没填、或填的像电话，为空
 * @param callNo 取餐号：门店订单号末四位，不是取餐时核对的 6 位码
 */
public record PickupCallVO(String batchNo, boolean called, String reason, String callName, String callNo) { }
