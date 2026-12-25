package ai.neargo.shop.food.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.util.Collection;

/** Local primary-transaction guard shared by cart, original order changes and business topology. */
public interface CheckBusinessGuardService {
    void assertPartyMutable(String entity, String store, String check);

    void lockBatchChecks(String entity, String store, String batch);

    /**
     * 同上，只锁、只要求这几道菜现在所在的帐单能改：一批拆到两桌时，另一桌已经付清不挡这一桌。
     *
     * @param portionNos 分过份的菜只看这几份在哪桌；没分过份的给空，都看
     */
    void lockDishChecks(String entity, String store, String batch, Collection<String> foodLineNos,
            Collection<String> portionNos);

    void invalidateBatchShares(
            String entity, String store, String batch, String actor, String reason);

    void assertNoPendingChanges(String entity, String store, String check);

    void assertMutable(String entity, String store, String check);

    /**
     * 同 {@link #assertMutable}，但只读不锁预点单行：给不写预点单的模块（购物车改行）用。
     * 读完后预点单才被冻结或关闭的那一下拦不住，由下单时带锁的那次检查兜底。
     */
    void assertMutableNow(String entity, String store, String check);

    void invalidateShares(String entity, String store, String check, String actor, String reason);

    /**
     * 送厨写完批次之后问一次「这张预点单还收不收单」。在预点单自己的短事务里锁行再读，读完就放锁：
     * 下单的事务不拿预点单的锁，而和清台、换台、冻结、结帐这些同样锁这一行的操作仍然排队——
     * 它们要么先看到批次而拒绝，要么先提交而让这里读到「不收了」。调用方不能带着事务进来。
     */
    default void admitPlacement(String entity, String store, String check) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /**
     * 桌台改动（换台、并台、部分清台、改人数）开桌台事务之前问一次「这张预点单还能不能动」，
     * partyChange 为真（改人数）时另要求没有在用的服务单。
     * 同 {@link #admitPlacement}，在预点单自己的短事务里锁行再读，读完就放锁。
     * 调用方不能带着事务进来：那样会握着一条连接又去要第二条。
     */
    void admitTableChange(String entity, String store, String check, boolean partyChange);

    /**
     * 同一套条件，在桌台事务里再核对一遍：{@link #admitTableChange} 问完就放锁，之后预点单还可能被冻结或结掉。
     * 用调用方的事务，只读不锁预点单行。
     */
    void assertTableChangeNow(String entity, String store, String check, boolean partyChange);

    /**
     * 批次受理并提交之后再作废一次分摊方案，同样在自己的短事务里先锁预点单行：
     * 受理那一刻正在建立或确认、还没提交的方案，要等它提交了才看得到。调用方不能带着事务进来。
     */
    default void invalidateSharesAfterAcceptance(String entity, String store, String check, String actor) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
}
