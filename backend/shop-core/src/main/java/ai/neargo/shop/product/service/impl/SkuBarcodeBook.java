package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.mapper.SkuBarcodeSqlMapper;
import ai.neargo.shop.product.mapper.SkuBarcodeSqlMapper.Holder;
import ai.neargo.shop.product.policy.SkuBarcodes;
import ai.neargo.shop.product.service.SkuIdentityService.BarcodeVO;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdSkuBarcode;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuBarcodeMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * SKU 的条码簿：{@code prd_sku_barcode} 是事实，只在这里写；{@code prd_sku.barcode} 只存在用主码
 * （TDD-按码找商品 §2.2）。写了 SKU 上那一列的地方，写完都要调这里，两处才不会各说各的。
 */
@Component
public class SkuBarcodeBook {

    private static final String TENANT = "MAIN";

    private final SkuBarcodeMapper barcodes;
    private final SkuBarcodeSqlMapper sql;
    private final SkuMapper skus;

    public SkuBarcodeBook(SkuBarcodeMapper barcodes, SkuBarcodeSqlMapper sql, SkuMapper skus) {
        this.barcodes = barcodes;
        this.sql = sql;
        this.skus = skus;
    }

    /** 一个 SKU 要把主码改成什么。skuNo 空 = 还没建出来；barcode 空 = 清掉 */
    public record Wanted(String skuNo, String barcode) {
    }

    /** 这些码在本主体里各被哪些 SKU 用着 */
    public List<Holder> holders(String entityNo, Collection<String> codes) {
        return codes.isEmpty() ? List.of() : scoped(() -> sql.holders(entityNo, codes));
    }

    /** 同一家店；没有归属门店的商品每家店都看得到，和谁都算同店 */
    public static boolean sameStore(String a, String b) {
        return a == null || b == null || a.equals(b);
    }

    /** 库里按不分大小写比较，这里也一样 */
    public static boolean sameCode(String a, String b) {
        return a == null ? b == null : a.equalsIgnoreCase(b);
    }

    /**
     * 保存一件商品之前或之后查重：一家店里一个码只对一件商品。只看改了的码 —— 存量里已经重复的，改标题不该被挡。
     * wanted 是这件商品提交的全部 SKU，码在它们之间互换是允许的。
     */
    public void requireFree(String entityNo, String storeNo, String goodsNo, List<Wanted> wanted) {
        Map<String, PrdSkuBarcode> primaries = primaries(wanted.stream().map(Wanted::skuNo).filter(Objects::nonNull).toList());
        List<Wanted> changed = wanted.stream().filter(w -> w.barcode() != null
                && !sameCode(w.barcode(), codeOf(primaries.get(w.skuNo())))).toList();
        List<Holder> holders = holders(entityNo, changed.stream().map(Wanted::barcode).toList());
        for (Wanted w : changed) {
            boolean twice = wanted.stream().filter(o -> sameCode(o.barcode(), w.barcode())).count() > 1;
            boolean held = holders.stream().anyMatch(h -> sameCode(h.barcode(), w.barcode())
                    && !h.skuNo().equals(w.skuNo()) && sameStore(h.storeNo(), storeNo)
                    // 本商品别的规格的主码由 wanted 说了算（可能正要换掉），副码不会跟着动
                    && !(h.goodsNo().equals(goodsNo) && on(h.isPrimary())));
            if (twice || held) {
                throw BizException.of(ErrorCode.GOODS_BARCODE_TAKEN, w.barcode());
            }
        }
    }

    /**
     * SKU 行上的条码写完之后跟上：改了就停用旧主码、立新主码（改正，不是多一个码），清了就只停用。
     * 先停完再立，同一次保存里两个规格互换码才不会撞。rows 是本市场的行。
     */
    public void follow(List<PrdSku> rows) {
        Map<String, PrdSkuBarcode> primaries = primaries(rows.stream().map(PrdSku::getSkuNo).toList());
        List<PrdSku> changed = rows.stream()
                .filter(r -> !Objects.equals(r.getBarcode(), codeOf(primaries.get(r.getSkuNo())))).toList();
        changed.stream().map(r -> primaries.get(r.getSkuNo())).filter(Objects::nonNull).forEach(this::disable);
        for (PrdSku row : changed) {
            if (row.getBarcode() != null) {
                put(row, row.getBarcode(), null, SkuBarcodes.UNIT, BigDecimal.ONE, true);
            }
            mirror(row, row.getBarcode());
        }
    }

