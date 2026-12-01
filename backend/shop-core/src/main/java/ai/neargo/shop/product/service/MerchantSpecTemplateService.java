package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.SpecTemplateVO;
import java.util.List;

/** 建品页的规格模板：类目装配 / 品类推荐 + 商家自存的常用规格。 */
public interface MerchantSpecTemplateService {

    /** 选了类目给类目装配的几组，没选给品类推荐；两种都带上他自存的常用（同一维度只给一次） */
    List<SpecTemplateVO> specTemplates(String merchantNo, String categoryType, String categoryNo);

    /** 存成他的自建维度再记一条常用 */
    SpecTemplateVO saveSpecTemplate(String merchantNo, String name, List<MerchantGoodsService.SpecOption> options);
}
