package ai.neargo.shop.invoice.service.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretException;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.invoice.gateway.InvoiceGateway.ProviderAccount;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

/** TDD-发票凭据回到密钥库 AC1–AC4：凭据封进密钥库、按归属打开、引用指错即拒绝、过渡期明文仍可读。 */
class InvoiceProviderAccountsTest {

    static final String KEY_HEX = "00112233445566778899AABBCCDDEEFF";

    /** 内存保险柜：记下每段密文的归属，按归属打开时与真实实现同样核对。 */
    static final class OwnerCheckingVault implements SecretVault {
        final Map<Long, byte[]> blobs = new HashMap<>();
        final Map<Long, KeyOwner> owners = new HashMap<>();
        int opened;

        public SecretRef seal(KeyOwner owner, byte[] plaintext) {
            long id = blobs.size() + 1L;
            blobs.put(id, plaintext.clone());
            owners.put(id, owner);
            return new SecretRef(id);
        }

        public byte[] open(SecretNamespace namespace, SecretRef ref) {
            throw new AssertionError("发票读凭据必须按归属打开");
        }

        public byte[] open(KeyOwner expected, SecretRef ref) {
            opened++;
            if (!expected.equals(owners.get(ref.blobId())))
                throw new SecretException(SecretException.Reason.OWNER_MISMATCH, "blob " + ref.blobId());
            return blobs.get(ref.blobId()).clone();
        }
    }

    final OwnerCheckingVault vault = new OwnerCheckingVault();
    final InvoiceProviderAccounts accounts;

    InvoiceProviderAccountsTest() {
        var beans = new StaticListableBeanFactory();
        beans.addBean("vault", vault);
        accounts = new InvoiceProviderAccounts(beans.getBeanProvider(SecretVault.class), JsonMapper.builder().build());
    }

    static IvcRegimeProfile profile(long id) {
        var p = new IvcRegimeProfile();
        p.setId(id);
        p.setProviderAccountCode("OFFICE-1");
        return p;
    }

    @Test
    @DisplayName("AC1/AC2 主体凭据封给税制行（INVOICE_PROVIDER / INVOICE_QR_KEY + 行 id），读回原值")
    void profileCredentialsAreSealedToTheProfileRow() {
        var p = profile(2);
        p.setProviderSecretRef(accounts.sealProfileAccount(2, "pos-user", "pos-secret"));
        byte[] key = new byte[16];
        key[0] = 7;
        p.setQrKeyRef(accounts.sealProfileQr(2, key));

        assertEquals(new KeyOwner(SecretNamespace.PLATFORM, "INVOICE_PROVIDER", 2),
                vault.owners.get(p.getProviderSecretRef()));
        assertEquals(new KeyOwner(SecretNamespace.PLATFORM, "INVOICE_QR_KEY", 2), vault.owners.get(p.getQrKeyRef()));
        assertEquals(new ProviderAccount("OFFICE-1", "pos-user", "pos-secret"), accounts.of(p).orElseThrow());
        assertArrayEquals(key, accounts.qrKey(p));
        assertTrue(InvoiceProviderAccounts.accountConfigured(p));
        assertTrue(InvoiceProviderAccounts.qrKeyConfigured(p));
    }

    @Test
    @DisplayName("AC1/AC2 从通道账户行拼出的配置：凭据归通道账户（INVOICE_CHANNEL_*），不归税制行")
    void channelSnapshotReadsWithTheChannelOwner() {
        var p = profile(2);
        p.setChannelAccountId(7L);
        p.setProviderSecretRef(accounts.sealChannelAccount(7, "u7", "p7"));
        p.setQrKeyRef(accounts.sealChannelQr(7, new byte[16]));

        assertEquals(new ProviderAccount("OFFICE-1", "u7", "p7"), accounts.of(p).orElseThrow());
        assertEquals(16, accounts.qrKey(p).length);
        assertEquals("INVOICE_CHANNEL_PROVIDER", vault.owners.get(p.getProviderSecretRef()).ownerType());
    }

    @Test
    @DisplayName("AC3 引用指向别人的密文（同命名空间）：拒绝并报 INVOICE_KEY_UNAVAILABLE，不返回内容")
    void foreignReferenceFailsClosed() {
        long other = accounts.sealProfileQr(3, new byte[16]);
        long otherAccount = accounts.sealProfileAccount(3, "u3", "p3");
        var p = profile(2);
        p.setQrKeyRef(other);
        p.setProviderSecretRef(otherAccount);

        var e = assertThrows(BizException.class, () -> accounts.qrKey(p));
        assertEquals(ErrorCode.INVOICE_KEY_UNAVAILABLE, e.errorCode());
        assertEquals(ErrorCode.INVOICE_KEY_UNAVAILABLE,
                assertThrows(BizException.class, () -> accounts.of(p)).errorCode());

        // 同一行 id、类型不同（QR 金钥的引用错填进账号列）也拒绝
        var swapped = profile(3);
        swapped.setProviderSecretRef(other);
        assertThrows(BizException.class, () -> accounts.of(swapped));
    }

    @Test
    @DisplayName("AC4 过渡期：引用为空时读 B10 留下的明文列；有引用时引用优先")
    void plaintextStillReadableDuringTransition() {
        var p = profile(2);
        p.setProviderUser("pos-user");
        p.setProviderPassword("pos-secret");
        p.setQrAesKey(KEY_HEX);

        assertEquals(new ProviderAccount("OFFICE-1", "pos-user", "pos-secret"), accounts.of(p).orElseThrow());
        assertEquals(16, accounts.qrKey(p).length);
        assertEquals(0, vault.opened, "只有明文时不碰密钥库");
        assertTrue(InvoiceProviderAccounts.accountConfigured(p));
        assertTrue(InvoiceProviderAccounts.qrKeyConfigured(p));

        p.setProviderSecretRef(accounts.sealProfileAccount(2, "new-user", "new-secret"));
        assertEquals("new-user", accounts.of(p).orElseThrow().keyId(), "重填之后以密钥库为准");
    }

    @Test
    @DisplayName("没有代号、或既无引用也无明文：没有账号")
    void noAccountCodeOrNoCredentialsMeansNoAccount() {
        var noCode = profile(2);
        noCode.setProviderAccountCode(null);
        noCode.setProviderUser("pos-user");
        assertTrue(accounts.of(noCode).isEmpty());

        var none = profile(2);
        assertTrue(accounts.of(none).isEmpty());
        assertNull(accounts.qrKey(none));
        assertFalse(InvoiceProviderAccounts.accountConfigured(none));
        assertFalse(InvoiceProviderAccounts.qrKeyConfigured(none));
    }
}
