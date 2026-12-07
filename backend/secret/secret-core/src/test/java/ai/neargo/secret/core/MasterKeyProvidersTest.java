package ai.neargo.secret.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.secret.api.SecretNamespace;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class MasterKeyProvidersTest {

    /** Test double for a cloud KMS: keys never leave it, context is bound as AAD. */
    static final class FakeKms implements KmsClient {
        final Map<String, SecretKeySpec> keys = new HashMap<>();
        int calls;

        FakeKms(String... ids) {
            for (String id : ids) {
                byte[] k = new byte[32];
                new SecureRandom().nextBytes(k);
                keys.put(id, new SecretKeySpec(k, "AES"));
            }
        }

        String vendor = "GCP_KMS";
        @Override public String vendor() { return vendor; }
        @Override public boolean usable(String keyId) { return keys.containsKey(keyId); }

        @Override
        public byte[] encrypt(String keyId, byte[] plaintext, Map<String, String> context) {
            calls++;
            try {
                byte[] iv = new byte[12];
                new SecureRandom().nextBytes(iv);
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, keys.get(keyId), new GCMParameterSpec(128, iv));
                c.updateAAD(new java.util.TreeMap<>(context).toString().getBytes(StandardCharsets.UTF_8));
                byte[] body = c.doFinal(plaintext);
                byte[] out = new byte[12 + body.length];
                System.arraycopy(iv, 0, out, 0, 12);
                System.arraycopy(body, 0, out, 12, body.length);
                return out;
            } catch (Exception e) { throw new IllegalStateException(e); }
        }

        @Override
        public byte[] decrypt(String keyId, byte[] ciphertext, Map<String, String> context) {
            calls++;
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, keys.get(keyId), new GCMParameterSpec(128, ciphertext, 0, 12));
                c.updateAAD(new java.util.TreeMap<>(context).toString().getBytes(StandardCharsets.UTF_8));
                return c.doFinal(ciphertext, 12, ciphertext.length - 12);
            } catch (Exception e) { throw new IllegalStateException("integrity", e); }
        }
    }

    static String material() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return Base64.getEncoder().encodeToString(k);
    }

    static MasterKeyEntry env(String alias, boolean active) {
        return new MasterKeyEntry(alias, SecretNamespace.PAY, material(), active, null);
    }

    static MasterKeyEntry kms(String alias, boolean active) {
        return new MasterKeyEntry(alias, SecretNamespace.PAY, null, active, "kms");
    }

    static MasterKeyProviders registry(KmsClient kms) {
        return new MasterKeyProviders(List.of(new InjectedMasterKeyProviderFactory(), new KmsMasterKeyProviderFactory(() -> kms)));
    }

    @Test
    void defaultsToInjectedProviderSoExistingConfigurationIsUnchanged() {
        var entries = List.of(env("prod-v1", true));
        var providers = registry(null);
        providers.validate(Map.of("PRODUCTION", entries));
        MasterKeyProvider p = providers.create("PRODUCTION", entries);
        assertThat(p).isInstanceOf(InjectedMasterKeyProvider.class);
        assertThat(p.providerType()).isEqualTo("ENV");
        byte[] aad = "1|PAY|PAY_MERCHANT|9|PRODUCTION".getBytes(StandardCharsets.UTF_8);
        byte[] wrapped = p.wrap("prod-v1", new byte[32], aad);
        assertThat(p.unwrap("prod-v1", wrapped, aad)).hasSize(32);
    }

    @Test
    void injectedValidationRejectsShortOrSharedMaterialWithoutEchoingIt() {
        var bad = new MasterKeyEntry("a", SecretNamespace.PAY, "c2hvcnQ=", true, null);
        assertThatThrownBy(() -> registry(null).validate(Map.of("PRODUCTION", List.of(bad))))
                .hasMessageContaining("32 bytes").hasMessageNotContaining("c2hvcnQ=");
        String shared = material();
        assertThatThrownBy(() -> registry(null).validate(Map.of(
                "PRODUCTION", List.of(new MasterKeyEntry("p", SecretNamespace.PAY, shared, true, "ENV")),
                "SANDBOX", List.of(new MasterKeyEntry("s", SecretNamespace.PAY, shared, true, "ENV")))))
                .hasMessageContaining("distinct across environments");
    }

    @Test
    void kmsProviderWrapsThroughAdapterAndBindsRowContext() {
        var kms = new FakeKms("kms-prod-1");
        var entries = List.of(kms("kms-prod-1", true));
        var providers = registry(kms);
        providers.validate(Map.of("PRODUCTION", entries));
        MasterKeyProvider p = providers.create("PRODUCTION", entries);
        assertThat(p.providerType()).isEqualTo("KMS");
        byte[] aad = "7|PAY|PAY_MERCHANT|1|PRODUCTION".getBytes(StandardCharsets.UTF_8);
        byte[] dataKey = new byte[32];
        new SecureRandom().nextBytes(dataKey);
        byte[] wrapped = p.wrap("kms-prod-1", dataKey, aad);
        assertThat(p.unwrap("kms-prod-1", wrapped, aad)).isEqualTo(dataKey);
        byte[] movedRow = "8|PAY|PAY_MERCHANT|1|PRODUCTION".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> p.unwrap("kms-prod-1", wrapped, movedRow)).isInstanceOf(IllegalStateException.class);
        assertThat(kms.calls).isEqualTo(3);
    }

    @Test
    void kmsFailsClosedWithoutAdapterOrWithMaterialOrUnknownKey() {
        assertThatThrownBy(() -> registry(null).validate(Map.of("PRODUCTION", List.of(kms("k", true)))))
                .hasMessageContaining("no KmsClient adapter");
        var withMaterial = new MasterKeyEntry("k", SecretNamespace.PAY, material(), true, "KMS");
        assertThatThrownBy(() -> registry(new FakeKms("k")).validate(Map.of("PRODUCTION", List.of(withMaterial))))
                .hasMessageContaining("must not carry material");
        assertThatThrownBy(() -> registry(new FakeKms("other")).validate(Map.of("PRODUCTION", List.of(kms("k", true)))))
                .hasMessageContaining("not usable");
        assertThatThrownBy(() -> registry(null).validate(Map.of("PRODUCTION", List.of(
                new MasterKeyEntry("h", SecretNamespace.PAY, null, true, "HSM")))))
                .hasMessageContaining("unknown SEC master key provider HSM");
    }

    @Test
    void migrationComposesOldInjectedDecryptOnlyWithNewActiveKms() {
        var kms = new FakeKms("kms-prod-1");
        var old = env("ume-nearpay-prod-v1", false);
        var entries = List.of(old, kms("kms-prod-1", true));
        var providers = registry(kms);
        providers.validate(Map.of("PRODUCTION", entries));
        MasterKeyProvider p = providers.create("PRODUCTION", entries);
        assertThat(p).isInstanceOf(CompositeMasterKeyProvider.class);
        assertThat(p.providerType()).isEqualTo("KMS");
        assertThat(p.declared()).extracting(MasterKeyProvider.Descriptor::alias).containsExactlyInAnyOrder("ume-nearpay-prod-v1", "kms-prod-1");
        byte[] aad = "1|PAY|X|1|PRODUCTION".getBytes(StandardCharsets.UTF_8);
        // rewrap: unwrap with the old injected key, wrap with the new KMS key
        byte[] legacy = p.wrap("ume-nearpay-prod-v1", new byte[32], aad);
        byte[] dataKey = p.unwrap("ume-nearpay-prod-v1", legacy, aad);
        byte[] rewrapped = p.wrap("kms-prod-1", dataKey, aad);
        assertThat(p.unwrap("kms-prod-1", rewrapped, aad)).isEqualTo(dataKey);
        assertThat(Set.copyOf(kms.keys.keySet())).containsExactly("kms-prod-1");
    }

    @Test
    void activeKeysFromTwoProviderTypesInOneEnvironmentAreRejected() {
        var kms = new FakeKms("k");
        assertThatThrownBy(() -> registry(kms).create("PRODUCTION", List.of(env("e", true), kms("k", true))))
                .hasMessageContaining("one provider type");
    }

    @Test
    void aliasesMustBeDistinctAcrossEnvironments() {
        assertThatThrownBy(() -> registry(null).validate(Map.of("PRODUCTION", List.of(env("same", true)),
                "SANDBOX", List.of(env("same", true))))).hasMessageContaining("distinct");
    }

    @Test
    void kmsVendorIsSelectedByConfiguration() {
        var gcp = new FakeKms("k");
        var aws = new FakeKms("k");
        aws.vendor = "AWS_KMS";
        assertThat(KmsClients.select("gcp_kms", List.of(gcp, aws))).isSameAs(gcp);
        assertThat(KmsClients.select("AWS_KMS", List.of(gcp, aws))).isSameAs(aws);
        assertThat(KmsClients.select("", List.of(gcp))).isSameAs(gcp);
        assertThat(KmsClients.select("", List.of())).isNull();
        assertThatThrownBy(() -> KmsClients.select("", List.of(gcp, aws))).hasMessageContaining("set neargo.secret.kms.vendor");
        assertThatThrownBy(() -> KmsClients.select("ALIYUN_KMS", List.of(gcp))).hasMessageContaining("has 0 adapters");
    }
}
