package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.EntityPlanMapper;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdSkuBarcode;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuBarcodeMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.support.TestPlan;
import ai.neargo.shop.support.TestStoreCategory;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 按码找商品与一个 SKU 多个条码（TDD-按码找商品 AC1–AC8）。 */
@SpringBootTest
@ActiveProfiles("test")
class SkuCodeLookupFlowTest {

    @Autowired
    private OtpStore otpStore;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private EntityPlanMapper planMapper;

    @Autowired
    private SkuMapper skuMapper;

    @Autowired
    private SkuBarcodeMapper barcodeMapper;

    @Test
    @DisplayName("AC1 主码、副码、箱码都找到同一个 SKU，箱码带回换算数量")
    void everyCodeOfASkuFindsIt() throws Exception {
        Shop shop = shop("18600740010", "多条码店");
        String sku = onSale(shop, shop.a, "矿泉水", sku("471001", null));
        ok(bind(shop, "{\"skuNo\":\"" + sku + "\",\"barcode\":\"471002\",\"primary\":false}"));
        ok(bind(shop, "{\"skuNo\":\"" + sku + "\",\"barcode\":\"1471001\",\"barcodeType\":\"ITF14\","
                + "\"packLevel\":\"CASE\",\"packQty\":24}"));

        JsonNode main = found(shop, shop.a, "471001");
        assertThat(main.get("skuNo").asString()).isEqualTo(sku);
        assertThat(main.get("primary").asBoolean()).isTrue();
        assertThat(main.get("packQty").decimalValue()).isEqualByComparingTo("1");
        assertThat(found(shop, shop.a, "471002").get("primary").asBoolean()).isFalse();
        JsonNode box = found(shop, shop.a, "1471001");
        assertThat(box.get("skuNo").asString()).isEqualTo(sku);
        assertThat(box.get("packLevel").asString()).isEqualTo("CASE");
        assertThat(box.get("barcodeType").asString()).isEqualTo("ITF14");
        assertThat(box.get("packQty").decimalValue()).isEqualByComparingTo("24");
        assertThat(codes(shop, sku)).containsExactly("471001*", "471002", "1471001");
        assertMirrored(sku, "471001");
    }

    @Test
    @DisplayName("AC2 条码、商家货号、SKU 编号共用一个入口，并说明认出的是哪一种")
    void barcodeItemCodeAndSkuNoShareOneEntry() throws Exception {
        Shop shop = shop("18600740020", "货号店");
        String sku = onSale(shop, shop.a, "有货号", sku("472001", "HX-1"));

        assertThat(found(shop, shop.a, " 472001 ").get("codeKind").asString()).isEqualTo("BARCODE");
        assertThat(found(shop, shop.a, "HX-1").get("codeKind").asString()).isEqualTo("ITEM_CODE");
        JsonNode bySku = found(shop, shop.a, sku);
        assertThat(bySku.get("codeKind").asString()).isEqualTo("SKU_NO");
        assertThat(bySku.get("packQty").decimalValue()).isEqualByComparingTo("1");
    }

    @Test
    @DisplayName("AC2 同一个 SKU 的条码与货号写成一样，只算一个")
    void theSameSkuHitTwiceIsOneMatch() throws Exception {
        Shop shop = shop("18600740021", "码货号同值店");
        onSale(shop, shop.a, "同值", sku("472101", "472101"));

        assertThat(found(shop, shop.a, "472101").get("codeKind").asString()).isEqualTo("BARCODE");
    }

