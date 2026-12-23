package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardSaveCmd;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardVO;
import java.util.List;

/** 次卡的定义：卖哪个规格、几次、多久、在哪用、用在什么上（会员营销库 {@code ent_template}）。 */
public interface TimesCardTemplateService {

    List<TimesCardVO> list(String entityNo, boolean includeEnded);

    TimesCardVO get(String entityNo, String cardNo);

    TimesCardVO create(String entityNo, TimesCardSaveCmd cmd, String operatorNo);

    /** 整张改，只影响之后卖出的卡；规格不能换，已结束的不能改 */
    TimesCardVO update(String entityNo, String cardNo, TimesCardSaveCmd cmd, String operatorNo);

    /** ACTIVE 在售 / PAUSED 停售 / ENDED 结束，结束后不能恢复。已卖出的卡照常能用 */
    TimesCardVO setStatus(String entityNo, String cardNo, String status);
}
