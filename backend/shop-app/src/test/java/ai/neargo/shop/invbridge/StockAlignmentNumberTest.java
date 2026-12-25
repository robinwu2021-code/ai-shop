package ai.neargo.shop.invbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.product.legacy.PrdStoreStockSync;
import ai.neargo.shop.product.service.StockSyncService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

/** 库存对齐批次的号：预览时取，批次与明细同进同退，单据号就是批次号 */
class StockAlignmentNumberTest {
    private final JdbcTemplate jdbc;
    private final StockAlignmentService service;
    private final StockSyncAppService sync = mock(StockSyncAppService.class);

    StockAlignmentNumberTest() {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:align-" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE prd_stock_alignment_batch (batch_no VARCHAR(40) PRIMARY KEY, entity_no VARCHAR(64), store_no VARCHAR(64), mode VARCHAR(16), snapshot_version CHAR(64), context_version CHAR(64), expires_at DATETIME, status VARCHAR(16), operation_no VARCHAR(96), operator VARCHAR(64), created_at DATETIME, updated_at DATETIME)");
        jdbc.execute("CREATE TABLE prd_stock_alignment_line (id BIGINT AUTO_INCREMENT PRIMARY KEY, batch_no VARCHAR(40), line_no INT, goods_no VARCHAR(64), sku_no VARCHAR(64), item_id VARCHAR(64), title VARCHAR(128) NOT NULL, spec VARCHAR(128), before_qty INT, reserved_qty INT, safety_qty INT, inventory_version BIGINT, mall_stock INT, mall_locked INT, mall_version BIGINT, after_qty INT, note VARCHAR(32), status VARCHAR(20), line_operation_no VARCHAR(96), sync_operation_no VARCHAR(96), result_json TEXT, error_code VARCHAR(64), created_at DATETIME, updated_at DATETIME)");
        var facts = mock(StockFacts.class);
        when(facts.stockAt("E", "S", "K")).thenReturn(new StockFacts.StockAt(5, 0, 0));
        var stock = mock(StockSyncService.class);
        when(stock.sellableOf("S", "K")).thenReturn(new StockSyncService.Sellable("ALL", 3, 0));
        var numbers = mock(SequenceNumbers.class);
        when(numbers.next(BizNumber.STOCK_ALIGNMENT)).thenReturn("IAL261225000001", "IAL261225000002");
        service = new StockAlignmentService(source, sync, stock, facts, mock(StockReconcileService.class),
                new ObjectMapper(), new DataSourceTransactionManager(source), numbers);
    }

    @Test
    void theBatchNumberIsAlsoTheDocumentNumber() {
        goodsTitled("茶");

        var batch = service.preview("E", "S", PrdStoreStockSync.ALIGN_COUNT, "OP");

        assertThat(batch.batchNo()).isEqualTo("IAL261225000001");
        assertThat(batch.documentNo()).isEqualTo(batch.batchNo());
        assertThat(batch.rows()).hasSize(1);
        assertThat(service.preview("E", "S", PrdStoreStockSync.ALIGN_COUNT, "OP").batchNo()).isEqualTo("IAL261225000002");
    }

    @Test
    void aFailedLineLeavesNoBatchBehind() {
        goodsTitled(null);

        assertThatThrownBy(() -> service.preview("E", "S", PrdStoreStockSync.ALIGN_COUNT, "OP"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM prd_stock_alignment_batch", Integer.class)).isZero();
    }

    private void goodsTitled(String title) {
        when(sync.alignment(any(), any())).thenReturn(
                List.of(new StockSyncAppService.AlignRow("G", title, "K", null, 5, 0, 3, 0, 2, null)));
    }
}
