package ai.neargo.shop.food.scenario;

import org.springframework.jdbc.core.JdbcTemplate;

/** 手工建表的用例共用的操作回执表：列与唯一键同私有迁移 V40。 */
final class ReceiptTable {
    private ReceiptTable() {}

    static void create(JdbcTemplate db) {
        db.execute("CREATE TABLE IF NOT EXISTS fnb_operation_receipt (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_no VARCHAR(32) NOT NULL DEFAULT 'MAIN',entity_no VARCHAR(32) NOT NULL,"
                + "store_no VARCHAR(32) NOT NULL,operation_no VARCHAR(64) NOT NULL UNIQUE,"
                + "object_type VARCHAR(32) NOT NULL,object_no VARCHAR(64) NOT NULL,action VARCHAR(32) NOT NULL,"
                + "request_no VARCHAR(64) NOT NULL,request_hash VARCHAR(64),result_hash VARCHAR(64),"
                + "result_json VARCHAR(16000),operator_no VARCHAR(64) NOT NULL,reason VARCHAR(255),"
                + "deleted INT NOT NULL DEFAULT 0,version BIGINT NOT NULL DEFAULT 0,"
                + "created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),created_by VARCHAR(64),"
                + "updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),updated_by VARCHAR(64),"
                + "UNIQUE(entity_no,store_no,object_type,object_no,action,request_no))");
    }
}
