package ai.neargo.shop.product.service.impl;

import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdSkuBarcode;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import ai.neargo.shop.product.mapper.SkuBarcodeSqlMapper.Holder;
import ai.neargo.shop.product.policy.SkuBarcodes;
import ai.neargo.shop.product.service.SkuIdentityService;
import ai.neargo.shop.spi.product.ProductEvents;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 身份三列的批量导入导出。口径与失败模式见 {@link SkuIdentityService} 的接口注释。
 */
@Service
public class SkuIdentityServiceImpl implements SkuIdentityService {

    /** 只导本土市场那一份：AE/US 是同一个 skuNo 的另一行价格，不是另一件货 */
    /**
     * 本市场：SKU 以这个市场的那一行为准。按部署配置 {@code shop.merchant.default-market}（正式环境 TW），
     * 不写死；没配时与 {@code StoreMarkets} 一样回落 CN。手工构造（单测）时也是 CN。
     */
    private String homeMarket = "CN";

    @Value("${shop.merchant.default-market:CN}")
    void setHomeMarket(String market) {
        this.homeMarket = market.trim().toUpperCase(Locale.ROOT);
    }

    /** 预览给几行。多了他也不会逐行看，少了看不出「改的是不是我想的那些」 */
    private static final int SAMPLE_LIMIT = 20;

    private final SkuMapper skuMapper;
    private final GoodsMapper goodsMapper;
    private final OutboxEventBus events;
    private final ai.neargo.shop.product.service.InvManagedService invManaged;
    private final SkuBarcodeBook barcodes;

    public SkuIdentityServiceImpl(SkuMapper skuMapper, GoodsMapper goodsMapper,
                                  OutboxEventBus events, ai.neargo.shop.product.service.InvManagedService invManaged,
                                  SkuBarcodeBook barcodes) {
        this.barcodes = barcodes;
        this.invManaged = invManaged;
        this.skuMapper = skuMapper;
        this.goodsMapper = goodsMapper;
        this.events = events;
    }

    // ------------------------------------------------------------------ 导出

