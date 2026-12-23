package ai.neargo.shop.member.service;

import ai.neargo.shop.member.dto.MemberVOs.IdleTagVO;

/**
 * 自动打标签：多少天没来就打上，来了就去掉。只管系统自己打上的那些，商家手工打的不动。
 *
 * <p>按整个主体的最近一次下单算（标签属主体不属门店）；从没下过单的人不算「没来」。
 */
public interface MemberIdleTagService {

    /**
     * 给一个标签设规则并当场执行一次。
     *
     * @param idleDays 满多少天没来就打上；为空 = 停掉规则，已经打上的留着
     */
    IdleTagVO saveRule(String entityNo, String tagNo, Integer idleDays);

    /** 每日任务：全部有规则的标签各执行一次。@return 执行了几个标签 */
    int applyAll();
}
