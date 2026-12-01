package ai.neargo.shop.product.service;

import ai.neargo.shop.product.service.SpecLibraryService.SpecValueVO;
import java.math.BigDecimal;

/** 商家往平台维度或自己的维度下加规格值（{@code POST /biz/spec-values}）。 */
public interface MerchantSpecValueService {

    /** 文案、别名或归一数量与已有值相同时直接返回那一个；量纲维度必须能取到数量 */
    SpecValueVO add(String merchantNo, String dimNo, String label, BigDecimal numericValue);
}
