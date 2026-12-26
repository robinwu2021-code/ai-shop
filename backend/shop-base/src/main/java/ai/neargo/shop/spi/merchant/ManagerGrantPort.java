package ai.neargo.shop.spi.merchant;

import ai.neargo.shop.common.BizException;
import java.util.function.Supplier;

/**
 * 核销店长授权单（06 号契约 §6.1，TDD-POS统一登录与角色权限 S-4）：交易域（如门店退款）凭 grantNo 放行一次。
 * 授权单 5 分钟有效、只能用一次，且要与门店、权限码、申请人都对得上；打折的还要对得上单号与减额。
 */
public interface ManagerGrantPort {

    /**
     * 在调用方的事务外独立核销；对不上就抛 {@code MANAGER_GRANT_INVALID}（data.reason 说明原因）。
     *
     * @param usedBy 用掉它的业务号（如退款尝试号），记在授权单上便于对账
     * @return 店长员工号（mch_account_no），记为审批人
     */
    Approval consume(String merchantNo, String storeNo, String grantNo, String perm, String requesterNo, String usedBy);

    /**
     * 核销绑了单号与减额的授权单（TDD-餐饮开业后五项规则 §6）：单号要相同、这次减的不能比店长批的多。
     * 没绑的不认（{@code UNBOUND}）；绑过的反过来不能用 {@link #consume} 核销。对不上不算用掉，改对了还能用。
     *
     * @param orderNo     这次打折的单：帐单号、批次号或购物车号
     * @param amountMinor 这次实际减多少，最小货币单位
     */
    Approval consumeFor(String merchantNo, String storeNo, String grantNo, String perm, String requesterNo,
            String usedBy, String orderNo, long amountMinor);

    /**
     * 操作人自己没有权限时，先看能不能凭授权单做：这个进程核销不了、或没带授权单都拒绝，都有才回核销口。
     * 只看有没有，不核销：要锁行、要先核金额的，拿到之后再自己挑时候核销。
     *
     * @param port        没有接商户模块的装配里为空
     * @param unavailable 核销不了时回什么
     * @param missing     没带授权单时回什么
     */
    static ManagerGrantPort require(ManagerGrantPort port, String grantNo, Supplier<BizException> unavailable,
            Supplier<BizException> missing) {
        if (port == null) throw unavailable.get();
        if (grantNo == null || grantNo.isBlank()) throw missing.get();
        return port;
    }

    record Approval(String grantNo, String approverNo) {}
}
