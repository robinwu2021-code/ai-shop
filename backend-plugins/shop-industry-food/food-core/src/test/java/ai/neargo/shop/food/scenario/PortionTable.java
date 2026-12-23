package ai.neargo.shop.food.scenario;

import org.springframework.jdbc.core.JdbcTemplate;

/** 手写建表的 H2 场景测试用：查菜归哪桌都要连「份」表（{@code DishOwnership}），没分过份时是空表。 */
final class PortionTable {
    private PortionTable() { }

    static void create(JdbcTemplate db) {
        db.execute("CREATE TABLE IF NOT EXISTS fnb_order_line_portion(id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),store_no VARCHAR(32),portion_no VARCHAR(32),"
                + "batch_no VARCHAR(32),food_line_no VARCHAR(32),check_no VARCHAR(32),qty DECIMAL(18,6),line_amount BIGINT,"
                + "currency CHAR(3),status VARCHAR(16),from_portion_no VARCHAR(32),operation_no VARCHAR(32),"
                + "version BIGINT DEFAULT 0,deleted INT DEFAULT 0,created_by VARCHAR(32),updated_by VARCHAR(32),"
                + "created_at DATETIME(3),updated_at DATETIME(3))");
    }
}
