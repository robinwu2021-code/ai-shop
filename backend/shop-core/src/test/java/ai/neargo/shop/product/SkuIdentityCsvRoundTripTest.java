package ai.neargo.shop.product;

import ai.neargo.shop.common.codec.Csv;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.product.service.InvManagedService;
import ai.neargo.shop.product.service.SkuIdentityService.ImportReport;
import ai.neargo.shop.product.service.impl.SkuBarcodeBook;
import ai.neargo.shop.product.service.impl.SkuIdentityServiceImpl;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 商品编码表导出后原样导回，一个字都不能变；旧版导出的文件也一样。 */
class SkuIdentityCsvRoundTripTest {

    private final SkuMapper skus = mock(SkuMapper.class);
    private final GoodsMapper goods = mock(GoodsMapper.class);
    private final SkuIdentityServiceImpl service = new SkuIdentityServiceImpl(skus, goods, mock(OutboxEventBus.class),
            mock(InvManagedService.class), mock(SkuBarcodeBook.class));

    @ParameterizedTest
    @ValueSource(strings = {"=1+1", "+886912345678", "-5", "-", "@A", "'=1", "''=1", "'abc", " =1", "a,b", "a\"b", "a\nb",
            "a\rb", "6901234567890"})
    @DisplayName("导出再导回：0 行改动")
    void exportedFileChangesNothing(String value) {
        given(sku("SKU", value));

        String csv = service.exportCsv("E");

        assertThat(csv).startsWith(Csv.BOM + "\"skuNo\",\"商品\",\"规格\",\"条码\",\"货号\",\"单位\"\r\n");
        unchanged(service.plan("E", csv));
    }

    @ParameterizedTest
    @ValueSource(strings = {"=1+1", "+886912345678", "-5", "@A", "'=1", "''=1", "'abc", "a b", "6901234567890"})
    @DisplayName("旧文件：不带引号、没有加过单引号、LF 换行，照样 0 行改动")
    void fileFromTheOldExportChangesNothing(String value) {
        given(sku("SKU", value));

        unchanged(service.plan("E", "\uFEFFskuNo,商品,规格,条码,货号,单位\nSKU,饼干,," + value + "," + value + "," + value + "\n"));
    }

    @Test
    @DisplayName("改成新值：加过的单引号去掉，手写的公式开头、负数、普通单引号原样收")
    void editedCells() {
        given(sku("SKU", "old"));

        assertThat(barcodeAfter("\"'+886912\"")).isEqualTo("+886912");
        assertThat(barcodeAfter("+886912")).isEqualTo("+886912");
        assertThat(barcodeAfter("-5")).isEqualTo("-5");
        assertThat(barcodeAfter("''=1")).isEqualTo("'=1");
        assertThat(barcodeAfter("'abc")).isEqualTo("'abc");
        assertThat(barcodeAfter(" 123 ")).isEqualTo("123");
        assertThat(barcodeAfter("-")).as("单独一个 - 仍是清空").isNull();
    }

    @Test
    @DisplayName("只有货号列时，加过单引号的货号也认得出行；旧文件里本来就带单引号的也认得出")
    void resolvesGuardedCode() {
        given(sku("A", "+886"), sku("B", "'=B"));

        ImportReport report = service.plan("E", "货号,单位\n'+886,EA\n'=B,EA");

        assertThat(report.problems()).isEmpty();
        assertThat(report.samples()).extracting("skuNo").containsExactly("A", "B");
        assertThat(report.samples()).extracting("codeTo").containsExactly("+886", "'=B");
    }

    private String barcodeAfter(String cell) {
        ImportReport report = service.plan("E", "skuNo,条码\nSKU," + cell);
        assertThat(report.problems()).isEmpty();
        assertThat(report.willSet()).isEqualTo(1);
        return report.samples().getFirst().barcodeTo();
    }

    private static void unchanged(ImportReport report) {
        assertThat(report.problems()).isEmpty();
        assertThat(report.willSet()).isZero();
        assertThat(report.noChange()).isEqualTo(1);
    }

    private void given(PrdSku... rows) {
        var g = new PrdGoods();
        g.setGoodsNo("G");
        g.setTitle("=饼干");
        when(skus.selectList(any())).thenReturn(List.of(rows));
        when(goods.selectList(any())).thenReturn(List.of(g));
    }

    private static PrdSku sku(String no, String value) {
        var row = new PrdSku();
        row.setId(1L);
        row.setVersion(1L);
        row.setSkuNo(no);
        row.setGoodsNo("G");
        row.setEntityNo("E");
        row.setBarcode(value);
        row.setMerchantSkuCode(value);
        row.setSaleUnit(value);
        return row;
    }
}
