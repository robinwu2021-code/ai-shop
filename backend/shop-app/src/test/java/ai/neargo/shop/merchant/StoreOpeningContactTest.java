package ai.neargo.shop.merchant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.dto.StoreVO;
import ai.neargo.shop.merchant.service.StoreAdminService;
import ai.neargo.shop.merchant.service.StoreCreationAccessService;
import ai.neargo.shop.merchant.service.StoreOpeningService;
import ai.neargo.shop.merchant.service.impl.StoreOpeningServiceImpl;
import ai.neargo.shop.spi.user.MerchantAdminPort;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * pocket 建店（09-API设计 §3.2，TDD-n_base四域落地 AC13）：给已有主体加店不必带 sourceStoreNo；
 * 门店电话与营业时间随建店存下；请求号幂等照旧。
 */
class StoreOpeningContactTest {
    final LoginUser user = LoginUser.merchantByUser("OPEN_OWNER", "owner");
    JdbcTemplate jdbc;
    TransactionTemplate tx;
    MerchantAdminPort merchants;
    StoreAdminService stores;
    StoreOpeningService service;
    StoreCreationAccessService access;

    @BeforeEach
    void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:open_contact_" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V673__store_opening_receipts.sql")).execute(ds);
        jdbc.execute("CREATE TABLE mch_store (tenant_no VARCHAR(32), entity_no VARCHAR(64), store_no VARCHAR(64),"
                + " address_detail VARCHAR(64), industry_code VARCHAR(32), sub_industry_code VARCHAR(32), industry_text VARCHAR(32),"
                + " sub_industry_text VARCHAR(32), lat_e6 INT, lng_e6 INT, coord_sys VARCHAR(16), contact_phone VARCHAR(32),"
                + " open_hours VARCHAR(64), commerce_model VARCHAR(16) DEFAULT 'STORE_V1', deleted INT NOT NULL DEFAULT 0)");
        merchants = mock(MerchantAdminPort.class);
        stores = mock(StoreAdminService.class);
        access = mock(StoreCreationAccessService.class);
        when(access.access(user)).thenReturn(new StoreCreationAccessService.Access(false, false, List.of(
                new StoreCreationAccessService.Source("E1", "Entity", "ANCHOR", "TW", 1, 3, false, "Entity", true))));
        var branch = mock(StoreVO.class);
        when(branch.storeNo()).thenReturn("BRANCH");
        when(stores.create(eq("E1"), any(StoreAdminService.CreateCommand.class))).thenAnswer(call -> {
            jdbc.update("INSERT INTO mch_store(tenant_no, entity_no, store_no) VALUES(?, 'E1', 'BRANCH')", user.tenantNo());
            return branch;
        });
        service = new StoreOpeningServiceImpl(jdbc, new ObjectMapper(), merchants, stores, access);
    }

    MerchantAdminPort.QuickStartCommand command(String name) {
        return new MerchantAdminPort.QuickStartCommand("OPEN_OWNER", name, "Taipei", "BAPP_TW_RETAIL", "TW", null, null,
                "1F", null, null, null, "RETAIL", "GENERAL_RETAIL", "Operating entity");
    }

    StoreOpeningService.Receipt open(String request, String source, StoreOpeningService.Contact contact) {
        return tx.execute(s -> service.open(user, request, "E1", source, command("Branch"), contact));
    }

    @Test
    void existingEntityOpensWithoutSourceStoreAndKeepsPhoneAndHours() {
        var contact = new StoreOpeningService.Contact("02-2345-6789", "09:00-21:00");
        var receipt = open("POCKET-1", null, contact);
        assertEquals("BRANCH", receipt.storeNo());
        assertEquals("E1", receipt.entityNo());
        assertEquals(Map.of("contact_phone", "02-2345-6789", "open_hours", "09:00-21:00", "address_detail", "1F"),
                lower(jdbc.queryForMap("SELECT contact_phone, open_hours, address_detail FROM mch_store WHERE store_no='BRANCH'")));

        // 同一请求号重放：同一张回执，不再建店；改了电话就是另一个意图
        assertEquals(receipt, open("POCKET-1", null, contact));
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class,
                () -> open("POCKET-1", null, new StoreOpeningService.Contact("02-0000-0000", "09:00-21:00"))).errorCode());
        verify(stores, times(1)).create(eq("E1"), any(StoreAdminService.CreateCommand.class));

        // 带了 sourceStoreNo 仍按原规则：必须是这个主体的来源门店
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BizException.class,
                () -> open("POCKET-2", "NOT-MINE", StoreOpeningService.Contact.NONE)).errorCode());
        verifyNoInteractions(merchants);
    }

    @Test
    void openingWithoutContactLeavesTheColumnsAlone() {
        open("POCKET-3", "ANCHOR", StoreOpeningService.Contact.NONE);
        assertEquals(Map.of(), nonNull(jdbc.queryForMap("SELECT contact_phone, open_hours FROM mch_store WHERE store_no='BRANCH'")));
    }

    /** 台湾 P0 S1a（T18）：能力位打开时，新店建好即送开通审核；关着则不碰门店状态 */
    @Test
    void planConfirmationSubmitsTheNewStoreForOpening() {
        var reviews = mock(ai.neargo.shop.merchant.service.StoreOperationalReviewService.class);
        ((StoreOpeningServiceImpl) service).setPlanConfirmation(reviews, false);
        open("POCKET-4", "ANCHOR", StoreOpeningService.Contact.NONE);
        verifyNoInteractions(reviews);

        jdbc.update("DELETE FROM mch_store");
        ((StoreOpeningServiceImpl) service).setPlanConfirmation(reviews, true);
        open("POCKET-5", "ANCHOR", StoreOpeningService.Contact.NONE);
        verify(reviews, times(1)).submitCreated("E1", "BRANCH");

        // 旧模型（LEGACY）门店不走方案确认
        jdbc.update("DELETE FROM mch_store");
        var legacy = mock(StoreVO.class);
        when(legacy.storeNo()).thenReturn("BRANCH");
        when(stores.create(eq("E1"), any(StoreAdminService.CreateCommand.class))).thenAnswer(call -> {
            jdbc.update("INSERT INTO mch_store(tenant_no, entity_no, store_no, commerce_model) VALUES(?, 'E1', 'BRANCH', 'LEGACY')", user.tenantNo());
            return legacy;
        });
        open("POCKET-6", "ANCHOR", StoreOpeningService.Contact.NONE);
        verify(reviews, times(1)).submitCreated("E1", "BRANCH");
    }

    @Test
    void freshQuickStartSubmitsOnceAndReplaysOnlyTheReceipt() {
        var reviews = mock(ai.neargo.shop.merchant.service.StoreOperationalReviewService.class);
        ((StoreOpeningServiceImpl) service).setPlanConfirmation(reviews, true);
        when(access.access(user)).thenReturn(new StoreCreationAccessService.Access(true, false, List.of()));
        when(merchants.quickStartForOpening(any())).thenAnswer(call -> {
            jdbc.update("INSERT INTO mch_store(tenant_no, entity_no, store_no) VALUES(?, 'E1', 'NEW')",
                    user.tenantNo());
            return new MerchantAdminPort.QuickStartOutcome(
                    new MerchantAdminPort.QuickStartResult("E1", "NEW"), true, "New");
        });
        var contact = new StoreOpeningService.Contact("02-2345-6789", "09:00-21:00");
        var receipt = tx.execute(s -> service.open(user, "FIRST", null, null, command("New"), contact));
        assertEquals("NEW", receipt.storeNo());
        assertEquals(receipt, tx.execute(s -> service.open(user, "FIRST", null, null, command("New"), contact)));
        assertEquals("09:00-21:00", jdbc.queryForObject("SELECT open_hours FROM mch_store", String.class));
        verify(merchants).quickStartForOpening(any());
        verify(reviews).submitCreated("E1", "NEW");
    }

    @Test
    void resumingAnExistingStoreNeverSubmitsItOrOverwritesContact() {
        var reviews = mock(ai.neargo.shop.merchant.service.StoreOperationalReviewService.class);
        ((StoreOpeningServiceImpl) service).setPlanConfirmation(reviews, true);
        when(access.access(user)).thenReturn(new StoreCreationAccessService.Access(false, true, List.of()));
        jdbc.update("INSERT INTO mch_store(tenant_no, entity_no, store_no, contact_phone, open_hours)"
                + " VALUES(?, 'E1', 'OLD', 'original', 'original')", user.tenantNo());
        when(merchants.quickStartForOpening(any())).thenReturn(new MerchantAdminPort.QuickStartOutcome(
                new MerchantAdminPort.QuickStartResult("E1", "OLD"), false, "Old"));
        var contact = new StoreOpeningService.Contact("02-2345-6789", "09:00-21:00");

        var receipt = tx.execute(s -> service.open(user, "RESUME", null, null, command("Old"), contact));
        assertEquals("OLD", receipt.storeNo());
        verifyNoInteractions(reviews);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mch_store WHERE store_no='OLD'"
                + " AND contact_phone='original' AND open_hours='original'", Integer.class));
    }

    @Test
    void differentNameCannotClaimAnExistingStoreOrLeaveAReceipt() {
        when(access.access(user)).thenReturn(new StoreCreationAccessService.Access(false, true, List.of()));
        when(merchants.quickStartForOpening(any())).thenReturn(new MerchantAdminPort.QuickStartOutcome(
                new MerchantAdminPort.QuickStartResult("E1", "OLD"), false, "Old"));
        var error = assertThrows(BizException.class,
                () -> tx.execute(s -> service.open(user, "NEW", null, null, command("New"))));
        assertEquals(ErrorCode.CONFLICT, error.errorCode());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mch_store_opening_request", Integer.class));
    }

    private static Map<String, Object> lower(Map<String, Object> row) {
        var out = new java.util.HashMap<String, Object>();
        row.forEach((k, v) -> out.put(k.toLowerCase(java.util.Locale.ROOT), v));
        return out;
    }

    private static Map<String, Object> nonNull(Map<String, Object> row) {
        var out = new java.util.HashMap<String, Object>();
        row.forEach((k, v) -> { if (v != null) out.put(k, v); });
        return out;
    }
}