    @Override
    public String exportCsv(String merchantNo) {
        List<PrdSku> skus = skusOf(merchantNo);
        Map<String, PrdGoods> goods = goodsOf(skus);

        StringBuilder sb = new StringBuilder();
        /*
         * **BOM 不是可选项。** 没有它，Excel 会按本地代码页（简中是 GBK）读这个文件，
         * 表头「条码」「货号」直接是乱码 —— 而商家看到乱码的第一反应是「导出坏了」，
         * 不会想到是编码。多三个字节换掉一整类支持工单。
         */
        sb.append('﻿');
        sb.append(String.join(",", COL_SKU_NO, COL_GOODS, COL_SPEC, COL_BARCODE, COL_CODE, COL_UNIT))
                .append('\n');
        for (PrdSku s : skus) {
            sb.append(String.join(",",
                    q(s.getSkuNo()),
                    q(titleOf(goods, s.getGoodsNo())),
                    q(s.getOptionValues()),
                    q(s.getBarcode()),
                    q(s.getMerchantSkuCode()),
                    q(s.getSaleUnit()))).append('\n');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ 导入

    @Override
    public ImportReport plan(String merchantNo, String csv) {
        return run(merchantNo, csv, false);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public ImportReport apply(String merchantNo, String csv) {
        return run(merchantNo, csv, true);
    }

    /**
     * 试算与真写走**同一条**代码路径，只在最后一步分叉。
     *
     * <p>分成两份实现的话，「试算说会改 12 行、真导入改了 9 行」这种事迟早发生，
     * 而那会让试算这一步失去全部意义 —— 他下次就直接跳过它了。
     */
    private ImportReport run(String merchantNo, String csv, boolean write) {
        List<String[]> rows = parseCsv(csv);
        List<Problem> problems = new ArrayList<>();
        List<Change> samples = new ArrayList<>();
        if (rows.isEmpty()) {
            problems.add(new Problem(1, "文件是空的"));
            return new ImportReport(0, 0, 0, problems, samples);
        }

        Map<String, Integer> col = header(rows.get(0));
        if (!col.containsKey(COL_SKU_NO) && !col.containsKey(COL_CODE)) {
            /*
             * 两个键都没有就没法认行。这里必须**明确报错而不是跳过所有行** ——
             * 「0 行更新、0 个错误」看起来像成功。
             */
            problems.add(new Problem(1, "表头里既没有 " + COL_SKU_NO + " 也没有 " + COL_CODE
                    + "，认不出每一行对应哪个规格。请用导出的文件改，别自己新建"));
            return new ImportReport(0, 0, 0, problems, samples);
        }

        List<PrdSku> skus = skusOf(merchantNo);
        Map<String, PrdSku> bySkuNo = new HashMap<>();
        Map<String, PrdSku> byCode = new HashMap<>();
        for (PrdSku s : skus) {
            bySkuNo.put(s.getSkuNo(), s);
            if (s.getMerchantSkuCode() != null && !s.getMerchantSkuCode().isBlank()) {
                byCode.put(s.getMerchantSkuCode().trim(), s);
            }
        }
        Map<String, PrdGoods> goods = goodsOf(skus);
        Map<String, List<Holder>> barcodeHolders = holdersOf(merchantNo, rows, col);
        Map<String, Integer> barcodeTakenAt = new HashMap<>();

        // 这一份文件内部的货号占用：同一次导入里把两行写成同一个货号，也是冲突
        Map<String, Integer> codeTakenAt = new HashMap<>();
        Set<String> touched = new HashSet<>();
        List<PrdSku> toWrite = new ArrayList<>();
        List<PrdSku> changed = new ArrayList<>();
        int total = 0;
        int willSet = 0;
        int noChange = 0;

        for (int i = 1; i < rows.size(); i++) {
            String[] r = rows.get(i);
            int line = i + 1;               // 表头是第 1 行，报给他的要与 Excel 对得上
            if (isBlankRow(r)) {
                continue;                   // 尾部空行是常态，不算数据行也不算错
            }
            total++;

            String skuNo = cell(r, col, COL_SKU_NO);
            String code = cell(r, col, COL_CODE);
            PrdSku sku = null;
            if (skuNo != null && !skuNo.isBlank()) {
                sku = bySkuNo.get(skuNo.trim());
                if (sku == null) {
                    problems.add(new Problem(line, skuNo + " 不是本店的规格行"));
                    continue;
                }
            } else if (code != null && !code.isBlank() && !CLEAR.equals(code.trim())) {
                /*
                 * **货号回退。** 他从自己 ERP 导出的表只有货号，没有我们的 skuNo。
                 * 认得出就认，认不出明说 —— 这一条正是「按货号导入会把条码清空」
                 * 那个坑的解法：先把货号解析成行，再谈写什么。
                 */
                sku = byCode.get(code.trim());
                if (sku == null) {
                    problems.add(new Problem(line, "货号 " + code.trim() + " 在本店找不到对应的规格行"));
                    continue;
                }
            } else {
                problems.add(new Problem(line, "这一行既没有 " + COL_SKU_NO + " 也没有货号，认不出改哪一行"));
                continue;
            }

            if (!touched.add(sku.getSkuNo())) {
                problems.add(new Problem(line, "同一个规格行在文件里出现了不止一次"));
                continue;
            }

            String barcode = merge(cell(r, col, COL_BARCODE), sku.getBarcode(), col.containsKey(COL_BARCODE));
            String newCode = merge(code, sku.getMerchantSkuCode(), col.containsKey(COL_CODE));
            String unit = merge(cell(r, col, COL_UNIT), sku.getSaleUnit(), col.containsKey(COL_UNIT));

            // 货号是唯一键（V252），撞了就得当场说，别等数据库抛
            if (newCode != null && !newCode.equals(sku.getMerchantSkuCode())) {
                PrdSku owner = byCode.get(newCode);
                Integer dupLine = codeTakenAt.get(newCode);
                if (owner != null && !owner.getSkuNo().equals(sku.getSkuNo())) {
                    problems.add(new Problem(line, "货号 " + newCode + " 已经被本店另一个规格行占着"));
                    continue;
                }
                if (dupLine != null) {
                    problems.add(new Problem(line, "货号 " + newCode + " 与第 " + dupLine + " 行重复"));
                    continue;
                }
                codeTakenAt.put(newCode, line);
            }

            // 条码一家店里只对一件货，和绑定同一条规矩；没改的不查，存量重复不挡别的列
            if (barcode != null && !eq(barcode, sku.getBarcode())) {
                PrdGoods owner = goods.get(sku.getGoodsNo());
                String store = owner == null ? null : owner.getStoreNo();
                String self = sku.getSkuNo();
                String key = barcode.toUpperCase(Locale.ROOT);
                if (barcodeHolders.getOrDefault(key, List.of()).stream().anyMatch(h -> !self.equals(h.skuNo())
                        && SkuBarcodeBook.sameStore(store, h.storeNo()))) {
                    problems.add(new Problem(line, "条码 " + barcode + " 已经被本店另一个规格行占着"));
                    continue;
                }
                Integer dupLine = barcodeTakenAt.putIfAbsent(store + "|" + key, line);
                if (dupLine != null) {
                    problems.add(new Problem(line, "条码 " + barcode + " 与第 " + dupLine + " 行重复"));
                    continue;
                }
            }

            boolean same = eq(barcode, sku.getBarcode())
                    && eq(newCode, sku.getMerchantSkuCode())
                    && eq(unit, sku.getSaleUnit());
            if (same) {
                noChange++;
                continue;
            }

            if (samples.size() < SAMPLE_LIMIT) {
                samples.add(new Change(sku.getSkuNo(),
                        titleOf(goods, sku.getGoodsNo()), sku.getOptionValues(),
                        sku.getBarcode(), barcode,
                        sku.getMerchantSkuCode(), newCode,
                        sku.getSaleUnit(), unit));
            }
            willSet++;

            toWrite.add(identityRow(sku, barcode, newCode, unit));
            changed.add(withIdentity(sku, barcode, newCode, unit));
        }

        if (write) {
            /*
             * 逐行 updateById。**三列都声明了 updateStrategy=ALWAYS**（见 PrdSku），
             * 所以 null 会真的写成 NULL —— 这正是「清空」要的效果。
             * 反过来说：不想改的列必须在上面 merge 成「原值」，而不是留 null。
             */
            for (PrdSku row : toWrite) {
                int updated = DataScopeContext.executeWithoutScope(() -> skuMapper.updateById(row));
                if (updated != 1) throw BizException.of(ErrorCode.CONFLICT);
            }
            barcodes.follow(changed);
            /*
             * **写完要发投影事件**。这一步 2026-09-02 之前是缺的：
             * 三列写进了 prd_sku，而进销存那边的 inv_item_ref / base_uom 一个字没变 ——
             * 于是批量导入的条码永远扫不出来，货号也永远对不上，
             * 而两边各自看都正常（商品页显示新值、库存页显示旧值，都不报错）。
             *
             * 与建品那条链共用同一个事件（ProductEvents.SkuUpserted）——
             * 另造一个「身份三列变了」的事件，消费方就要认两种，而它们投的是同一份东西。
             */
            // 投影事件要整行（skuNo、商品号、规格）：toWrite 只是写库用的半行，skuNo 都没有
            publishUpserted(merchantNo, changed);
        }
        return new ImportReport(total, willSet, noChange, problems, samples);
    }

    // ------------------------------------------------------------------ 单件的条码

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void bindBarcode(String merchantNo, BarcodeBinding binding) {
        String code = binding.barcode().trim();
        PrdSku sku = homeSku(merchantNo, binding.skuNo());
        PrdGoods owner = goodsOf(List.of(sku)).get(sku.getGoodsNo());
        String store = owner == null ? null : owner.getStoreNo();
        // 本店另一件货占着这个码 —— 一个码指向两件货的话，扫出来该给哪一件没有答案
        boolean taken = barcodes.holders(merchantNo, List.of(code)).stream()
                .anyMatch(h -> !sku.getSkuNo().equals(h.skuNo()) && SkuBarcodeBook.sameStore(store, h.storeNo()));
        if (taken) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        boolean primary = binding.asPrimary();
        barcodes.put(sku, code, binding.barcodeType(), binding.level(), binding.quantity(), primary);
        if (primary) {
            changeMain(merchantNo, sku, code);
        } else if (SkuBarcodeBook.sameCode(code, sku.getBarcode())) {
            changeMain(merchantNo, sku, null);      // 原来是主码，这次改成了箱码或副码
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void unbindBarcode(String merchantNo, String skuNo, String barcode) {
        PrdSku sku = homeSku(merchantNo, skuNo);
        PrdSkuBarcode row = activeCode(skuNo, barcode);
        if (row == null) {
            return;     // 已经不在用：重试算成功，与绑定同一口径
        }
        boolean main = SkuBarcodeBook.on(row.getIsPrimary());
        barcodes.disable(row);
        if (main) {
            changeMain(merchantNo, sku, null);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void setPrimaryBarcode(String merchantNo, String skuNo, String barcode) {
        PrdSku sku = homeSku(merchantNo, skuNo);
        PrdSkuBarcode row = activeCode(skuNo, barcode);
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (!SkuBarcodes.UNIT.equals(row.getPackLevel())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);   // 库存投影与价签都按一件算，箱码当不了主码
        }
        barcodes.put(sku, row.getBarcode(), row.getBarcodeType(), row.getPackLevel(), row.getPackQty(), true);
        changeMain(merchantNo, sku, row.getBarcode());
    }

    @Override
    public List<BarcodeVO> barcodes(String merchantNo, String skuNo) {
        homeSku(merchantNo, skuNo);
        return barcodes.active(skuNo).stream().map(b -> new BarcodeVO(b.getBarcode(), b.getBarcodeType(),
                b.getPackLevel(), b.getPackQty(), SkuBarcodeBook.on(b.getIsPrimary()))).toList();
    }

    /** 条码簿已经写好，把 SKU 上的主条码跟上，并告诉进销存 */
    private void changeMain(String merchantNo, PrdSku sku, String code) {
        if (eq(code, sku.getBarcode())) {
            return;
        }
        PrdSku row = identityRow(sku, code, sku.getMerchantSkuCode(), sku.getSaleUnit());
        int updated = DataScopeContext.executeWithoutScope(() -> skuMapper.updateById(row));
        if (updated != 1) throw BizException.of(ErrorCode.CONFLICT);
        barcodes.mirror(sku, code);
        publishUpserted(merchantNo, List.of(withIdentity(sku, code, sku.getMerchantSkuCode(), sku.getSaleUnit())));
    }

    private PrdSkuBarcode activeCode(String skuNo, String barcode) {
        String code = barcode.trim();
        return barcodes.active(skuNo).stream().filter(b -> SkuBarcodeBook.sameCode(code, b.getBarcode()))
                .findFirst().orElse(null);
    }

    /**
     * 发投影事件，让进销存那边的 {@code inv_item_ref} 跟上。
     *
     * <p><b>它依赖 outbox 投递任务真的在跑</b> —— 2026-09-02 查实那个任务在生产上
     * 一次都没跑过（见 {@code InventoryJobHandlers}）。任务没开的话，
     * 这里发出去的事件会堆在 {@code sys_outbox} 里，而「第二次扫同一件直接命中」
     * 这条承诺不成立。
     */
    private void publishUpserted(String merchantNo, List<PrdSku> rows) {
        Map<String, PrdGoods> goods = goodsOf(rows);
        Set<String> managed = invManaged.managedSkus(rows.stream().map(PrdSku::getSkuNo).toList());
        for (PrdSku row : rows) {
            if (row.getSkuNo() == null) {
                continue;
            }
            events.publish(new ProductEvents.SkuUpserted(
                    row.getSkuNo(), merchantNo, row.getGoodsNo(),
                    titleOf(goods, row.getGoodsNo()),
                    row.getSpec(), row.getBarcode(), row.getMerchantSkuCode(), row.getSaleUnit(),
                    managed.contains(row.getSkuNo())));
        }
    }

    // ------------------------------------------------------------------ 取数

    /**
     * 写身份三列用的半行。prd_sku 上 updateStrategy=ALWAYS 的不止这三列 ——
     * 划线价、成本价、标称克重也是（为了能有意清空），留 null 就会被 updateById 写成 NULL。
     * 所以这三列一律回填读到的原值：商家只是绑个码，价格不能跟着没了。
     */
    private static PrdSku identityRow(PrdSku current, String barcode, String code, String unit) {
        if (current.getVersion() == null) throw BizException.of(ErrorCode.CONFLICT);
        PrdSku row = new PrdSku();
        row.setId(current.getId());
        row.setVersion(current.getVersion());
        row.setBarcode(barcode);
        row.setMerchantSkuCode(code);
        row.setSaleUnit(unit);
        row.setOriginPrice(current.getOriginPrice());
        row.setCostPrice(current.getCostPrice());
        row.setNominalGram(current.getNominalGram());
        return row;
    }

    /** 读到的整行换上新的三列，给投影事件用（不写库） */
    private static PrdSku withIdentity(PrdSku current, String barcode, String code, String unit) {
        PrdSku copy = new PrdSku();
        org.springframework.beans.BeanUtils.copyProperties(current, copy);
        copy.setBarcode(barcode);
        copy.setMerchantSkuCode(code);
        copy.setSaleUnit(unit);
        return copy;
    }

    /** 自己的一个 SKU（本市场那一行）；不是自己的按不存在回 */
    private PrdSku homeSku(String merchantNo, String skuNo) {
        return DataScopeContext.executeWithoutScope(() -> skuMapper.selectList(Wrappers.<PrdSku>lambdaQuery()
                        .eq(PrdSku::getEntityNo, merchantNo).eq(PrdSku::getMarket, homeMarket).eq(PrdSku::getSkuNo, skuNo)))
                .stream().findFirst().orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    /** 文件里出现的条码（转大写）各被谁用着，整份只查一次 */
    private Map<String, List<Holder>> holdersOf(String merchantNo, List<String[]> rows, Map<String, Integer> col) {
        List<String> codes = rows.stream().skip(1).map(r -> cell(r, col, COL_BARCODE))
                .filter(c -> c != null && !c.isBlank() && !CLEAR.equals(c.trim())).map(String::trim).distinct().toList();
        return barcodes.holders(merchantNo, codes).stream()
                .collect(Collectors.groupingBy(h -> h.barcode().toUpperCase(Locale.ROOT)));
    }

    private List<PrdSku> skusOf(String merchantNo) {
        if (merchantNo == null || merchantNo.isBlank()) {
            return List.of();
        }
        // 带域表：B 端直查读写都要绕过数据域，否则 SELECT 空、UPDATE 静默 0 行
        return DataScopeContext.executeWithoutScope(() ->
                skuMapper.selectList(Wrappers.<PrdSku>lambdaQuery()
                        .eq(PrdSku::getEntityNo, merchantNo)
                        .eq(PrdSku::getMarket, homeMarket)
                        .orderByAsc(PrdSku::getGoodsNo)
                        .orderByAsc(PrdSku::getId)));
    }

    private Map<String, PrdGoods> goodsOf(List<PrdSku> skus) {
        List<String> goodsNos = skus.stream().map(PrdSku::getGoodsNo).filter(java.util.Objects::nonNull).distinct().toList();
        if (goodsNos.isEmpty()) {
            return Map.of();
        }
        return DataScopeContext.executeWithoutScope(() -> goodsMapper.selectList(Wrappers.<PrdGoods>lambdaQuery()
                        .in(PrdGoods::getGoodsNo, goodsNos)))
                .stream().collect(Collectors.toMap(PrdGoods::getGoodsNo, g -> g, (x, y) -> x));
    }

    private static String titleOf(Map<String, PrdGoods> goods, String goodsNo) {
        PrdGoods g = goods.get(goodsNo);
        return g == null || g.getTitle() == null ? "" : g.getTitle();
    }

    // ------------------------------------------------------------------ CSV

    /**
     * 合并一个格子与库里的现值。**这三行就是整个功能的安全边界**：
     *
     * <ul>
     *   <li>整列不在表头 → 原值（他删了这一列，就是不想动）</li>
     *   <li>格子是空的 → 原值（ERP 导出的表天生有空列）</li>
     *   <li>格子写着 {@code -} → {@code null}（显式清空）</li>
     * </ul>
     */
    private static String merge(String cell, String current, boolean columnPresent) {
        if (!columnPresent || cell == null) {
            return current;
        }
        String v = cell.trim();
        if (v.isEmpty()) {
            return current;
        }
        return CLEAR.equals(v) ? null : v;
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static String cell(String[] row, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        return i == null || i >= row.length ? null : row[i];
    }

    private static boolean isBlankRow(String[] row) {
        for (String c : row) {
            if (c != null && !c.isBlank()) {
                return false;
            }
        }
        return true;
    }

    /** 表头 → 列名到下标。大小写与前后空格都不计较，Excel 里手抖很常见 */
    private static Map<String, Integer> header(String[] row) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < row.length; i++) {
            String h = row[i] == null ? "" : row[i].trim();
            if (h.isEmpty()) {
                continue;
            }
            for (String known : List.of(COL_SKU_NO, COL_GOODS, COL_SPEC, COL_BARCODE, COL_CODE, COL_UNIT)) {
                if (known.equalsIgnoreCase(h)) {
                    out.putIfAbsent(known, i);
                }
            }
        }
        return out;
    }

    /**
     * 够用的 CSV 解析：双引号包裹、引号内的逗号与换行、{@code ""} 转义。
     *
     * <p>不引第三方库：这里要读的是六列纯文本，而 commons-csv 会把一个
     * 「导入个商品编码」的功能变成一次依赖评审。
     */
    static List<String[]> parseCsv(String text) {
        List<String[]> rows = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return rows;
        }
        if (text.charAt(0) == '﻿') {
            text = text.substring(1);       // 他导出去改完再传回来，BOM 还在
        }
        List<String> cur = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuote = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuote) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        sb.append('"');
                        i++;
                    } else {
                        inQuote = false;
                    }
                } else {
                    sb.append(c);
                }
                continue;
            }
            switch (c) {
                case '"' -> inQuote = true;
                case ',' -> {
                    cur.add(sb.toString());
                    sb.setLength(0);
                }
                case '\r' -> { /* \r\n 与 \n 都收 */ }
                case '\n' -> {
                    cur.add(sb.toString());
                    sb.setLength(0);
                    rows.add(cur.toArray(new String[0]));
                    cur = new ArrayList<>();
                }
                default -> sb.append(c);
            }
        }
        if (sb.length() > 0 || !cur.isEmpty()) {
            cur.add(sb.toString());
            rows.add(cur.toArray(new String[0]));
        }
        return rows;
    }

    /** 写一个格子：含逗号/引号/换行就包起来 */
    private static String q(String v) {
        if (v == null) {
            return "";
        }
        if (v.indexOf(',') < 0 && v.indexOf('"') < 0 && v.indexOf('\n') < 0) {
            return v;
        }
        return '"' + v.replace("\"", "\"\"") + '"';
    }
}
