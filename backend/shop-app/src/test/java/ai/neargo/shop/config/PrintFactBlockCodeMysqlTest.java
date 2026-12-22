package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.store.mapper.PrintFactMappers.PrintFactMapper;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.mapper.StoreRefundReceiptMapper;
import ai.neargo.shop.trade.order.printing.service.impl.BusinessPrintFactServiceImpl;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

/**
 * 小票原因码列宽（TDD-小票原因码列宽）：模块迁移 {@code db/n_trade} 建出的库上，用真实服务和真实 Mapper
 * 冻结一张「退款金额与商品行对不上」的退款小票，它写的是这一列最长的原因码（40 位）。
 */
class PrintFactBlockCodeMysqlTest {
    private static final String LONGEST = "print.sourceRefundCompositionUnsupported";

    @Test
    void aRefundThatCannotBeRenderedIsStillFrozenWithTheLongestBlockCode() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        JdbcTemplate root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        String schema = "trade_fw_print_" + UUID.randomUUID().toString().replace("-", "");
        root.execute("CREATE DATABASE " + schema);
        try {
            var ds = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
            TradeSchemaConfig.migrate(ds, "classpath:db/n_trade");
            var db = new JdbcTemplate(ds);
            assertThat(db.queryForObject("SELECT @@sql_mode", String.class)).contains("STRICT_TRANS_TABLES");
            var configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.addMapper(PrintFactMapper.class);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setConfiguration(configuration);
            var rows = new SqlSessionTemplate(factory.getObject()).getMapper(PrintFactMapper.class);
            var items = mock(OrderItemMapper.class);
            var item = new OrdItem();
            item.setTitle("被退的一件商品");
            when(items.selectOne(any())).thenReturn(item);
            var json = new ObjectMapper();
            var service = new BusinessPrintFactServiceImpl(rows, mock(PaymentMapper.class), items,
                    mock(StoreOrderMapper.class), mock(StoreRefundReceiptMapper.class), json, mock(OutboxEventBus.class));

            var sale = new OrdAfterSale();
            sale.setAfterSaleNo("AS1");
            sale.setStoreOrderNo("SO1");
            sale.setEntityNo("E1");
            sale.setReason("DAMAGED");
            sale.setStatus(OrdAfterSale.REFUNDED);
            var order = new OrdSubOrder();
            order.setTenantNo("MAIN");
            order.setEntityNo("E1");
            order.setStoreNo("S1");
            order.setStoreOrderNo("SO1");
            order.setCurrency("TWD");
            var execution = new OrdRefundExecution();
            execution.setClosureVersion(2);
            execution.setExecutionNo("EX1");
            execution.setAfterSaleNo("AS1");
            execution.setSubOrderNo("SO1");
            execution.setCurrency("TWD");
            execution.setOriginPaymentNo("PAY1");
            execution.setPaymentNo("REF1");
            execution.setPayChannel("CASH");
            execution.setSucceededAt(1700000000000L);
            execution.setStatus(OrdRefundExecution.SUCCEEDED);
            // 商品行合计 300，实退 250
            execution.setPlanJson(json.writeValueAsString(new RefundPlan("SO1", List.of(new RefundLine(11L, 1, 300)), 0)));
            execution.setAmountMinor(250L);

            service.recordRefund(sale, order, execution);

            assertThat(db.queryForMap("SELECT printability, block_code FROM biz_print_fact WHERE source_no = 'AS1'"))
                    .containsEntry("printability", "BLOCKED").containsEntry("block_code", LONGEST);
        } finally {
            root.execute("DROP DATABASE IF EXISTS " + schema);
        }
    }
}
