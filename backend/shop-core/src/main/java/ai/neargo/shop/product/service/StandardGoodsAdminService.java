package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.SpuStdVO;
import java.util.List;
import java.util.Map;

/** 平台标准品维护（运营端）：新建与编辑、归档与恢复、批量改状态。 */
public interface StandardGoodsAdminService {

    SpuStdVO save(SaveCommand cmd);

    SpuStdVO archive(String stdNo);

    SpuStdVO unarchive(String stdNo);

    /** 只认 ACTIVE / ARCHIVED，一次最多 200 条；已是目标状态的不动、不计数；返回实际改动条数 */
    int bulkStatus(List<String> stdNos, String status);

    record SaveCommand(String stdNo, String categoryNo, String title, Map<String, String> titleI18n, String subtitle,
                       String cover, List<String> images, List<MerchantGoodsService.SpecGroup> specGroups, String keywords) {
    }
}
