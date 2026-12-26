package ai.neargo.shop.trade.order.transition.impl;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.support.CounterOperator;
import org.springframework.stereotype.Component;

/**
 * 操作纪录上「店里的谁做的」：一律落员工号，与柜台单、收款记录同一口径（{@link CounterOperator}）。
 *
 * <p>备货、送达、确认收款、售后处理这些入口只带商家号下来，发货、取消、核销带的是登录号（店主的登录号不是员工号）。
 * 不在各入口分别改，由 {@link StatusLogStore#row} 这个唯一的造行处统一换。
 *
 * <p>静态持有与 {@link ai.neargo.shop.common.Messages} 同一个理由：造行是静态方法，十来个写入点都直接调它。
 */
@Component
public class StatusLogOperators {

    private static CounterOperator counter;

    public StatusLogOperators(CounterOperator counter) {
        StatusLogOperators.counter = counter;
    }

    /**
     * 指的就是当前这个人（商家号、他的登录号）时换成他的员工号；明写了别人的号、没有登录的人（回调、定时任务）
     * 或不是店里做的，原样返回。
     */
    static String resolve(String operatorType, String operatorNo) {
        String merchantNo = BizContext.current().merchantNo();
        if (counter == null || operatorNo == null || merchantNo == null || !OrdStatusLog.BY_MERCHANT.equals(operatorType)) {
            return operatorNo;
        }
        if (!operatorNo.equals(merchantNo) && !operatorNo.equals(SecurityUtils.currentUserNoOrNull())) {
            return operatorNo;
        }
        String staffNo = counter.currentNoOrNull(merchantNo);
        return staffNo == null ? operatorNo : staffNo;
    }
}