    @Test
    @DisplayName("AC3 查不到、下架、对上多个各有结果码，都是正常响应")
    void missesOffShelfAndAmbiguityHaveTheirOwnOutcome() throws Exception {
        Shop shop = shop("18600740030", "三种结果店");
        String first = onSale(shop, shop.a, "甲", sku("473001", null));
        String second = onSale(shop, shop.a, "乙", sku(null, "473001"));

        JsonNode none = lookup(shop, shop.a, "no-such-code");
        assertThat(none.get("result").asString()).isEqualTo("NOT_FOUND");
        assertThat(none.get("items")).isEmpty();

        JsonNode many = lookup(shop, shop.a, "473001");
        assertThat(many.get("result").asString()).isEqualTo("MULTIPLE");
        assertThat(skuNos(many)).as("条码命中的排前面").containsExactly(first, second);

        toggle(shop, shop.a, goodsOf(second), false);
        assertThat(found(shop, shop.a, "473001").get("skuNo").asString()).as("只有一个在售就不用挑").isEqualTo(first);

        toggle(shop, shop.a, goodsOf(first), false);
        JsonNode off = lookup(shop, shop.a, "473001");
        assertThat(off.get("result").asString()).isEqualTo("NOT_SOLD_HERE");
        assertThat(skuNos(off)).containsExactly(first, second);
        assertThat(off.get("items").get(0).get("onSale").asBoolean()).isFalse();
        assertThat(off.get("items").get(0).get("status").asString()).isEqualTo("OFF_SALE");
    }

    @Test
    @DisplayName("AC4 两家店各有一件同码商品：各查各的；只有别家店有时不带商品")
    void eachStoreSeesItsOwnGoods() throws Exception {
        Shop shop = twoStores("18600740040", "两店同码");
        String inA = onSale(shop, shop.a, "A 店的水", sku("474001", null));
        String inB = onSale(shop, shop.b, "B 店的水", sku("474001", null));
        onSale(shop, shop.b, "只有 B 店有", sku("474002", null));

        assertThat(found(shop, shop.a, "474001").get("skuNo").asString()).isEqualTo(inA);
        assertThat(found(shop, shop.b, "474001").get("skuNo").asString()).isEqualTo(inB);
        JsonNode elsewhere = lookup(shop, shop.a, "474002");
        assertThat(elsewhere.get("result").asString()).isEqualTo("NOT_SOLD_HERE");
        assertThat(elsewhere.get("items")).isEmpty();
    }

    @Test
    @DisplayName("AC4 别的商家的码查不到")
    void anotherMerchantsCodeIsNotFound() throws Exception {
        Shop mine = shop("18600740041", "本商家");
        Shop other = shop("18600740042", "别的商家");
        String sku = onSale(other, other.a, "别家的货", sku("474101", null));

        assertThat(lookup(mine, mine.a, "474101").get("result").asString()).isEqualTo("NOT_FOUND");
        assertThat(lookup(mine, mine.a, sku).get("result").asString()).isEqualTo("NOT_FOUND");
        assertThat(code(bind(mine, "{\"skuNo\":\"" + sku + "\",\"barcode\":\"474102\"}")))
                .isEqualTo(ErrorCode.NOT_FOUND.code());
    }

    @Test
    @DisplayName("AC5 售价与库存和收银商品列表一致，门店价优先")
    void priceAndStockMatchTheRegisterList() throws Exception {
        Shop shop = shop("18600740050", "门店价店");
        String sku = onSale(shop, shop.a, "有门店价", sku("475001", null));
        ok(biz(shop, shop.a, post("/biz/goods/" + goodsOf(sku) + "/store-price"))
                .content("{\"skuNo\":\"" + sku + "\",\"storeNo\":\"" + shop.a + "\",\"price\":880}"));

        JsonNode item = found(shop, shop.a, "475001");
        JsonNode listed = data(biz(shop, shop.a, get("/biz/register/products"))).get("records").get(0).get("skus").get(0);
        assertThat(listed.get("price").asLong()).as("前提：门店价生效").isEqualTo(880);
        assertThat(item.get("price").asLong()).isEqualTo(880);
        assertThat(item.get("stock").asInt()).isEqualTo(listed.get("stock").asInt());
    }

