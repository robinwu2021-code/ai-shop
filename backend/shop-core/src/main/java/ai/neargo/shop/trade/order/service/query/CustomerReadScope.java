package ai.neargo.shop.trade.order.service.query;

/** 已核对登录会话的当前顾客；只由 {@link OrderCustomerAccess} 产生，不取自请求参数。 */
public record CustomerReadScope(String userNo) {
    public CustomerReadScope {
        if (userNo == null
                || userNo.isBlank()
                || userNo.length() > 64
                || !userNo.equals(userNo.strip())) {
            throw new IllegalArgumentException("current customer required");
        }
    }
}
