package ai.neargo.shop.commercebridge;

import static org.assertj.core.api.Assertions.*;

import ai.neargo.commerce.api.catalog.*;
import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.port.*;
import ai.neargo.shop.auth.*;

import org.junit.jupiter.api.Test;

import java.util.Optional;

/** 商城不接进销存（默认 UNTRACKED）：平台商城经宿主接口占用、出库、释放硬件时的应答。 */
class MallUntrackedHardwareTest {
    /** 与 CommerceFulfillmentService#validateInventory 对 RESERVE / SHIP / RELEASE 成功证据的要求一致。 */
    @Test
    void untrackedPortAnswersEveryCommandIdempotentlyWithExactOperationEvidence() {
        var port = ShopMallHardwareInventoryAdapter.untracked();
        assertThat(port.mapped("HW-POS-1")).isTrue();
        var reserve = new InventoryCommand("MAIN", "order", "component", "HW-POS-1", 3, "reserve:1");
        var reserved = port.reserve(reserve);
        assertThat(reserved.status()).isEqualTo(AsyncStatus.SUCCEEDED);
        assertThat(reserved.operationNo()).isEqualTo("reserve:1");
        assertThat(reserved.operationQuantity()).isEqualTo(3);
        assertThat(port.reserve(reserve)).isEqualTo(reserved);

        // 不留账：查询回 NOT_FOUND（commerce 会重放原命令），从不冒充已释放
        var query = port.query(new InventoryQuery("MAIN", "component", "reserve:1"));
        assertThat(query.status()).isEqualTo(AsyncStatus.UNKNOWN);
        assertThat(query.errorCode()).isEqualTo(Optional.of("NOT_FOUND"));
        assertThat(query.operationNo()).isEqualTo("reserve:1");

        var ship =
                new InventoryCommand(
                        "MAIN", "order", "component", "HW-POS-1", 2, "ship:1", "SF", "T1", "ops");
        var shipped = port.ship(ship);
        assertThat(shipped.status()).isEqualTo(AsyncStatus.SUCCEEDED);
        assertThat(shipped.operationNo()).isEqualTo("ship:1");
        assertThat(shipped.operationQuantity()).isEqualTo(2);

        var released = port.release(new InventoryQuery("MAIN", "component", "reserve:1"));
        assertThat(released.status()).isEqualTo(AsyncStatus.SUCCEEDED);
        assertThat(released.operationNo()).isEqualTo("reserve:1");
        assertThat(released.reservedQuantity()).isZero();
        assertThat(released.shippedQuantity()).isZero();
        assertThat(released.operationQuantity()).isZero();
    }
}
