package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.StandardGoodsStates.ACTIVE;
import static ai.neargo.shop.product.policy.StandardGoodsStates.ARCHIVED;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.assembler.StandardGoodsAssembler;
import ai.neargo.shop.product.dto.SpuStdVO;
import ai.neargo.shop.product.service.CategoryService;
import ai.neargo.shop.product.service.MerchantGoodsService;
import ai.neargo.shop.product.service.StandardGoodsAdminService;
import ai.neargo.shop.store.entity.PrdStandardGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.StandardGoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 平台标准品维护，读写门店交易库生成的 {@link StandardGoodsMapper}（重构方案 S1 商品读取）。 */
@Service
public class StandardGoodsAdminServiceImpl implements StandardGoodsAdminService {

    /** 一次批量改状态的上限：一页最多 50，200 已经很宽；不设上限一个手搓请求能翻掉几百家店共用的主数据 */
    private static final int BULK_LIMIT = 200;

    private final StandardGoodsMapper mapper;
    private final CategoryService categories;
    private final StandardGoodsAssembler assembler;

    public StandardGoodsAdminServiceImpl(StandardGoodsMapper mapper, CategoryService categories,
                                         StandardGoodsAssembler assembler) {
        this.mapper = mapper;
        this.categories = categories;
        this.assembler = assembler;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public SpuStdVO save(SaveCommand cmd) {
        if (cmd.title() == null || cmd.title().isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 类目必填且真实存在：标准品的形态由它派生，商家取用后类目不可改，挂着无效类目会让每个引用者保存时失败
        if (cmd.categoryNo() == null || cmd.categoryNo().isBlank() || categories.categoryTypeOf(cmd.categoryNo()) == null) {
            throw BizException.of(ErrorCode.CATEGORY_NOT_FOUND);
        }
        requireCodes(cmd.specGroups());
        boolean isNew = cmd.stdNo() == null || cmd.stdNo().isBlank();
        PrdStandardGoods t = isNew ? newRow() : requireRow(cmd.stdNo());
        t.setCategoryNo(cmd.categoryNo());
        t.setTitle(cmd.title().trim());
        t.setTitleI18n(assembler.map(cmd.titleI18n()));
        t.setSubtitle(cmd.subtitle());
        t.setCover(cmd.cover());
        t.setImages(assembler.write(cmd.images()));
        t.setSpecGroups(assembler.specGroups(cmd.specGroups()));
        t.setKeywords(cmd.keywords());
        updated(DataScopeContext.executeWithoutScope(() -> isNew ? mapper.insert(t) : mapper.updateById(t)));
        return assembler.vos(List.of(t)).get(0);
    }

    /** 不检查是否有商品在引用：std_no 是溯源不是外键，归档只是「以后别再从这条建品」，已建的商品照常 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public SpuStdVO archive(String stdNo) {
        return setStatus(requireRow(stdNo), ARCHIVED);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public SpuStdVO unarchive(String stdNo) {
        return setStatus(requireRow(stdNo), ACTIVE);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public int bulkStatus(List<String> stdNos, String status) {
        if (stdNos == null || stdNos.isEmpty()) {
            return 0;
        }
        if (!ACTIVE.equals(status) && !ARCHIVED.equals(status)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<String> ids = stdNos.stream().filter(s -> s != null && !s.isBlank()).distinct().toList();
        if (ids.size() > BULK_LIMIT) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<PrdStandardGoods> rows = DataScopeContext.executeWithoutScope(() -> mapper.selectList(
                Wrappers.<PrdStandardGoods>lambdaQuery().in(PrdStandardGoods::getStdNo, ids)
                        .ne(PrdStandardGoods::getStatus, status)));
        for (PrdStandardGoods row : rows) {
            row.setStatus(status);
            updated(DataScopeContext.executeWithoutScope(() -> mapper.updateById(row)));
        }
        return rows.size();
    }

    /**
     * 每个规格选项都必须带 code，组内不重复：没有 code，「500g」「五百克」「0.5kg」永远聚合不到一起，
     * 标准品就与商家手输没有区别。单规格标准品（没有规格组）合法。
     */
    private static void requireCodes(List<MerchantGoodsService.SpecGroup> groups) {
        for (var g : groups == null ? List.<MerchantGoodsService.SpecGroup>of() : groups) {
            List<String> options = g.options() == null ? List.of() : g.options();
            List<String> codes = g.optionCodes() == null ? List.of() : g.optionCodes();
            if (options.isEmpty() || codes.size() != options.size()) {
                throw BizException.of(ErrorCode.SPEC_TEMPLATE_CODE_REQUIRED);
            }
            Set<String> seen = new LinkedHashSet<>();
            for (String c : codes) {
                if (c == null || c.isBlank()) {
                    throw BizException.of(ErrorCode.SPEC_TEMPLATE_CODE_REQUIRED);
                }
                if (!seen.add(c.trim())) {
                    throw BizException.of(ErrorCode.SPEC_TEMPLATE_DUPLICATE);
                }
            }
        }
    }

    private SpuStdVO setStatus(PrdStandardGoods t, String status) {
        t.setStatus(status);
        updated(DataScopeContext.executeWithoutScope(() -> mapper.updateById(t)));
        return assembler.vos(List.of(t)).get(0);
    }

    /** 带版本号的更新没碰到行 = 别人先改了：报冲突（批量时整批回滚） */
    private static void updated(int rows) {
        if (rows == 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static PrdStandardGoods newRow() {
        PrdStandardGoods t = new PrdStandardGoods();
        t.setStdNo(BizKey.next(BizKey.SPU_STD));
        t.setStatus(ACTIVE);
        t.setRefCount(0);
        return t;
    }

    private PrdStandardGoods requireRow(String stdNo) {
        PrdStandardGoods t = stdNo == null || stdNo.isBlank() ? null : DataScopeContext.executeWithoutScope(() ->
                mapper.selectOne(Wrappers.<PrdStandardGoods>lambdaQuery().eq(PrdStandardGoods::getStdNo, stdNo).last("limit 1")));
        if (t == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return t;
    }
}