    @Test
    @DisplayName("AC6 每条写入路径之后，SKU 上的条码都等于条码表的主码")
    void everyWritePathKeepsBothPlacesTheSame() throws Exception {
        Shop shop = shop("18600740060", "两处一致店");
        String goodsNo = save(shop, shop.a, null, "一致性", sku("476001", null));
        String sku = firstSku(goodsNo);
        assertMirrored(sku, "476001");

        save(shop, shop.a, goodsNo, "一致性", sku(sku, "476002", null));
        assertMirrored(sku, "476002");
        assertThat(active(sku)).as("编辑改码是改正，旧码不再认").containsExactly("476002");

        ok(bind(shop, "{\"skuNo\":\"" + sku + "\",\"barcode\":\"476003\"}"));
        assertMirrored(sku, "476003");
        assertThat(active(sku)).as("绑定是多一个码，旧码留下").containsExactlyInAnyOrder("476002", "476003");

        save(shop, shop.a, goodsNo, "没带条码", "{\"skuNo\":\"" + sku + "\",\"optionValues\":[],\"price\":1000,\"stock\":10}");
        assertMirrored(sku, "476003");

        ok(biz(shop, shop.a, post("/biz/sku-identity/barcode/primary/update"))
                .content("{\"skuNo\":\"" + sku + "\",\"barcode\":\"476002\"}"));
        assertMirrored(sku, "476002");

        importCsv(shop, "skuNo,条码\n" + sku + ",476004");
        assertMirrored(sku, "476004");
        assertThat(active(sku)).containsExactlyInAnyOrder("476003", "476004");

        ok(unbind(shop, sku, "476004"));
        assertMirrored(sku, null);
        assertThat(active(sku)).as("解绑主码不自动挑下一个").containsExactly("476003");

        importCsv(shop, "skuNo,条码\n" + sku + ",476005");
        importCsv(shop, "skuNo,条码\n" + sku + ",-");
        assertMirrored(sku, null);

        ok(bind(shop, "{\"skuNo\":\"" + sku + "\",\"barcode\":\"476005\"}"));
        assertMirrored(sku, "476005");
        save(shop, shop.a, goodsNo, "清空", sku(sku, "", null));
        assertMirrored(sku, null);
        assertThat(active(sku)).containsExactly("476003");
    }

    @Test
    @DisplayName("AC6 在售商品改条码：草稿期间线上不动，过审换版后两处一起变")
    void publishingADraftMovesBothPlaces() throws Exception {
        Shop shop = shop("18600740061", "草稿换码店");
        String sku = onSale(shop, shop.a, "在售换码", sku("476101", null));
        String goodsNo = goodsOf(sku);

        save(shop, shop.a, goodsNo, "在售换码", sku(sku, "476102", null));
        assertMirrored(sku, "476101");
        assertThat(lookup(shop, shop.a, "476102").get("result").asString()).isEqualTo("NOT_FOUND");

        ok(biz(shop, shop.a, post("/biz/goods/" + goodsNo + "/publish")));
        audit(goodsNo);
        assertMirrored(sku, "476102");
        assertThat(found(shop, shop.a, "476102").get("skuNo").asString()).isEqualTo(sku);
    }

    @Test
    @DisplayName("AC6 同一次保存里把码从一个规格挪到另一个规格")
    void aCodeCanMoveBetweenSkusInOneSave() throws Exception {
        Shop shop = shop("18600740062", "挪码店");
        String goodsNo = save(shop, shop.a, null, "两个规格", sku("476201", null) + "," + sku("476202", null));
        List<String> skus = skusOf(goodsNo);

        save(shop, shop.a, goodsNo, "两个规格", sku(skus.get(0), "476202", null) + "," + sku(skus.get(1), "476201", null));

        assertMirrored(skus.get(0), "476202");
        assertMirrored(skus.get(1), "476201");
    }

