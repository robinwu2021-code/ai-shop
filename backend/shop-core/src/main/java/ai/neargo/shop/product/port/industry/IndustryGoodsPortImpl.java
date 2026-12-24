package ai.neargo.shop.product.port.industry;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.mapper.IndustryCatalogSqlMapper;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** 行业档案放商品行的 {@code industry_ext}：{@code {"profile": 行业内容, "profileVersion": 版本}}。 */
@Component
public class IndustryGoodsPortImpl implements IndustryGoodsPort {
    private static final String TENANT = "MAIN";
    private static final String PROFILE = "profile";
    private static final String VERSION = "profileVersion";

    private final GoodsMapper goods;
    private final IndustryCatalogSqlMapper sql;
    private final ObjectMapper json;
    private final CallerTransaction caller;

    public IndustryGoodsPortImpl(GoodsMapper goods, IndustryCatalogSqlMapper sql, ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager products) {
        this.goods = goods;
        this.sql = sql;
        this.json = json;
        this.caller = new CallerTransaction(products);
    }

    @Override
    public Profile profile(String entityNo, String industryCode, String goodsNo, boolean lock) {
        var row = row(entityNo, goodsNo, lock);
        return row == null || !industryCode.equals(row.getIndustryCode()) ? null : profile(row);
    }

    @Override
    public List<Profile> profiles(String entityNo, String industryCode) {
        return DataScopeContext.executeWithoutScope(() -> goods.selectList(query(entityNo)
                .eq(PrdGoods::getIndustryCode, industryCode).isNotNull(PrdGoods::getIndustryExt)
                .orderByAsc(PrdGoods::getGoodsNo))).stream()
                .map(this::profile).filter(profile -> profile != null).toList();
    }

    @Override
    public List<String> profiledGoodsNos(String entityNo, String industryCode, boolean includeDeleted) {
        return DataScopeContext.executeWithoutScope(
                () -> sql.profiledGoodsNos(entityNo, industryCode, includeDeleted));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean createProfile(String industryCode, Profile profile) {
        var row = row(profile.entityNo(), profile.goodsNo(), true);
        if (row == null || profile(row) != null) {
            return false;
        }
        return write(industryCode, row, profile.content(), profile.version());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean updateProfile(String industryCode, Profile profile) {
        var row = row(profile.entityNo(), profile.goodsNo(), true);
        if (row == null || !industryCode.equals(row.getIndustryCode())) {
            return false;
        }
        var stored = profile(row);
        return stored != null && stored.version() == profile.version()
                && write(industryCode, row, profile.content(), Math.addExact(profile.version(), 1));
    }

    private boolean write(String industryCode, PrdGoods row, String content, long version) {
        var ext = json.createObjectNode();
        if (row.getIndustryExt() != null && json.readTree(row.getIndustryExt()).isObject()) {
            json.readTree(row.getIndustryExt()).properties().forEach(e -> ext.set(e.getKey(), e.getValue()));
        }
        ext.set(PROFILE, json.readTree(content));
        ext.put(VERSION, version);
        // 只改这两列；行已锁住，不动商品自己的乐观锁版本
        return DataScopeContext.executeWithoutScope(() -> goods.update(null, Wrappers.<PrdGoods>lambdaUpdate()
                .set(PrdGoods::getIndustryCode, industryCode)
                .set(PrdGoods::getIndustryExt, json.writeValueAsString(ext))
                .eq(PrdGoods::getId, row.getId()))) == 1;
    }

    private PrdGoods row(String entityNo, String goodsNo, boolean lock) {
        var query = query(entityNo).eq(PrdGoods::getGoodsNo, goodsNo);
        query.last(lock, "FOR UPDATE");
        return caller.read(lock, () -> DataScopeContext.executeWithoutScope(() -> goods.selectOne(query)));
    }

    private static LambdaQueryWrapper<PrdGoods> query(String entityNo) {
        return Wrappers.<PrdGoods>lambdaQuery().select(PrdGoods::getId, PrdGoods::getEntityNo, PrdGoods::getGoodsNo,
                        PrdGoods::getIndustryCode, PrdGoods::getIndustryExt)
                .eq(PrdGoods::getTenantNo, TENANT).eq(PrdGoods::getEntityNo, entityNo);
    }

    private Profile profile(PrdGoods row) {
        var ext = row.getIndustryExt() == null ? null : json.readTree(row.getIndustryExt());
        if (ext == null || !ext.has(PROFILE)) {
            return null;
        }
        return new Profile(row.getEntityNo(), row.getGoodsNo(), json.writeValueAsString(ext.get(PROFILE)),
                ext.get(VERSION).asLong());
    }
}
