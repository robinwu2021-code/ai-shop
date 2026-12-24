package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.StoreOrderReceiptMapper;
import ai.neargo.shop.trade.mapper.StoreRefundListMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 内存库里的门店订单、订单行与报价三张表（另有收款、收款尝试、售后、退款），接真的映射器；不起 Spring。列照现行结构建。 */
public final class QuotedSaleTables {
    private static final Path DDL = Path.of("../../docs/technical/design/schema/ddl/05-n_trade.sql");
    private static final List<String> TABLES = List.of("ord_store_order", "ord_item", "ord_price_quote",
            "ord_price_quote_line", "ord_price_quote_allocation", "ord_payment", "ord_after_sale", "ord_after_sale_item",
            "ord_terminal_payment", "ord_refund_obligation", "ord_terminal_refund");

    final JdbcTemplate sql;
    final DataSourceTransactionManager tx;
    final SubOrderMapper orders;
    final OrderItemMapper items;
    final PriceQuoteMapper quotes;
    final PosActivitySaleMapper facts;
    final OfflinePaymentMapper payments;
    final StoreRefundListMapper refunds;
    final StoreOrderReceiptMapper receipts;

    QuotedSaleTables() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:quoted_sale_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        sql = new JdbcTemplate(source);
        tx = new DataSourceTransactionManager(source);
        sql.execute("CREATE ALIAS JSON_VALUE FOR \"" + QuotedSaleTables.class.getName() + ".jsonValue\"");
        sql.execute("CREATE ALIAS JSON_SET FOR \"" + QuotedSaleTables.class.getName() + ".jsonSet\"");
        try {
            String ddl = Files.readString(DDL);
            TABLES.forEach(table -> sql.execute(create(ddl, table)));
            var configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            List.of(SubOrderMapper.class, OrderItemMapper.class, PriceQuoteMapper.class, PosActivitySaleMapper.class,
                            OfflinePaymentMapper.class, StoreRefundListMapper.class, StoreOrderReceiptMapper.class)
                    .forEach(configuration::addMapper);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setGlobalConfig(new GlobalConfig().setBanner(false));
            factory.setDataSource(source);
            factory.setConfiguration(configuration);
            var session = new SqlSessionTemplate(factory.getObject());
            orders = session.getMapper(SubOrderMapper.class);
            items = session.getMapper(OrderItemMapper.class);
            quotes = session.getMapper(PriceQuoteMapper.class);
            facts = session.getMapper(PosActivitySaleMapper.class);
            payments = session.getMapper(OfflinePaymentMapper.class);
            refunds = session.getMapper(StoreRefundListMapper.class);
            receipts = session.getMapper(StoreOrderReceiptMapper.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 只留列与主键、唯一键；注释、字符集、普通索引是内存库不认或用不上的 */
    private static String create(String ddl, String table) {
        int start = ddl.indexOf("CREATE TABLE `" + table + "` (");
        String body = ddl.substring(ddl.indexOf('\n', start) + 1, ddl.indexOf("\n) ENGINE", start));
        return "CREATE TABLE " + table + " (" + body.lines().map(String::strip)
                .filter(l -> l.startsWith("`") || l.startsWith("PRIMARY KEY"))
                .map(l -> l.replaceAll(" COMMENT '.*'(,?)$", "$1").replaceAll(" COLLATE \\w+", "").replace("`", "")
                        .replace("bigint unsigned", "bigint").replace(") STORED", ")").replaceAll(",$", "")
                        // 生成列里的 IN 在内存库会引用已关掉的建表连接，写不进行；测试用不上这一列的值
                        .replaceAll("^(active_key \\S+) GENERATED .*", "$1")
                        // 时间由框架填，这里没装那个填充器
                        .replaceAll("^(created_at|updated_at) datetime\\(3\\) NOT NULL", "$1 datetime(3)"))
                .collect(Collectors.joining(",")) + ")";
    }

    /** MySQL 的 JSON_VALUE，只支持取顶层字段 */
    public static String jsonValue(String json, String path) {
        if (json == null) return null;
        var node = new ObjectMapper().readTree(json).get(path.substring(2));
        return node == null || node.isNull() ? null : node.asString();
    }

    /** MySQL 的 JSON_SET：原值为空时结果还是空，只支持把顶层字段写成整数 */
    public static String jsonSet(String json, String path, Integer value) {
        if (json == null) return null;
        return ((ObjectNode) new ObjectMapper().readTree(json)).put(path.substring(2), value).toString();
    }
}
