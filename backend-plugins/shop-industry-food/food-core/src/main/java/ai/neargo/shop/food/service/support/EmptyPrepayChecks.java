package ai.neargo.shop.food.service.support;

/** 预约、候位的先付客人入座时开的帐单：先付单不挂帐单，点单付款之后它一直是空的。 */
public interface EmptyPrepayChecks {
    /** 帐单是先付的、什么都没点就作废它，桌留给先付单接着占。返回 false = 不是这种帐单，没动。可重复执行。 */
    boolean closeEmpty(String entityNo, String storeNo, String checkNo);
}
