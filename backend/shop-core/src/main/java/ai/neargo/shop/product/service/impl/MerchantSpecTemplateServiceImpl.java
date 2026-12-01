package ai.neargo.shop.product.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.dto.SpecTemplateVO;
import ai.neargo.shop.product.service.MerchantGoodsService.SpecOption;
import ai.neargo.shop.product.service.MerchantSpecTemplateService;
import ai.neargo.shop.product.service.SpecLibraryService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantSpecTemplateServiceImpl implements MerchantSpecTemplateService {

    private final SpecTemplateBook book;
    private final SpecLibraryService library;

    public MerchantSpecTemplateServiceImpl(SpecTemplateBook book, SpecLibraryService library) {
        this.book = book;
        this.library = library;
    }

    @Override
    public List<SpecTemplateVO> specTemplates(String merchantNo, String categoryType, String categoryNo) {
        // 类目选定之后没配规格就是没有规格，不回落品类推荐：回落会把运营端该补的缺口在商家这边盖住
        String picked = categoryNo == null || categoryNo.isBlank() ? null : categoryNo;
        List<SpecTemplateVO> out = new ArrayList<>(picked == null
                ? book.recommended(categoryType) : library.templatesForCategory(merchantNo, picked));
        Set<String> shown = out.stream().map(SpecTemplateVO::templateNo).collect(Collectors.toSet());
        // 他自己的常用即便与平台同名也留着；同一维度只给一次
        for (SpecTemplateVO t : book.favorites(merchantNo)) {
            if (shown.add(t.templateNo())) {
                out.add(t);
            }
        }
        return out;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public SpecTemplateVO saveSpecTemplate(String merchantNo, String name, List<SpecOption> options) {
        return book.saveFavorite(merchantNo, name, options);
    }
}
