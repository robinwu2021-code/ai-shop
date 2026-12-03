package ai.neargo.commerce.persistence;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

class CommerceTypedRepositoryTest {
    @Test
    void everyOwnedTypedRepositoryRoundTripsAllFieldsAndRejectsTenantLeakage() {
        try (var db = new MysqlDatabase()) {
            db.migrate();
            var u = new JdbcCommerceUnitOfWork(db.ds, new DataSourceTransactionManager(db.ds));
            {
                var row =
                        new ai.neargo.commerce.persistence.catalog.SysBusinessTypeRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                11,
                                12,
                                13L,
                                "v13");
                var repo =
                        new ai.neargo.commerce.persistence.catalog.SysBusinessTypeRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "sys_business_type");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.catalog.SysBusinessEndRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "v10",
                                "v11",
                                "{\"field\": \"allowed_business_types\"}",
                                "v13",
                                15,
                                16,
                                17,
                                "v17",
                                "client-ref",
                                "acceptance-ref");
                var repo =
                        new ai.neargo.commerce.persistence.catalog.SysBusinessEndRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "sys_business_end");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.trade.MallQuoteRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "v10",
                                "v11",
                                "v12",
                                "v13",
                                "v14",
                                16L,
                                17L,
                                18L,
                                19L,
                                "v19",
                                "v20",
                                "v21",
                                "{\"field\": \"line_snapshot\"}",
                                "{\"field\": \"conversion_snapshot\"}",
                                "{\"field\": \"schedule_preview_snapshot\"}",
                                26L,
                                27L,
                                28L,
                                29L,
                                "v29");
                var repo = new ai.neargo.commerce.persistence.trade.MallQuoteRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "mall_quote");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.trade.MallOrderRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "v10",
                                "v11",
                                "v12",
                                "v13",
                                "v14",
                                "v15",
                                17L,
                                18L,
                                19L,
                                20L,
                                21L,
                                22L,
                                23L,
                                "v23",
                                "v24",
                                "v25",
                                27L,
                                28L,
                                29L,
                                "v29",
                                "v30");
                var repo = new ai.neargo.commerce.persistence.trade.MallOrderRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "mall_order");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.trade.MallOrderItemRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "v10",
                                "v11",
                                13,
                                14L,
                                15L,
                                16L,
                                17L,
                                "{\"field\": \"sku_snapshot\"}");
                var repo = new ai.neargo.commerce.persistence.trade.MallOrderItemRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "mall_order_item");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.trade.MallOrderComponentRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "v10",
                                "v11",
                                "{\"field\": \"target_snapshot\"}",
                                14,
                                15L,
                                16L,
                                17L,
                                18L,
                                19,
                                "v19");
                var repo =
                        new ai.neargo.commerce.persistence.trade.MallOrderComponentRepository(
                                db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "mall_order_component");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.trade.MallPaymentRefRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "v10",
                                "v11",
                                "v12",
                                "v13",
                                15L,
                                "v15",
                                17L,
                                "{\"request\": true}",
                                "proof-requestHash",
                                "{\"result\": true}",
                                "DISPATCHED",
                                "proof-closureReference",
                                "{\"verified\": true}");
                var repo = new ai.neargo.commerce.persistence.trade.MallPaymentRefRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "mall_payment_ref");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.trade.MallFulfillmentTaskRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                11,
                                "v11",
                                "v12",
                                14,
                                15L,
                                "v15",
                                "v16",
                                18L,
                                "proof-orderNo",
                                "{\"request\": true}",
                                "proof-requestHash",
                                "{\"result\": true}",
                                "DISPATCHED");
                var repo =
                        new ai.neargo.commerce.persistence.trade.MallFulfillmentTaskRepository(
                                db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "mall_fulfillment_task");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.trade.MallShipmentRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "{\"field\": \"shipment_items\"}",
                                "{\"field\": \"address_snapshot\"}",
                                "v12",
                                "v13",
                                "v14",
                                16L,
                                17L);
                var repo = new ai.neargo.commerce.persistence.trade.MallShipmentRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "mall_shipment");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.trade.MallRefundRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "v10",
                                "v11",
                                "{\"field\": \"policy_snapshot\"}",
                                14L,
                                15L,
                                16L,
                                "v16",
                                "v17",
                                "v18",
                                "v19",
                                21L);
                var repo = new ai.neargo.commerce.persistence.trade.MallRefundRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "mall_refund");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.trade.MallRefundItemRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "v10",
                                "v11",
                                13,
                                14L,
                                15L,
                                "v15",
                                "v16",
                                "{\"field\": \"adjustment_snapshot\"}");
                var repo = new ai.neargo.commerce.persistence.trade.MallRefundItemRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "mall_refund_item");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
            {
                var row =
                        new ai.neargo.commerce.persistence.reliability.CommerceExpiryNoticeRecord(
                                1L,
                                "A",
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.102"),
                                java.time.LocalDateTime.parse("2026-11-03T00:00:00.103"),
                                "v4",
                                "v5",
                                7L,
                                0,
                                "v8",
                                "v9",
                                "v10",
                                12L,
                                "v12",
                                14L,
                                15L,
                                "v15",
                                17L,
                                "v17",
                                "v18",
                                "v19",
                                "v20",
                                "v21",
                                23,
                                24L,
                                25L,
                                "v25",
                                "v26",
                                28L);
                var repo =
                        new ai.neargo.commerce.persistence.reliability
                                .CommerceExpiryNoticeRepository(db.ds);
                assertThrows(IllegalStateException.class, () -> repo.insert(row));
                u.required(
                        () -> {
                            assertEquals(1L, repo.insert(row));
                            return null;
                        });
                assertEquals(row, repo.findById("A", 1).orElseThrow(), "commerce_expiry_notice");
                assertTrue(repo.findById("B", 1).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> repo.findById("", 1));
            }
        }
    }
}
