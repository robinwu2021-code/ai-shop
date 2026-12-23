package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.StaffBriefVO;
import java.util.List;

/** 本店技师简表：选技师、看名字用，能看预约的人都读得到。 */
public interface StaffDirectoryService {
    /** 在本店任职、约得到的技师，按名字排；读不到任职或班表时报错，不返回空名单。 */
    List<StaffBriefVO> list(String entityNo, String storeNo, String actorNo);
}
