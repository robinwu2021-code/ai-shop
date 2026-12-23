package ai.neargo.shop.trade.delivery;

import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** 内存库里的订单、订单行、待交付单元三张表，接真的映射器；不起 Spring。列照实体建，单元表的唯一键照 V1。 */
public final class DeliveryTables {

    public final JdbcTemplate sql;
    public final TransactionTemplate tx;
    public final StoreOrderMapper orders;
    public final OrderItemMapper items;
    public final FulfillmentUnitMapper units;
    public final StatusCasMapper locks;
    public final OrderLineDelivery deliveries;

    public DeliveryTables() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:delivery_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        sql = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        List.of(StoreOrderMapper.class, OrderItemMapper.class, FulfillmentUnitMapper.class, StatusCasMapper.class)
                .forEach(configuration::addMapper);
        SqlSessionTemplate session;
        try {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(configuration);
            session = new SqlSessionTemplate(factory.getObject());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        orders = session.getMapper(StoreOrderMapper.class);
        items = session.getMapper(OrderItemMapper.class);
        units = session.getMapper(FulfillmentUnitMapper.class);
        locks = session.getMapper(StatusCasMapper.class);
        deliveries = new OrderLineDelivery(items, units);
        createTable(OrdSubOrder.class);
        createTable(OrdItem.class);
        createTable(ai.neargo.shop.store.entity.OrdFulfillmentUnit.class);
        sql.execute("ALTER TABLE ord_store_order ADD COLUMN open_after_sale_no VARCHAR(32)");
        sql.execute("ALTER TABLE ord_fulfillment_unit ADD CONSTRAINT uk_seu_task"
                + " UNIQUE (tenant_no, entity_no, caller, task_no)");
    }

    /** 柜台单：付清即已完成，来自 E1 主体 S1 店 */
    public OrdSubOrder counter(String no, OrdItem... lines) {
        return order(no, Caller.RETAIL, Admission.STORE_SALE, OrdSubOrder.COMPLETED, lines);
    }

    /** 线上服务单，核销码是 123456 */
    public OrdSubOrder online(String no, OrdItem... lines) {
        return order(no, Caller.RETAIL, Admission.LEGACY_FUNDED, OrdSubOrder.FULFILLING, lines);
    }

    /** 建单并按付清登记 */
    public OrdSubOrder order(String no, String caller, String admission, String status, OrdItem... lines) {
        var order = new OrdSubOrder();
        order.setTenantNo("MAIN");
        order.setStoreOrderNo(no);
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setUserNo("U1");
        order.setCaller(caller);
        order.setAdmissionKind(admission);
        order.setStatus(status);
        order.setVerifyCode(Admission.STORE_SALE.equals(admission) ? null : "123456");
        order.setCreatedAt(LocalDateTime.of(2026, 12, 23, 10, 0));
        orders.insert(order);
        for (OrdItem line : lines) {
            line.setTenantNo("MAIN");
            line.setStoreOrderNo(no);
            items.insert(line);
        }
        deliveries.sync(order);
        return order;
    }

    public static OrdItem line(String kind, String sku, int qty) {
        var line = new OrdItem();
        line.setCategoryType(kind);
        line.setGoodsNo("G-" + sku);
        line.setSkuNo(sku);
        line.setTitle("品-" + sku);
        line.setQty(qty);
        line.setRefundedQty(0);
        return line;
    }

    /** 每一份：货号|第几份|状态|任务号，按登记顺序 */
    public List<String> units(String orderNo) {
        return sql.queryForList("SELECT CONCAT(sku_no,'|',unit_ordinal,'|',state,'|',COALESCE(task_no,'-'))"
                + " FROM ord_fulfillment_unit WHERE store_order_no=? ORDER BY id", String.class, orderNo);
    }

    private void createTable(Class<?> type) {
        var table = TableInfoHelper.getTableInfo(type);
        String fields = table.getFieldList().stream().map(f -> f.getColumn() + " " + sqlType(f.getColumn(),
                f.getPropertyType())).collect(Collectors.joining(","));
        sql.execute("CREATE TABLE " + table.getTableName() + " (id BIGINT AUTO_INCREMENT PRIMARY KEY," + fields + ")");
    }

    private static String sqlType(String column, Class<?> type) {
        if (List.of("deleted", "version").contains(column)) {
            return "BIGINT DEFAULT 0 NOT NULL";
        }
        return type == LocalDateTime.class ? "TIMESTAMP" : type == LocalDate.class ? "DATE"
                : type == Boolean.class ? "BOOLEAN" : type == BigDecimal.class ? "DECIMAL(18,6)"
                : Number.class.isAssignableFrom(type) ? "BIGINT" : "VARCHAR(1024)";
    }
}
