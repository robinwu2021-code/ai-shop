package ai.neargo.shop.food.channel.port;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.inventory.InventoryFoodStockProjectionPort.Scope;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

class InventoryFoodStockProjectionPortTest {

    @Test
    void aRejectedServiceCredentialIsNotReportedAsTheUsersLogin() {
        var logger = (Logger) LoggerFactory.getLogger(InventoryFoodStockProjectionPortImpl.class);
        var lines = new ListAppender<ILoggingEvent>();
        lines.start();
        logger.addAppender(lines);
        try {
            assertEquals(ErrorCode.INTERNAL_ERROR, translated(InventoryError.UNAUTHORIZED));
        } finally {
            logger.detachAppender(lines);
        }
        assertEquals(1, lines.list.size());
        assertEquals(Level.ERROR, lines.list.getFirst().getLevel());
        assertTrue(lines.list.getFirst().getFormattedMessage()
                .contains("shop.inventory.service.app-key / app-secret"));
        assertFalse(lines.list.getFirst().getFormattedMessage().contains("SECRET-IN-ARGS"));
    }

    @Test
    void otherErrorsKeepTheirCodes() {
        assertEquals(ErrorCode.FORBIDDEN, translated(InventoryError.FORBIDDEN));
        assertEquals(ErrorCode.CONFLICT, translated(InventoryError.CONFLICT));
        assertEquals(ErrorCode.INTERNAL_ERROR, translated(InventoryError.UNAVAILABLE));
    }

    private static ErrorCode translated(InventoryError error) {
        var port = new InventoryFoodStockProjectionPortImpl(() -> {
            throw InventoryException.of(error, "SECRET-IN-ARGS");
        }, JsonMapper.builder().build());
        return assertThrows(BizException.class,
                () -> port.queryProjection(new Scope("M1", "S1"), List.of("I1"))).errorCode();
    }
}
