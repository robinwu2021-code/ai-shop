package ai.neargo.shop.invoice.service.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.invoice.gateway.InvoiceGateway.ProviderAccount;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

/** B10：开票账户凭据明文存表，明文列优先，旧的密钥库引用只作回落。 */
class InvoiceProviderAccountsTest {

    static final String KEY_HEX = "00112233445566778899AABBCCDDEEFF";

    /** 记下被打开过几次，用来断言明文列有值时不碰密钥库。 */
    static final class CountingVault implements SecretVault {
        final Map<Long, byte[]> blobs = new HashMap<>();
        int opened;

        public SecretRef seal(KeyOwner owner, byte[] plaintext) {
            long id = blobs.size() + 1L;
            blobs.put(id, plaintext.clone());
            return new SecretRef(id);
        }

        public byte[] open(SecretNamespace namespace, SecretRef ref) {
            opened++;
            return blobs.get(ref.blobId()).clone();
        }
    }

    final CountingVault vault = new CountingVault();
    final InvoiceProviderAccounts accounts;

    InvoiceProviderAccountsTest() {
        var beans = new StaticListableBeanFactory();
        beans.addBean("vault", vault);
        accounts = new InvoiceProviderAccounts(beans.getBeanProvider(SecretVault.class), JsonMapper.builder().build());
    }

    static IvcRegimeProfile profile() {
        var p = new IvcRegimeProfile();
        p.setProviderAccountCode("OFFICE-1");
        return p;
    }

    @Test
    void plaintextAccountWinsOverTheOldReference() {
        var p = profile();
        p.setProviderUser("pos-user");
        p.setProviderPassword("pos-secret");
        p.setProviderSecretRef(99L);   // 旧库的号，在新库指向别人的密文：不能去开

        assertEquals(new ProviderAccount("OFFICE-1", "pos-user", "pos-secret"), accounts.of(p).orElseThrow());
        assertEquals(0, vault.opened, "明文列有值时不碰密钥库");
        assertTrue(InvoiceProviderAccounts.accountConfigured(p));
    }

    @Test
    void oldReferenceStillWorksUntilCredentialsAreReentered() {
        var p = profile();
        long ref = vault.seal(null, "{\"user\":\"u0\",\"password\":\"p0\"}".getBytes(StandardCharsets.UTF_8)).blobId();
        p.setProviderSecretRef(ref);

        assertEquals(new ProviderAccount("OFFICE-1", "u0", "p0"), accounts.of(p).orElseThrow());
        assertEquals(1, vault.opened);
        assertTrue(InvoiceProviderAccounts.accountConfigured(p));
    }

    @Test
    void noAccountCodeOrNoCredentialsMeansNoAccount() {
        var noCode = profile();
        noCode.setProviderAccountCode(null);
        noCode.setProviderUser("pos-user");
        assertTrue(accounts.of(noCode).isEmpty());

        var noCredentials = profile();
        assertTrue(accounts.of(noCredentials).isEmpty());
        assertFalse(InvoiceProviderAccounts.accountConfigured(noCredentials));
    }

    @Test
    void qrKeyReadsPlaintextHexFirst() {
        var p = profile();
        p.setQrAesKey(KEY_HEX);
        p.setQrKeyRef(vault.seal(null, new byte[16]).blobId());

        byte[] key = accounts.qrKey(p);
        assertEquals(16, key.length);
        assertEquals(KEY_HEX, InvoiceProviderAccounts.qrKeyText(key), "落库写法与读出来的一致");
        assertEquals(0, vault.opened);
        assertTrue(InvoiceProviderAccounts.qrKeyConfigured(p));
    }

    @Test
    void qrKeyFallsBackToTheOldReference() {
        var p = profile();
        byte[] sealed = new byte[16];
        sealed[0] = 7;
        p.setQrKeyRef(vault.seal(null, sealed).blobId());

        assertArrayEquals(sealed, accounts.qrKey(p));
        assertTrue(InvoiceProviderAccounts.qrKeyConfigured(p));

        var none = profile();
        assertNull(accounts.qrKey(none));
        assertFalse(InvoiceProviderAccounts.qrKeyConfigured(none));
    }

    @Test
    void qrKeyTextIsUpperCaseHex() {
        assertEquals("0A0B", InvoiceProviderAccounts.qrKeyText(new byte[] {10, 11}));
        assertNull(InvoiceProviderAccounts.qrKeyText(null));
    }
}
