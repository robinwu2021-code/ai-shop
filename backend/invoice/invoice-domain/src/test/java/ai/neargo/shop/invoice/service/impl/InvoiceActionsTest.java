package ai.neargo.shop.invoice.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.service.impl.InvoiceActions.Action;
import ai.neargo.shop.invoice.service.impl.InvoiceActions.Facts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** TDD-发票B端接口补齐 AC2：每个操作的第一个阻断原因与它对应的错误码。 */
class InvoiceActionsTest {

    static Facts issued() {
        return new Facts("ISSUED", 0, 1_000, null, true, "SENT", true);
    }

    static Facts with(String status, long allowed, String revisedTo, boolean periodOpen, String uploadStatus,
            boolean revokeSupported) {
        return new Facts(status, allowed, 1_000, revisedTo, periodOpen, uploadStatus, revokeSupported);
    }

    @Test
    @DisplayName("已开立、已送达、本期内、无折让：四个操作里只有重开不能做")
    void issuedInvoiceAllowsEverythingButReissue() {
        var f = issued();
        assertNull(InvoiceActions.blocker(Action.VOID, f));
        assertNull(InvoiceActions.blocker(Action.ALLOWANCE, f));
        assertNull(InvoiceActions.blocker(Action.REVOKE, f));
        assertEquals("NOT_REVOKED", InvoiceActions.blocker(Action.REISSUE, f));
    }

    @Test
    @DisplayName("作废：先看状态与折让，再看期限")
    void voidChecksStateBeforePeriod() {
        assertEquals("NOT_ISSUED", InvoiceActions.blocker(Action.VOID, with("VOIDED", 0, null, false, "SENT", true)));
        assertEquals("HAS_ALLOWANCE", InvoiceActions.blocker(Action.VOID, with("ISSUED", 100, null, false, "SENT", true)));
        assertEquals("PERIOD_CLOSED", InvoiceActions.blocker(Action.VOID, with("ISSUED", 0, null, false, "SENT", true)));
    }

    @Test
    @DisplayName("折让：作废过的票不能折；折满了不能再折；有部分折让仍可继续折")
    void allowanceNeedsRemainingAmount() {
        assertEquals("NOT_ISSUED", InvoiceActions.blocker(Action.ALLOWANCE, with("VOIDED", 0, null, true, "SENT", true)));
        assertEquals("FULLY_ALLOWED",
                InvoiceActions.blocker(Action.ALLOWANCE, with("ISSUED", 1_000, null, true, "SENT", true)));
        assertNull(InvoiceActions.blocker(Action.ALLOWANCE, with("ISSUED", 400, null, false, "SENT", true)));
    }

    @Test
    @DisplayName("注销：作废的三项之后，开立要已送达、供应商要能注销")
    void revokeNeedsUploadAndProvider() {
        assertEquals("UPLOAD_NOT_SENT", InvoiceActions.blocker(Action.REVOKE, with("ISSUED", 0, null, true, "PENDING", true)));
        assertEquals("UPLOAD_NOT_SENT", InvoiceActions.blocker(Action.REVOKE, with("ISSUED", 0, null, true, null, true)));
        assertEquals("PROVIDER_UNSUPPORTED",
                InvoiceActions.blocker(Action.REVOKE, with("ISSUED", 0, null, true, "SENT", false)));
        assertEquals("PERIOD_CLOSED", InvoiceActions.blocker(Action.REVOKE, with("ISSUED", 0, null, false, "PENDING", false)));
    }

    @Test
    @DisplayName("重开：只有已注销且还没重开过的票")
    void reissueOnlyOnceAfterRevocation() {
        assertNull(InvoiceActions.blocker(Action.REISSUE, with("REVOKED", 0, null, false, "SENT", true)));
        assertEquals("ALREADY_REISSUED",
                InvoiceActions.blocker(Action.REISSUE, with("REVOKED", 0, "IVC2", false, "SENT", true)));
    }

    @Test
    @DisplayName("阻断原因到错误码：期限 → 作废期已过；折满 → 折让超额；其余 → 状态不允许")
    void blockerMapsToTheErrorCodeTheOperationAlwaysThrew() {
        assertEquals(ErrorCode.INVOICE_VOID_PERIOD_CLOSED, InvoiceActions.errorOf("PERIOD_CLOSED"));
        assertEquals(ErrorCode.INVOICE_ALLOWANCE_EXCEEDED, InvoiceActions.errorOf("FULLY_ALLOWED"));
        for (String other : new String[] {"NOT_ISSUED", "HAS_ALLOWANCE", "UPLOAD_NOT_SENT", "PROVIDER_UNSUPPORTED",
                "NOT_REVOKED", "ALREADY_REISSUED"})
            assertEquals(ErrorCode.INVOICE_STATE_INVALID, InvoiceActions.errorOf(other));
    }

    @Test
    @DisplayName("视图：四个操作都列出，revocable 等于注销是否可做")
    void viewListsAllFourActions() {
        var views = InvoiceActions.views(issued());
        assertEquals(4, views.size());
        assertEquals("VOID", views.get(0).action());
        assertTrue(views.get(0).allowed());
        assertEquals("REISSUE", views.get(3).action());
        assertEquals("NOT_REVOKED", views.get(3).blockedBy());
    }
}
