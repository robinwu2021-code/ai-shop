package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.SpecDimRules.ACTIVE;
import static ai.neargo.shop.product.policy.SpecDimRules.ARCHIVED;
import static ai.neargo.shop.product.policy.SpecDimRules.BANNED_DIM_NAMES;
import static ai.neargo.shop.product.policy.SpecDimRules.ENUM;
import static ai.neargo.shop.product.policy.SpecDimRules.MERCHANT;
import static ai.neargo.shop.product.policy.SpecDimRules.MERCHANT_DIM_LIMIT;
import static ai.neargo.shop.product.policy.SpecDimRules.MERCHANT_VALUE_LIMIT;
import static ai.neargo.shop.product.policy.SpecDimRules.PLATFORM;
import static ai.neargo.shop.product.policy.SpecDimRules.PROP;
import static ai.neargo.shop.product.policy.SpecDimRules.SALE;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.SpecNormalizer;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.assembler.MerchantSpecAssembler;
import ai.neargo.shop.product.service.MerchantSpecDimService;
import ai.neargo.shop.product.service.SpecLibraryService.MerchantDimVO;
import ai.neargo.shop.product.service.SpecLibraryService.SpecDimVO;
import ai.neargo.shop.product.service.SpecLibraryService.SpecValueVO;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecValue;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 商家自建规格维度，读写门店交易库生成的 Mapper（重构方案 S1 规格库）。 */
@Service
public class MerchantSpecDimServiceImpl implements MerchantSpecDimService {

    private final SpecDimMapper dims;
    private final SpecValueMapper values;
    private final MerchantSpecReader reader;

    public MerchantSpecDimServiceImpl(SpecDimMapper dims, SpecValueMapper values, MerchantSpecReader reader) {
        this.dims = dims;
        this.values = values;
        this.reader = reader;
    }

    @Override
    public List<MerchantDimVO> myDims(String merchantNo) {
        List<PrdSpecDim> mine = DataScopeContext.executeWithoutScope(() -> dims.selectList(Wrappers.<PrdSpecDim>lambdaQuery()
                .eq(PrdSpecDim::getScope, MERCHANT)
                .eq(PrdSpecDim::getEntityNo, merchantNo)
                .orderByAsc(PrdSpecDim::getId)));
        if (mine.isEmpty()) {
            return List.of();
        }
        int active = (int) mine.stream().filter(d -> ACTIVE.equals(d.getStatus())).count();
        Map<String, Integer> used = reader.usageByDimName(merchantNo);
        Map<String, List<PrdSpecValue>> values = reader.valuesOf(merchantNo, mine.stream().map(PrdSpecDim::getDimNo).toList());
        List<MerchantDimVO> out = new ArrayList<>();
        for (PrdSpecDim d : mine) {
            List<SpecValueVO> vs = values.getOrDefault(d.getDimNo(), List.of()).stream().map(MerchantSpecAssembler::value).toList();
            out.add(new MerchantDimVO(d.getDimNo(), d.getName(), vs.size(), used.getOrDefault(d.getName(), 0),
                    d.getStatus(), active, MERCHANT_DIM_LIMIT, MERCHANT_VALUE_LIMIT, vs));
        }
        return out;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public SpecDimVO add(String merchantNo, String name, List<String> labels, String usageType) {
        String norm = dimName(name);
        Long active = DataScopeContext.executeWithoutScope(() -> dims.selectCount(Wrappers.<PrdSpecDim>lambdaQuery()
                .eq(PrdSpecDim::getScope, MERCHANT)
                .eq(PrdSpecDim::getEntityNo, merchantNo)
                .eq(PrdSpecDim::getStatus, ACTIVE)));
        if (active != null && active >= MERCHANT_DIM_LIMIT) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 与平台维度重名用平台的：他要的是「按这个维度分规格」，自建一个只会让货从聚合里掉出去
        PrdSpecDim platform = reader.activeByName(PLATFORM, null, norm);
        if (platform != null) {
            return MerchantSpecAssembler.dim(platform, List.of());
        }
        // 与自己已建的重名也复用：两个同名维度并排出现在建品页，他分不出该选哪个
        PrdSpecDim self = reader.activeByName(MERCHANT, merchantNo, norm);
        if (self != null) {
            return MerchantSpecAssembler.dim(self, valuesOf(merchantNo, self.getDimNo()));
        }
        String suffix = BizKey.next(BizKey.SPEC_TEMPLATE);
        PrdSpecDim dim = new PrdSpecDim();
        dim.setDimNo("SD_M_" + suffix);
        dim.setCode("M" + suffix);
        dim.setName(norm);
        dim.setValueType(ENUM); // 自建维度一律枚举：量纲与单位是建模问题，不推给正在录商品的人
        dim.setUsageType(PROP.equals(usageType) ? PROP : SALE);
        dim.setUniversal(0);
        dim.setScope(MERCHANT);
        dim.setEntityNo(merchantNo);
        dim.setSort(900);
        dim.setStatus(ACTIVE);
        DataScopeContext.executeWithoutScope(() -> dims.insert(dim));
        return MerchantSpecAssembler.dim(dim, insertValues(merchantNo, dim.getDimNo(), suffix, labels));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public SpecDimVO rename(String merchantNo, String dimNo, String name) {
        PrdSpecDim dim = reader.requireMine(merchantNo, dimNo);
        String norm = dimName(name);
        // 改成与平台维度同名不给改：换了名字仍是自建维度，默默改掉会让他以为能跨店聚合
        if (reader.activeByName(PLATFORM, null, norm) != null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        dim.setName(norm);
        updated(DataScopeContext.executeWithoutScope(() -> dims.updateById(dim)));
        return MerchantSpecAssembler.dim(dim, List.of());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public SpecDimVO archive(String merchantNo, String dimNo, boolean archived) {
        PrdSpecDim dim = reader.requireMine(merchantNo, dimNo);
        if (archived) {
            reader.requireDimNotInUse(dimNo);
        }
        dim.setStatus(archived ? ARCHIVED : ACTIVE);
        updated(DataScopeContext.executeWithoutScope(() -> dims.updateById(dim)));
        return MerchantSpecAssembler.dim(dim, List.of());
    }

    /** 带版本号的更新没碰到行 = 别人先改了：报冲突，不把没生效的结果当成功返回 */
    private static void updated(int rows) {
        if (rows == 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static String dimName(String raw) {
        String norm = SpecNormalizer.label(raw);
        if (norm == null || norm.isBlank() || BANNED_DIM_NAMES.contains(norm)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return norm;
    }

    private List<SpecValueVO> valuesOf(String merchantNo, String dimNo) {
        return reader.valuesOf(merchantNo, dimNo).stream().map(MerchantSpecAssembler::value).toList();
    }

    private List<SpecValueVO> insertValues(String merchantNo, String dimNo, String suffix, List<String> labels) {
        List<SpecValueVO> out = new ArrayList<>();
        int i = 0;
        for (String label : labels == null ? List.<String>of() : labels) {
            String vl = SpecNormalizer.label(label);
            if (vl == null || vl.isBlank()) {
                continue;
            }
            i += 10;
            PrdSpecValue v = new PrdSpecValue();
            v.setValueNo("SV_M" + suffix + "_" + i);
            v.setDimNo(dimNo);
            v.setCode("M" + i);
            v.setLabel(vl);
            v.setScope(MERCHANT);
            v.setEntityNo(merchantNo);
            v.setSort(i);
            v.setStatus(ACTIVE);
            DataScopeContext.executeWithoutScope(() -> values.insert(v));
            out.add(MerchantSpecAssembler.value(v));
        }
        return out;
    }
}
