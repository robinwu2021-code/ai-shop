package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.dto.SpecTemplateVO;
import ai.neargo.shop.product.policy.SpecUsages;
import ai.neargo.shop.product.service.MerchantSpecValueService;
import ai.neargo.shop.product.service.SpecLibraryService;
import ai.neargo.shop.product.service.SpecLibraryService.BindingCommand;
import ai.neargo.shop.product.service.SpecLibraryService.OverrideCommand;
import ai.neargo.shop.product.service.SpecLibraryService.SaveDimCommand;
import ai.neargo.shop.product.service.SpecLibraryService.SaveValueCommand;
import ai.neargo.shop.product.service.SpecLibraryService.ValueOverrideCommand;
import ai.neargo.shop.store.entity.PrdCategory;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecUsage;
import ai.neargo.shop.store.entity.PrdSpecValue;
import ai.neargo.shop.store.mapper.GoodsMappers.CategoryMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecDimMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecUsageMapper;
import ai.neargo.shop.store.mapper.SpecMappers.SpecValueMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * 规格库只认平台预设与商家自建（X36）。
 *
 * <p>餐饮的选项组、加料、套餐也存在 {@code prd_spec_dim / prd_spec_value}，只靠 scope 区分。
 * 规格库的入口按编号取行，漏看 scope 就能改到餐饮的行，所以每个入口都拿餐饮编号走一遍，当不存在处理。
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SpecLibraryScopeFlowTest {

    private static final String SHOP = "E-SCOPE-A";
    private static final String OTHER = "E-SCOPE-B";
    private static final String CATEGORY = "CAT-SCOPE";

    @Autowired
    private SpecLibraryService library;
    @Autowired
    private MerchantSpecValueService merchantValues;
    @Autowired
    private SpecDimMapper dims;
    @Autowired
    private SpecValueMapper values;
    @Autowired
    private SpecUsageMapper usages;
    @Autowired
    private CategoryMapper categories;

    @ParameterizedTest
    @ValueSource(strings = {"MCH_OPTION", "MCH_MODIFIER", "MCH_BUNDLE"})
    @DisplayName("★★★ 运营按编号改维度、归档、恢复，碰不到餐饮的行")
    void opsCannotTouchFoodDims(String scope) {
        String dimNo = dim(scope, "辣度");

        missing(() -> library.saveDim(new SaveDimCommand(dimNo, dimNo, "改名" + dimNo, "ENUM", null, "SALE", true, 1)));
        missing(() -> library.archiveDim(dimNo, true));
        missing(() -> library.archiveDim(dimNo, false));

        PrdSpecDim after = readDim(dimNo);
        assertThat(after.getName()).isEqualTo("辣度");
        assertThat(after.getStatus()).isEqualTo("ACTIVE");
        assertThat(after.getScope()).isEqualTo(scope);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MCH_OPTION", "MCH_MODIFIER", "MCH_BUNDLE"})
    @DisplayName("★★★ 运营按编号改值、归档、提升、合并，碰不到餐饮的行")
    void opsCannotTouchFoodValues(String scope) {
        String foodDim = dim(scope, "辣度");
        String foodValue = value(foodDim, scope, "微辣");
        String platformDim = dim("PLATFORM", "份量" + System.nanoTime());
        String platformValue = value(platformDim, "PLATFORM", "大份");

        missing(() -> library.saveValue(new SaveValueCommand(null, foodDim, "NEW", "特辣", null, null, null, 1)));
        // 维度是平台的、取值编号却是餐饮的：按取值编号覆盖
        missing(() -> library.saveValue(
                new SaveValueCommand(foodValue, platformDim, "NEW", "特辣", null, null, null, 1)));
        missing(() -> library.archiveValue(foodValue, true));
        missing(() -> library.archiveValue(foodValue, false));
        missing(() -> library.promoteValue(foodValue));
        missing(() -> library.mergeValues(foodValue, List.of(platformValue)));
        missing(() -> library.mergeValues(platformValue, List.of(foodValue)));

        PrdSpecValue after = readValue(foodValue);
        assertThat(after.getLabel()).isEqualTo("微辣");
        assertThat(after.getStatus()).isEqualTo("ACTIVE");
        assertThat(after.getScope()).isEqualTo(scope);
        assertThat(after.getEntityNo()).isEqualTo(SHOP);
        assertThat(readValue(platformValue).getStatus()).isEqualTo("ACTIVE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MCH_OPTION", "MCH_MODIFIER", "MCH_BUNDLE"})
    @DisplayName("★★★ 商家不能往餐饮的维度下加值，不论是别家的还是自己的")
    void merchantsCannotAddValuesUnderFoodDims(String scope) {
        String foodDim = dim(scope, "辣度");

        missing(() -> merchantValues.add(OTHER, foodDim, "特辣", null));
        missing(() -> merchantValues.add(SHOP, foodDim, "特辣", null));

        assertThat(DataScopeContext.executeWithoutScope(() -> values.selectCount(
                Wrappers.<PrdSpecValue>lambdaQuery().eq(PrdSpecValue::getDimNo, foodDim)))).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"MCH_OPTION", "MCH_MODIFIER", "MCH_BUNDLE"})
    @DisplayName("★★ 餐饮的维度不会出现在建品页的规格里，也不算可用规格")
    void foodDimsAreNotOfferedAsSpecs(String scope) {
        String foodDim = dim(scope, null);
        value(foodDim, "MERCHANT", "特辣");

        // 核对归属之前就落了库的绑定：读的时候仍当它不存在
        bound(foodDim);
        assertThat(offered()).doesNotContain(foodDim);

        assertThat(library.dimUsable(foodDim)).isFalse();
        assertThat(library.valuesOfDim(SHOP, foodDim)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"MCH_OPTION", "MCH_MODIFIER", "MCH_BUNDLE"})
    @DisplayName("★★★ 绑定类目、保存本店设置：餐饮的、不存在的、不在这个维度下的编号都不收，原来的设置不动")
    void bindingsAndOverridesOnlyTakeLibraryNumbers(String scope) {
        String size = dim("PLATFORM", "份量" + System.nanoTime());
        String big = value(size, "PLATFORM", "大份");
        String other = value(dim("PLATFORM", "甜度" + System.nanoTime()), "PLATFORM", "少糖");
        String foodDim = dim(scope, "辣度");
        String foodValue = value(size, scope, "微辣");
        bind(size, big);
        override(SHOP, size, big);
        long before = usages();

        for (var bad : List.of(List.of(foodDim), List.of("SD-NONE"), List.of(size, foodValue), List.of(size, other),
                List.of(size, "SV-NONE"))) {
            String[] values = bad.subList(1, bad.size()).toArray(String[]::new);
            missing(() -> bind(bad.getFirst(), values));
            missing(() -> override(SHOP, bad.getFirst(), values));
        }

        assertThat(usages()).as("先核对再清旧的：没存成就一行都不动").isEqualTo(before);
        assertThat(offered()).contains(size);
    }

    @Test
    @DisplayName("★★ 自建的维度与取值自己照用；别家自建的不收，除非运营已把它绑进这个类目")
    void aShopUsesItsOwnNumbersNotAnothersUnlessTheCategoryHasThem() {
        String own = dim("MERCHANT", "产地" + System.nanoTime());
        String ownValue = value(own, "MERCHANT", "云南");
        override(SHOP, own, ownValue);
        assertThat(offered()).contains(own);

        missing(() -> override(OTHER, own));
        bind(own);
        override(OTHER, own);
        missing(() -> override(OTHER, own, ownValue));
    }

    @Test
    @DisplayName("★★ 商品放在子类目、规格挂在父类目：保存本店设置与读取认同一级，存完读得回来")
    void aChildCategorySavesWhereItReads() {
        String child = "CAT-CHILD-" + System.nanoTime();
        PrdCategory row = new PrdCategory();
        row.setCategoryNo(child);
        row.setParentNo(CATEGORY);
        row.setName("子类目");
        DataScopeContext.executeWithoutScope(() -> categories.insert(row));
        String kept = dim("PLATFORM", "份量" + System.nanoTime());
        String dropped = dim("PLATFORM", "甜度" + System.nanoTime());
        String shared = dim("MERCHANT", "产地" + System.nanoTime());
        String keptValue = value(kept, "PLATFORM", "大份");
        value(dropped, "PLATFORM", "少糖");
        String sharedValue = value(shared, "PLATFORM", "云南");
        Stream.of(kept, dropped, shared).forEach(this::bound);
        assertThat(offeredIn(child)).containsExactlyInAnyOrder(kept, dropped, shared);

        // shared 是别家自建、由运营绑在父类目上的：按子类目找不到绑定，就会当成不存在
        library.saveOverrides(OTHER, child, List.of(
                new OverrideCommand(kept, true, null, List.of(new ValueOverrideCommand(keptValue, true))),
                new OverrideCommand(shared, true, null, List.of(new ValueOverrideCommand(sharedValue, true)))));

        assertThat(offeredIn(child)).containsExactlyInAnyOrder(kept, shared);
    }

    private List<String> offeredIn(String category) {
        return library.templatesForCategory(OTHER, category).stream().map(SpecTemplateVO::templateNo).toList();
    }

    @Test
    @DisplayName("★★ 改取值时，它得在提交的那个维度下")
    void aValueIsOnlyEditedUnderItsOwnDimension() {
        String size = dim("PLATFORM", "份量" + System.nanoTime());
        String big = value(size, "PLATFORM", "大份");
        String sweet = dim("PLATFORM", "甜度" + System.nanoTime());

        missing(() -> library.saveValue(new SaveValueCommand(big, sweet, "BIG", "少糖", null, null, null, 1)));
        assertThat(readValue(big).getLabel()).isEqualTo("大份");
        library.saveValue(new SaveValueCommand(big, size, "BIG", "特大份", null, null, null, 1));
        assertThat(readValue(big).getLabel()).isEqualTo("特大份");
    }

    private void bind(String dimNo, String... valueNos) {
        library.saveCategoryBindings(CATEGORY,
                List.of(new BindingCommand(dimNo, "SALE", true, false, List.of(valueNos), Map.of())));
    }

    /** 测试里取值的 code 与编号相同 */
    private void override(String shop, String dimNo, String... codes) {
        library.saveOverrides(shop, CATEGORY, List.of(new OverrideCommand(dimNo, true, null,
                Stream.of(codes).map(c -> new ValueOverrideCommand(c, true)).toList())));
    }

    private void bound(String dimNo) {
        PrdSpecUsage row = new PrdSpecUsage();
        row.setScopeType(SpecUsages.CATEGORY);
        row.setScopeRef(CATEGORY);
        row.setDimNo(dimNo);
        row.setValueNo(SpecUsages.DIM_LEVEL);
        row.setUsageType("SALE");
        row.setSort(10);
        row.setStatus(SpecUsages.ACTIVE);
        DataScopeContext.executeWithoutScope(() -> usages.insert(row));
    }

    private long usages() {
        return DataScopeContext.executeWithoutScope(() -> usages.selectCount(null));
    }

    private List<String> offered() {
        return library.templatesForCategory(SHOP, CATEGORY).stream().map(SpecTemplateVO::templateNo).toList();
    }

    private static void missing(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    private String dim(String scope, String name) {
        PrdSpecDim row = new PrdSpecDim();
        row.setDimNo("DSC-" + System.nanoTime());
        row.setCode(row.getDimNo());
        row.setName(name);
        row.setValueType("ENUM");
        row.setUsageType("SALE");
        row.setScope(scope);
        row.setEntityNo("PLATFORM".equals(scope) ? null : SHOP);
        row.setStatus("ACTIVE");
        DataScopeContext.executeWithoutScope(() -> dims.insert(row));
        return row.getDimNo();
    }

    private String value(String dimNo, String scope, String label) {
        PrdSpecValue row = new PrdSpecValue();
        row.setValueNo("VSC-" + System.nanoTime());
        row.setDimNo(dimNo);
        row.setCode(row.getValueNo());
        row.setLabel(label);
        row.setScope(scope);
        row.setEntityNo("PLATFORM".equals(scope) ? null : SHOP);
        row.setStatus("ACTIVE");
        DataScopeContext.executeWithoutScope(() -> values.insert(row));
        return row.getValueNo();
    }

    private PrdSpecDim readDim(String dimNo) {
        return DataScopeContext.executeWithoutScope(() -> dims.selectOne(
                Wrappers.<PrdSpecDim>lambdaQuery().eq(PrdSpecDim::getDimNo, dimNo)));
    }

    private PrdSpecValue readValue(String valueNo) {
        return DataScopeContext.executeWithoutScope(() -> values.selectOne(
                Wrappers.<PrdSpecValue>lambdaQuery().eq(PrdSpecValue::getValueNo, valueNo)));
    }
}