    @Test
    @DisplayName("AC7 本店另一件商品在用的码，绑定、保存、导入都拒绝；没改码的保存不受影响")
    void aCodeInUseHereIsRefusedEverywhere() throws Exception {
        Shop shop = shop("18600740070", "撞码店");
        String owner = onSale(shop, shop.a, "先占的", sku("477001", null));
        String goodsNo = save(shop, shop.a, null, "后来的", sku(null, null));
        String sku = firstSku(goodsNo);

        assertThat(code(bind(shop, "{\"skuNo\":\"" + sku + "\",\"barcode\":\"477001\"}"))).isEqualTo(ErrorCode.CONFLICT.code());
        JsonNode refused = envelope(saveReq(shop, shop.a, goodsNo, "后来的", sku(sku, "477001", null)));
        assertThat(refused.get("code").asInt()).isEqualTo(ErrorCode.GOODS_BARCODE_TAKEN.code());
        assertThat(refused.get("msg").asString()).contains("477001");
        JsonNode report = importCsv(shop, "skuNo,条码\n" + sku + ",477001");
        assertThat(report.get("willSet").asInt()).isZero();
        assertThat(report.get("problems").get(0).get("reason").asString()).contains("477001");
        assertMirrored(sku, null);

        // 副码也算在用
        ok(bind(shop, "{\"skuNo\":\"" + owner + "\",\"barcode\":\"477002\",\"primary\":false}"));
        assertThat(code(saveReq(shop, shop.a, goodsNo, "后来的", sku(sku, "477002", null))))
                .isEqualTo(ErrorCode.GOODS_BARCODE_TAKEN.code());

        // 存量里已经重复的（回填进来的），改标题照样能存
        duplicatePrimary(sku, "477001");
        save(shop, shop.a, goodsNo, "只改标题", sku(sku, "477001", null));
        assertMirrored(sku, "477001");
    }

    @Test
    @DisplayName("AC7 在售商品存草稿时就查重，不留到运营过审才失败")
    void aDraftIsCheckedWhenSaved() throws Exception {
        Shop shop = shop("18600740071", "草稿撞码店");
        onSale(shop, shop.a, "先占的", sku("477101", null));
        String sku = onSale(shop, shop.a, "在售的", sku("477102", null));

        assertThat(code(saveReq(shop, shop.a, goodsOf(sku), "在售的", sku(sku, "477101", null))))
                .isEqualTo(ErrorCode.GOODS_BARCODE_TAKEN.code());
    }

    @Test
    @DisplayName("AC7 一份导入文件里两行写同一个码，后一行报问题")
    void duplicateCodesInsideOneFileAreReported() throws Exception {
        Shop shop = shop("18600740072", "文件内重复店");
        List<String> skus = skusOf(save(shop, shop.a, null, "两个规格", sku(null, null) + "," + sku(null, null)));

        JsonNode report = importCsv(shop, "skuNo,条码\n" + skus.get(0) + ",477201\n" + skus.get(1) + ",477201");

        assertThat(report.get("willSet").asInt()).isEqualTo(1);
        assertThat(report.get("problems").get(0).get("line").asInt()).isEqualTo(3);
        assertMirrored(skus.get(0), "477201");
        assertMirrored(skus.get(1), null);
    }

    @Test
    @DisplayName("AC8 重复绑定、重复解绑都是成功；解绑后能重新绑回来")
    void bindingAndUnbindingAreIdempotent() throws Exception {
        Shop shop = shop("18600740080", "重试店");
        String sku = onSale(shop, shop.a, "重试", sku("478001", null));
        String box = "{\"skuNo\":\"" + sku + "\",\"barcode\":\"478002\",\"packLevel\":\"CASE\",\"packQty\":6}";

        ok(bind(shop, box));
        ok(bind(shop, box));
        ok(unbind(shop, sku, "478002"));
        ok(unbind(shop, sku, "478002"));
        assertThat(lookup(shop, shop.a, "478002").get("result").asString()).isEqualTo("NOT_FOUND");
        ok(bind(shop, box));

        assertThat(codes(shop, sku)).containsExactly("478001*", "478002");
        assertThat(DataScopeContext.executeWithoutScope(() -> barcodeMapper.selectCount(Wrappers.<PrdSkuBarcode>lambdaQuery()
                .eq(PrdSkuBarcode::getSkuNo, sku).eq(PrdSkuBarcode::getBarcode, "478002")))).isEqualTo(1);
    }

