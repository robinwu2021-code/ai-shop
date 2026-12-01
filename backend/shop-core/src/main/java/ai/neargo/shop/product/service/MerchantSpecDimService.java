package ai.neargo.shop.product.service;

import ai.neargo.shop.product.service.SpecLibraryService.MerchantDimVO;
import ai.neargo.shop.product.service.SpecLibraryService.SpecDimVO;
import java.util.List;

/** 商家自建规格维度：列表、新建、改名、停用与恢复（{@code /biz/my-spec-dims}、{@code POST /biz/spec-dims}）。 */
public interface MerchantSpecDimService {

    /** 自己建的全部维度（含已停用），带值、用量与配额 */
    List<MerchantDimVO> myDims(String merchantNo);

    /** 新建；与平台维度或自己已建的同名时直接返回那一个（usageType 只认 PROP，其余按 SALE） */
    SpecDimVO add(String merchantNo, String name, List<String> labels, String usageType);

    SpecDimVO rename(String merchantNo, String dimNo, String name);

    /** archived=true 停用（在售商品还在用则拒）；false 恢复 */
    SpecDimVO archive(String merchantNo, String dimNo, boolean archived);
}
