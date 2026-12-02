package ai.neargo.shop.merchant.chain;

import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.chain.ChainOperationModels.FranchiseInvite;
import ai.neargo.shop.merchant.chain.ChainOperationModels.FranchisePatch;
import java.util.Map;

/**
 * 加盟合约与跨集团入连锁（n_base 四域 05 §4.3 / §4.5、09 §5.3）。
 *
 * <p>只用于别的集团的门店：总部发邀请（合约 {@code INVITED}）→ 门店所在集团的所有人接受 → 跨集团授权（{@code mch_grant}）、
 * 连锁成员（{@code mch_chain_store}）、合约 {@code ACTIVE} 同单生效；拒绝则合约 {@code DECLINED}。
 * 同集团的门店不需要合约，直接走 {@code /biz/store/chain-changes}。总部侧权限 {@code chain.manage}。
 */
public interface ChainFranchiseService {

    /** 当前连锁里这家店的加盟合约（最近一份） */
    Map<String, Object> detail(Actor a, String chainNo, String storeNo);

    /** 改费用规则、出账日，或开 / 关一个权限开关；合约须是邀请中或生效 */
    Map<String, Object> patch(Actor a, String chainNo, FranchisePatch c);

    /** 发加盟邀请：门店须属别的集团、加盟主体须是门店主体、门店不在任何连锁 */
    Map<String, Object> invite(Actor a, String chainNo, FranchiseInvite c, String key);

    /** 加盟主（门店所在集团所有人）接受：授权 + 成员 + 合约生效同单 */
    Map<String, Object> accept(Actor a, String storeNo, String franchiseNo, String key);

    /** 加盟主拒绝：合约 {@code DECLINED} */
    Map<String, Object> decline(Actor a, String storeNo, String franchiseNo, String key);
}