    @Test
    @DisplayName("箱码不能当主码，单品码的换算数量只能是 1，码不能空或过长")
    void invalidBindingsAreRefused() throws Exception {
        Shop shop = shop("18600740090", "入参店");
        String sku = onSale(shop, shop.a, "入参", sku("479001", null));
        String head = "{\"skuNo\":\"" + sku + "\",\"barcode\":\"479002\"";
        ok(bind(shop, head + ",\"packLevel\":\"CASE\",\"packQty\":12}"));

        int bad = ErrorCode.BAD_REQUEST.code();
        assertThat(code(bind(shop, head + ",\"packLevel\":\"CASE\",\"packQty\":12,\"primary\":true}"))).isEqualTo(bad);
        assertThat(code(bind(shop, head + ",\"packLevel\":\"CASE\"}"))).isEqualTo(bad);
        assertThat(code(bind(shop, head + ",\"packLevel\":\"UNIT\",\"packQty\":2}"))).isEqualTo(bad);
        assertThat(code(bind(shop, head + ",\"packLevel\":\"PALLET\",\"packQty\":2}"))).isEqualTo(bad);
        assertThat(code(bind(shop, "{\"skuNo\":\"" + sku + "\",\"barcode\":\" \"}"))).isEqualTo(bad);
        assertThat(code(bind(shop, "{\"skuNo\":\"" + sku + "\",\"barcode\":\"" + "9".repeat(33) + "\"}"))).isEqualTo(bad);
        assertThat(code(biz(shop, shop.a, post("/biz/sku-identity/barcode/primary/update"))
                .content("{\"skuNo\":\"" + sku + "\",\"barcode\":\"479002\"}"))).isEqualTo(bad);
        assertThat(code(biz(shop, shop.a, post("/biz/sku-identity/barcode/primary/update"))
                .content("{\"skuNo\":\"" + sku + "\",\"barcode\":\"没绑过\"}"))).isEqualTo(ErrorCode.NOT_FOUND.code());
        assertThat(code(biz(shop, shop.a, get("/biz/sku-identity/lookup")).param("code", " "))).isEqualTo(bad);
        assertMirrored(sku, "479001");
    }

    // ---------------------------------------------------------------- 断言

