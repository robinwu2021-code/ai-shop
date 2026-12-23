package ai.neargo.shop.food.service;

import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.dto.NoticeContracts.RuleReq;
import ai.neargo.shop.food.dto.NoticeContracts.RuleVO;

import java.util.List;

/**
 * 门店通知（TDD-餐饮点餐事件与旁路 P4）：规则由店长设定，事件来时生成待播，收银机、厨显等设备领取、播完确认。
 * 独立部署时网关侧经内部接口调餐饮服务。
 */
public interface FoodNoticeService {
    List<RuleVO> rules(String entityNo, String storeNo);

    /** 版本对不上（别人先改了，或新建时已有同一条）就冲突。 */
    RuleVO saveRule(String entityNo, String storeNo, String actor, RuleReq req);

    /** 领这台设备该播的、还没过期的待播（最多 10 条），每条带租约凭证；没有就是空表。 */
    List<NoticeVO> claim(String entityNo, String storeNo, String actor, String deviceNo);

    /** 确认一条：凭证对不上或租约已过就冲突；同一结果重复确认回原样。 */
    NoticeVO acknowledge(String entityNo, String storeNo, String actor, AckReq req);

    /** 一条业务事件按本店规则生成待播，没设过规则的用默认提醒；返回新生成的条数，重投时已有的不算。 */
    int ingest(OutboxEnvelope event);

    /** 把各门店过了时效还没播完的标成过期，一次最多 {@code limit} 条；返回标了几条。 */
    int expire(int limit);
}
