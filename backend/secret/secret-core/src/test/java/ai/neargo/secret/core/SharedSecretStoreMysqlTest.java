package ai.neargo.secret.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.secret.api.CredentialVerifier.NewCredential;
import ai.neargo.secret.api.CredentialVerifier.Verified;
import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.KeyPurpose;
import ai.neargo.secret.api.KeyVersionRef;
import ai.neargo.secret.api.KeyRegistry.NewKey;
import ai.neargo.secret.api.KeyRegistry.NewVersion;
import ai.neargo.secret.api.SecretException;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.store.SecretStoreTestSupport;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs against a disposable MySQL 9 clone of the existing shared {@code n_secret} schema.
 * To exercise preexisting ciphertext, load {@code shared-secret-preexisting-fixture.sql} into the clone
 * before the compatibility DDL and set {@code -Dsecret.compat.mysql.legacy-fixture=true}.
 */
@EnabledIfSystemProperty(named = "secret.compat.mysql.url", matches = "jdbc:mysql://127[.]0[.]0[.]1:3308/.+")
class SharedSecretStoreMysqlTest {

    private SecretStoreTestSupport.Store store;

    @BeforeEach
    void attachPreparedClone() {
        store = SecretStoreTestSupport.existingStore(new DriverManagerDataSource(
                System.getProperty("secret.compat.mysql.url"),
                System.getenv("SECRET_COMPAT_MYSQL_USER"), System.getenv("SECRET_COMPAT_MYSQL_PASSWORD")));
    }

    @Test
    void issuesVerifiesAndRevokesDigestCredentials() {
        new TransactionTemplate(store.txManager()).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            var fixture = new SecretFixture("SANDBOX", store).start();
            var owner = new KeyOwner(SecretNamespace.PLATFORM, "OPS_STAFF", 80501601);
            var spec = new NewCredential(owner, "compat-ops-key", "CLI", "READ_ONLY", Duration.ofDays(7), "fixture");

            var issued = fixture.credentials.issue(spec, "oak_");
            assertThat(fixture.registry.find(owner, KeyPurpose.INBOUND_API_KEY).orElseThrow().currentVersion())
                    .isZero();
            assertThat(fixture.credentials.verify(SecretNamespace.PLATFORM, issued.secret()))
                    .contains(new Verified(owner, spec.credentialNo(), spec.scope()));
            assertThat(fixture.credentials.find(SecretNamespace.PLATFORM, owner.ownerType(), spec.credentialNo()))
                    .contains(issued.credential());
            assertThatThrownBy(() -> fixture.credentials.register(
                    new NewCredential(owner, "different-number", "CLI", "READ_ONLY", Duration.ofDays(7), "fixture"),
                    DigestCredentialVerifier.digestOf(issued.secret())))
                    .isInstanceOf(SecretException.class);
            assertThat(fixture.credentials.revoke(owner, spec.credentialNo(), "approver", "fixture")).isTrue();
            assertThat(fixture.credentials.verify(SecretNamespace.PLATFORM, issued.secret())).isEmpty();
        });
    }

    @Test
    @EnabledIfSystemProperty(named = "secret.compat.mysql.legacy-fixture", matches = "true")
    void decryptsAnIndependentFixtureSealedBeforeApplyingCompatibilityDdl() {
        new TransactionTemplate(store.txManager()).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            var fixture = new SecretFixture("PRODUCTION", store);
            fixture.masterKeys.add(new InjectedMasterKeyProvider.Entry("compat-preexisting-env", SecretNamespace.PAY,
                    Base64.getEncoder().encodeToString(new byte[32]), true));
            fixture.start();

            var oldVersion = new KeyVersionRef(80501609, 1);
            assertThat(fixture.registry.current(oldVersion.keyId())).isEqualTo(oldVersion);
            assertThat(fixture.registry.materialOf(oldVersion))
                    .isEqualTo("external-production-shaped-envelope-fixture".getBytes(StandardCharsets.UTF_8));
        });
    }

    @Test
    void readsAndRotatesEncryptedVersionsWithTheSameEnvelopeFormat() {
        new TransactionTemplate(store.txManager()).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            var fixture = new SecretFixture("SANDBOX", store);
            fixture.addMasterKey("compat-" + UUID.randomUUID(), SecretNamespace.PAY, true);
            fixture.start();
            var owner = new KeyOwner(SecretNamespace.PAY, "PAY_MERCHANT", 80501602);
            var keyId = fixture.registry.register(new NewKey(
                    owner, KeyPurpose.INBOUND_API_KEY, "Fixture", null, "HMAC_SHA256", "SYMMETRIC_SECRET", "fixture"));
            assertThat(fixture.registry.find(owner, KeyPurpose.INBOUND_API_KEY).orElseThrow().currentVersion())
                    .isZero();

            var original = "fixture-original".getBytes(StandardCharsets.UTF_8);
            var replacement = "fixture-replacement".getBytes(StandardCharsets.UTF_8);
            var v1 = fixture.registry.addVersion(keyId, new NewVersion(
                    original, null, "UPLOADED", null, null, null, "fixture"));
            fixture.registry.markVerified(v1, "fixture", "fixture");
            fixture.registry.enable(v1, "approver", null);
            var v2 = fixture.registry.addVersion(keyId, new NewVersion(
                    replacement, null, "UPLOADED", null, null, null, "fixture"));
            fixture.registry.markVerified(v2, "fixture", "fixture");
            fixture.registry.enable(v2, "approver", null);

            assertThat(fixture.registry.current(keyId)).isEqualTo(v2);
            assertThat(fixture.registry.materialOf(v1)).isEqualTo(original);
            assertThat(fixture.registry.materialOf(v2)).isEqualTo(replacement);
        });
    }
}
