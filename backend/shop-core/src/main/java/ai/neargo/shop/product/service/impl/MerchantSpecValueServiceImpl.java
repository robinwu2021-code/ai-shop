package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.SpecDimRules.ACTIVE;
import static ai.neargo.shop.product.policy.SpecDimRules.MERCHANT;
import static ai.neargo.shop.product.policy.SpecDimRules.MERCHANT_VALUE_LIMIT;
import static ai.neargo.shop.product.policy.SpecDimRules.QUANT;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.SpecNormalizer;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.assembler.MerchantSpecAssembler;
import ai.neargo.shop.product.policy.SpecDimRules;
import ai.neargo.shop.product.service.MerchantSpecValueService;
import ai.neargo.shop.product.service.SpecLibraryService.SpecValueVO;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecValue;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 商家加规格值，读写门店交易库生成的 Mapper（重构方案 S1 规格库）。 */
@Service
public class MerchantSpecValueServiceImpl implements MerchantSpecValueService {

    private final SpecDimMapper dims;
    private final SpecValueMapper values;
    private final MerchantSpecReader reader;

    public MerchantSpecValueServiceImpl(SpecDimMapper dims, SpecValueMapper values, MerchantSpecReader reader) {
        this.dims = dims;
        this.values = values;
        this.reader = reader;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public SpecValueVO add(String merchantNo, String dimNo, String label, BigDecimal numericValue) {
        PrdSpecDim dim = DataScopeContext.executeWithoutScope(() -> dims.selectOne(Wrappers.<PrdSpecDim>lambdaQuery()
                .eq(PrdSpecDim::getDimNo, dimNo)
                .in(PrdSpecDim::getScope, SpecDimRules.LIBRARY_SCOPES)
                .eq(PrdSpecDim::getStatus, ACTIVE).last("limit 1")));
        // 只能往平台维度或自己的维度下加：别家自建的与他无关
        if (dim == null || MERCHANT.equals(dim.getScope()) && !merchantNo.equals(dim.getEntityNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        String norm = SpecNormalizer.label(label);
        if (norm == null || norm.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        BigDecimal num = quantity(dim, norm, numericValue);
        // 撞车就给已有那一档：文案、别名、归一量任一相同即同一个，否则「自定义」会变成制造重复值的机器
        List<PrdSpecValue> existing = reader.valuesOf(merchantNo, dimNo);
        for (PrdSpecValue v : existing) {
            if (same(v, norm, num)) {
                return MerchantSpecAssembler.value(v);
            }
        }
        if (existing.stream().filter(v -> MERCHANT.equals(v.getScope())).count() >= MERCHANT_VALUE_LIMIT) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        PrdSpecValue row = new PrdSpecValue();
        row.setValueNo("SV_" + dim.getCode() + "_M" + BizKey.next(BizKey.SPEC_TEMPLATE));
        row.setDimNo(dimNo);
        row.setCode("M" + Math.abs(norm.hashCode() % 100000));
        row.setLabel(norm);
        row.setNumericValue(num);
        row.setNumericUnit(num == null ? null : dim.getUnit());
        row.setScope(MERCHANT);
        row.setEntityNo(merchantNo);
        row.setStatus(ACTIVE);
        row.setSort(900); // 排在平台值后面：平台那几档是大多数人要选的
        DataScopeContext.executeWithoutScope(() -> values.insert(row));
        return MerchantSpecAssembler.value(row);
    }

    /** 量纲维度必须有数值：没传就从文案里按维度基准单位抽（「750g」「1.5kg」），抽不出来明确告诉他要写数量 */
    private static BigDecimal quantity(PrdSpecDim dim, String label, BigDecimal given) {
        if (!QUANT.equals(dim.getValueType()) || given != null && given.signum() > 0) {
            return given;
        }
        BigDecimal parsed = SpecDimRules.parseQuantity(label, dim.getUnit());
        if (parsed == null) {
            throw BizException.of(ErrorCode.SPEC_VALUE_NEEDS_QUANTITY);
        }
        return parsed;
    }

    private static boolean same(PrdSpecValue v, String norm, BigDecimal num) {
        return norm.equals(SpecNormalizer.label(v.getLabel()))
                || MerchantSpecAssembler.aliases(v.getAliases()).stream().anyMatch(a -> norm.equals(SpecNormalizer.label(a)))
                || num != null && v.getNumericValue() != null && num.compareTo(v.getNumericValue()) == 0;
    }
}