    /** 记一个在用的码；同一个 SKU 再绑同一个码是改那一行。设为主码时原来的主码降为副码。 */
    public void put(PrdSku sku, String code, String type, String packLevel, BigDecimal packQty, boolean primary) {
        if (primary) {
            scoped(() -> barcodes.update(null, Wrappers.<PrdSkuBarcode>lambdaUpdate()
                    .set(PrdSkuBarcode::getIsPrimary, 0).setSql("version=version+1")
                    .eq(PrdSkuBarcode::getSkuNo, sku.getSkuNo()).eq(PrdSkuBarcode::getIsPrimary, 1)
                    .ne(PrdSkuBarcode::getBarcode, code)));
        }
        PrdSkuBarcode found = scoped(() -> barcodes.selectOne(ofSku(sku.getSkuNo()).eq(PrdSkuBarcode::getBarcode, code)));
        PrdSkuBarcode row = found == null ? new PrdSkuBarcode() : found;
        if (found == null) {
            row.setTenantNo(TENANT);
            row.setEntityNo(sku.getEntityNo());
            row.setGoodsNo(sku.getGoodsNo());
            row.setSkuNo(sku.getSkuNo());
            row.setSource(SkuBarcodes.SOURCE_MANUAL);
        }
        row.setBarcode(code);
        if (type != null) {
            row.setBarcodeType(type);
        }
        row.setPackLevel(packLevel);
        row.setPackQty(packQty);
        row.setIsPrimary(primary ? 1 : 0);
        row.setStatus(SkuBarcodes.ACTIVE);
        written(scoped(() -> found == null ? barcodes.insert(row) : barcodes.updateById(row)));
    }

    /** 停用一个码，行留着，重新绑定时接着用 */
    public void disable(PrdSkuBarcode row) {
        row.setIsPrimary(0);
        row.setStatus(SkuBarcodes.DISABLED);
        written(scoped(() -> barcodes.updateById(row)));
    }

    /** 本市场行写完主码后，把别的市场行带上：商品页取的是各市场行里第一个非空的，留着旧码会显示出来 */
    public void mirror(PrdSku homeRow, String code) {
        scoped(() -> skus.update(null, Wrappers.<PrdSku>lambdaUpdate()
                .set(PrdSku::getBarcode, code).setSql("version=version+1")
                .eq(PrdSku::getSkuNo, homeRow.getSkuNo()).ne(PrdSku::getId, homeRow.getId())
                .and(code == null, x -> x.isNotNull(PrdSku::getBarcode))
                .and(code != null, x -> x.isNull(PrdSku::getBarcode).or().ne(PrdSku::getBarcode, code))));
    }

    /** 一个 SKU 在用的码，主码在前 */
    public List<PrdSkuBarcode> active(String skuNo) {
        return scoped(() -> barcodes.selectList(ofSku(skuNo).eq(PrdSkuBarcode::getStatus, SkuBarcodes.ACTIVE)
                .orderByDesc(PrdSkuBarcode::getIsPrimary).orderByAsc(PrdSkuBarcode::getId)));
    }

    /** 整页 SKU 在用的码，SKU 号 → 码，主码在前；没有码的 SKU 不在里面。一次查完 */
    public Map<String, List<BarcodeVO>> active(Collection<String> skuNos) {
        return skuNos.isEmpty() ? Map.of() : scoped(() -> barcodes.selectList(Wrappers.<PrdSkuBarcode>lambdaQuery()
                .in(PrdSkuBarcode::getSkuNo, skuNos).eq(PrdSkuBarcode::getStatus, SkuBarcodes.ACTIVE)
                .orderByDesc(PrdSkuBarcode::getIsPrimary).orderByAsc(PrdSkuBarcode::getId))).stream()
                .collect(Collectors.groupingBy(PrdSkuBarcode::getSkuNo,
                        Collectors.mapping(SkuBarcodeBook::view, Collectors.toList())));
    }

    static BarcodeVO view(PrdSkuBarcode b) {
        return new BarcodeVO(b.getBarcode(), b.getBarcodeType(), b.getPackLevel(), b.getPackQty(), on(b.getIsPrimary()));
    }

    private Map<String, PrdSkuBarcode> primaries(List<String> skuNos) {
        return skuNos.isEmpty() ? Map.of() : scoped(() -> barcodes.selectList(Wrappers.<PrdSkuBarcode>lambdaQuery()
                .in(PrdSkuBarcode::getSkuNo, skuNos).eq(PrdSkuBarcode::getIsPrimary, 1)
                .eq(PrdSkuBarcode::getStatus, SkuBarcodes.ACTIVE))).stream()
                .collect(Collectors.toMap(PrdSkuBarcode::getSkuNo, Function.identity(), (a, b) -> a));
    }

    private static LambdaQueryWrapper<PrdSkuBarcode> ofSku(String skuNo) {
        return Wrappers.<PrdSkuBarcode>lambdaQuery().eq(PrdSkuBarcode::getSkuNo, skuNo);
    }

    private static String codeOf(PrdSkuBarcode row) {
        return row == null ? null : row.getBarcode();
    }

    static boolean on(Integer flag) {
        return Integer.valueOf(1).equals(flag);
    }

    private static void written(int rows) {
        if (rows != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static <T> T scoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action);
    }
}