    /** AC6：本市场行的条码 = 条码表的在用主码（最多一个），别的市场行不留旧码 */
    private void assertMirrored(String skuNo, String expected) {
        List<PrdSkuBarcode> primaries = barcodes(skuNo).stream().filter(b -> Integer.valueOf(1).equals(b.getIsPrimary())).toList();
        List<PrdSku> rows = DataScopeContext.executeWithoutScope(() -> skuMapper.selectList(
                Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getSkuNo, skuNo)));
        assertThat(rows).isNotEmpty().allSatisfy(r -> assertThat(r.getBarcode()).isEqualTo(expected));
        if (expected == null) {
            assertThat(primaries).isEmpty();
        } else {
            assertThat(primaries).extracting(PrdSkuBarcode::getBarcode).containsExactly(expected);
        }
    }

    private List<String> active(String skuNo) {
        return barcodes(skuNo).stream().map(PrdSkuBarcode::getBarcode).toList();
    }

    private List<PrdSkuBarcode> barcodes(String skuNo) {
        return DataScopeContext.executeWithoutScope(() -> barcodeMapper.selectList(Wrappers.<PrdSkuBarcode>lambdaQuery()
                .eq(PrdSkuBarcode::getSkuNo, skuNo).eq(PrdSkuBarcode::getStatus, "ACTIVE").orderByAsc(PrdSkuBarcode::getId)));
    }

    /** 造一份 V13 回填会留下的存量重复：两件商品的主码相同 */
    private void duplicatePrimary(String skuNo, String barcode) {
        DataScopeContext.executeWithoutScope(() -> {
            PrdSku sku = skuMapper.selectList(Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getSkuNo, skuNo)).get(0);
            skuMapper.update(null, Wrappers.<PrdSku>lambdaUpdate().eq(PrdSku::getSkuNo, skuNo).set(PrdSku::getBarcode, barcode));
            PrdSkuBarcode row = new PrdSkuBarcode();
            row.setTenantNo("MAIN");
            row.setEntityNo(sku.getEntityNo());
            row.setGoodsNo(sku.getGoodsNo());
            row.setSkuNo(skuNo);
            row.setBarcode(barcode);
            row.setPackLevel("UNIT");
            row.setPackQty(java.math.BigDecimal.ONE);
            row.setIsPrimary(1);
            row.setStatus("ACTIVE");
            return barcodeMapper.insert(row);
        });
    }

    /** 条码列表接口的结果，主码带星号 */
    private List<String> codes(Shop shop, String skuNo) throws Exception {
        List<String> out = new ArrayList<>();
        data(biz(shop, shop.a, get("/biz/sku-identity/barcode/list")).param("skuNo", skuNo))
                .forEach(n -> out.add(n.get("barcode").asString() + (n.get("primary").asBoolean() ? "*" : "")));
        return out;
    }

    private JsonNode found(Shop shop, String storeNo, String code) throws Exception {
        JsonNode r = lookup(shop, storeNo, code);
        assertThat(r.get("result").asString()).as("查 %s：%s", code, r).isEqualTo("FOUND");
        assertThat(r.get("items")).hasSize(1);
        assertThat(r.get("items").get(0).get("onSale").asBoolean()).isTrue();
        return r.get("items").get(0);
    }

    private static List<String> skuNos(JsonNode result) {
        List<String> out = new ArrayList<>();
        result.get("items").forEach(n -> out.add(n.get("skuNo").asString()));
        return out;
    }

    // ---------------------------------------------------------------- 动作

    private JsonNode lookup(Shop shop, String storeNo, String code) throws Exception {
        return data(biz(shop, storeNo, get("/biz/sku-identity/lookup")).param("code", code));
    }

    private MockHttpServletRequestBuilder bind(Shop shop, String body) {
        return biz(shop, shop.a, post("/biz/sku-identity/barcode")).content(body);
    }

    private MockHttpServletRequestBuilder unbind(Shop shop, String skuNo, String barcode) {
        return biz(shop, shop.a, post("/biz/sku-identity/barcode/delete"))
                .content("{\"skuNo\":\"" + skuNo + "\",\"barcode\":\"" + barcode + "\"}");
    }

    private JsonNode importCsv(Shop shop, String csv) throws Exception {
        return data(biz(shop, shop.a, post("/biz/sku-identity/import"))
                .content(json.writeValueAsString(java.util.Map.of("csv", csv))));
    }

    /** 建一件商品并在这家店上架，返回第一个 SKU 编号 */
    private String onSale(Shop shop, String storeNo, String title, String skus) throws Exception {
        String goodsNo = save(shop, storeNo, null, title, skus);
        audit(goodsNo);
        toggle(shop, storeNo, goodsNo, true);
        return firstSku(goodsNo);
    }

    private String save(Shop shop, String storeNo, String goodsNo, String title, String skus) throws Exception {
        return data(saveReq(shop, storeNo, goodsNo, title, skus)).get("goodsNo").asString();
    }

    private MockHttpServletRequestBuilder saveReq(Shop shop, String storeNo, String goodsNo, String title, String skus) {
        return biz(shop, storeNo, post("/biz/goods/save")).content("{"
                + (goodsNo == null ? "" : "\"goodsNo\":\"" + goodsNo + "\",") + "\"categoryNo\":\"CAT210\",\"title\":\""
                + title + "\",\"type\":\"NORMAL\",\"skus\":[" + skus + "]}");
    }

    private static String sku(String barcode, String itemCode) {
        return sku(null, barcode, itemCode);
    }

    private static String sku(String skuNo, String barcode, String itemCode) {
        return "{" + (skuNo == null ? "" : "\"skuNo\":\"" + skuNo + "\",") + "\"optionValues\":[],\"price\":1000,\"stock\":10"
                + (barcode == null ? "" : ",\"barcode\":\"" + barcode + "\"")
                + (itemCode == null ? "" : ",\"merchantSkuCode\":\"" + itemCode + "\"") + "}";
    }

    private void audit(String goodsNo) throws Exception {
        ok(ops(post("/ops/goods/" + goodsNo + "/audit")).content("{\"approved\":true}"));
    }

    private void toggle(Shop shop, String storeNo, String goodsNo, boolean onSale) throws Exception {
        ok(biz(shop, storeNo, post("/biz/goods/" + goodsNo + "/toggle")).content("{\"onSale\":" + onSale + "}"));
    }

    private List<String> skusOf(String goodsNo) {
        return DataScopeContext.executeWithoutScope(() -> skuMapper.selectList(Wrappers.<PrdSku>lambdaQuery()
                .eq(PrdSku::getGoodsNo, goodsNo).orderByAsc(PrdSku::getId))).stream().map(PrdSku::getSkuNo).distinct().toList();
    }

    private String firstSku(String goodsNo) {
        return skusOf(goodsNo).get(0);
    }

    private String goodsOf(String skuNo) {
        return DataScopeContext.executeWithoutScope(() -> skuMapper.selectList(
                Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getSkuNo, skuNo))).get(0).getGoodsNo();
    }

    // ---------------------------------------------------------------- 装配

    private record Shop(String token, String a, String b) {
    }

    private Shop shop(String phone, String name) throws Exception {
        String user = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String body = MerchantApplications.submit(mvc(), json, user, "{\"name\":\"" + name
                + "\",\"subject\":\"INDIVIDUAL_BIZ\",\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\",\"communityNos\":[\"CM001\"]}");
        String applyNo = json.readTree(body).get("data").get("applyNo").asString();
        ok(ops(post("/ops/merchant/apply/" + applyNo + "/audit")).content("{\"approved\":true}"));
        String token = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String a = data(get("/biz/store/list").header("Authorization", "Bearer " + token)).get(0).get("storeNo").asString();
        TestStoreCategory.open(mvc(), json, token, a, "CAT210");
        return new Shop(token, a, null);
    }

    private Shop twoStores(String phone, String name) throws Exception {
        Shop one = shop(phone, name);
        TestPlan.grantPro(mvc(), json, planMapper, one.token);
        String b = data(post("/biz/store/create").header("Authorization", "Bearer " + one.token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "·分店\",\"address\":\"某某路 5 号\"}")).get("storeNo").asString();
        TestStoreCategory.open(mvc(), json, one.token, b, "CAT210");
        return new Shop(one.token, one.a, b);
    }

    private MockHttpServletRequestBuilder biz(Shop shop, String storeNo, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + shop.token).header("X-Store-No", storeNo)
                .contentType(MediaType.APPLICATION_JSON);
    }

    private MockHttpServletRequestBuilder ops(MockHttpServletRequestBuilder request) throws Exception {
        return request.header("Authorization", "Bearer " + TestLogin.admin(mvc(), json))
                .contentType(MediaType.APPLICATION_JSON);
    }

    private void ok(MockHttpServletRequestBuilder request) throws Exception {
        data(request);
    }

    private JsonNode data(MockHttpServletRequestBuilder request) throws Exception {
        JsonNode body = envelope(request);
        assertThat(body.get("code").asInt()).as("%s", body).isZero();
        return body.get("data");
    }

    private int code(MockHttpServletRequestBuilder request) throws Exception {
        return envelope(request).get("code").asInt();
    }

    private JsonNode envelope(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc().perform(request).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }
}
