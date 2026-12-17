package ai.neargo.shop.infra;

import ai.neargo.shop.auth.PasswordHasher;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.otp.service.OtpSendService;
import ai.neargo.shop.merchant.service.MerchantAccountService;
import ai.neargo.shop.merchantbridge.impl.PosPinRecoveryService;
import ai.neargo.shop.user.service.AuthService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import ai.neargo.shop.merchant.service.impl.PosStaffPinServiceImpl;
import ai.neargo.shop.merchant.service.PosStaffPinService.Outcome;
import ai.neargo.shop.merchant.service.PosStaffPinService.Scope;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PosStaffPinMysqlTest {
    @Test
    void firstSetupChangeLockAndIsolation() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        String schema = "pos_pin_test_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        root.execute("CREATE DATABASE " + schema);
        try {
            var data = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
            JdbcTemplate db = new JdbcTemplate(data);
            db.execute(new ClassPathResource("db/migration/V698__pos_staff_pin.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
            // 离线核验三列（S-5）：逐条执行，一个 execute 只能一条语句
            for (String ddl : new ClassPathResource("db/migration/V749__pos_staff_pin_offline_hash.sql")
                    .getContentAsString(java.nio.charset.StandardCharsets.UTF_8).split(";")) {
                String stmt = ddl.replaceAll("(?m)^--.*$", "").trim();
                if (!stmt.isEmpty()) db.execute(stmt);
            }
            // n_base 的 failed_count 没有默认值（V698 有）：按 n_base 去掉，首次设置要自己写这一列
            db.execute("ALTER TABLE mch_pos_staff_pin ALTER COLUMN failed_count DROP DEFAULT");
            // PIN 策略并进主体（mch_entity.pos_pin_enabled）、找回并进一次性票据（平台换表 I）：按新库结构建这两张表
            ai.neargo.shop.support.MysqlStoreRoleFixture.installTables(db, "mch_entity", "auth_ticket");
            db.update("INSERT INTO mch_entity(tenant_no,entity_no,name) VALUES('MAIN','E1','E1')");
            var tx = new TransactionTemplate(new DataSourceTransactionManager(data));
            var hasher = new PasswordHasher();
            var api = new PosStaffPinServiceImpl(db, hasher, Base64.getEncoder().encodeToString(new byte[32]));
            var off = new PosStaffPinServiceImpl(db, hasher, "");
            Scope staff = new Scope("MAIN", "E1", "S1", "MCH", "A1");
            Scope other = new Scope("MAIN", "E1", "S1", "MCH", "A2");
            Scope otherStore = new Scope("MAIN", "E1", "S2", "MCH", "A1");

            assertThat(off.status(staff).available()).isFalse();
            assertThat(api.status(staff).configured()).isFalse();
            assertThat(tx.execute(s -> api.verify(staff, "8642")).outcome()).isEqualTo(Outcome.DISABLED);
            // 06 号契约 §6.9：开关关着（E2 没开过）也照常设定与修改，只是不能验；没 pepper 时仍不可用
            Scope closed = new Scope("MAIN", "E2", "S9", "MCH", "A9");
            assertThat(tx.execute(s -> api.save(closed, "3691", null)).outcome()).isEqualTo(Outcome.SAVED);
            assertThat(tx.execute(s -> api.save(closed, "2580", "3691")).outcome()).isEqualTo(Outcome.SAVED);
            assertThat(tx.execute(s -> api.verify(closed, "2580")).outcome()).isEqualTo(Outcome.DISABLED);
            assertThat(tx.execute(s -> off.save(closed, "4702", "2580")).outcome()).isEqualTo(Outcome.UNAVAILABLE);
            tx.executeWithoutResult(s -> api.setEnabled(staff, true));
            assertThat(api.status(otherStore).enabled()).isTrue();
            assertThat(tx.execute(s -> api.save(staff, "1234", null)).outcome()).isEqualTo(Outcome.WEAK);
            assertThat(tx.execute(s -> api.save(staff, "8642", null)).outcome()).isEqualTo(Outcome.SAVED);
            assertThat(api.status(staff).configured()).isTrue();
            String stored = db.queryForObject("SELECT pin_hash FROM mch_pos_staff_pin WHERE entity_no='E1'", String.class);
            assertThat(stored).startsWith("$2");
            assertThat(hasher.matches("8642", stored)).isFalse();
            // S-5：设定时另存一份离线核验用的 PBKDF2（不带 pepper），盐每人每次新生成
            var offline = db.queryForMap("SELECT offline_hash, offline_salt, offline_iterations FROM mch_pos_staff_pin WHERE entity_no='E1'");
            assertThat(offline.get("offline_iterations")).isEqualTo(310_000);
            assertThat((String) offline.get("offline_hash")).hasSize(44);
            assertThat(tx.execute(s -> api.verify(other, "8642")).outcome()).isEqualTo(Outcome.NOT_SET);
            assertThat(tx.execute(s -> api.verify(otherStore, "8642")).outcome()).isEqualTo(Outcome.NOT_SET);

            assertThat(tx.execute(s -> api.save(staff, "7915", null)).outcome()).isEqualTo(Outcome.CURRENT_REQUIRED);
            assertThat(tx.execute(s -> api.save(staff, "7915", "8642")).outcome()).isEqualTo(Outcome.SAVED);
            assertThat(tx.execute(s -> api.verify(staff, "8642")).remaining()).isEqualTo(2);
            assertThat(tx.execute(s -> api.verify(staff, "8642")).remaining()).isEqualTo(1);
            assertThat(tx.execute(s -> api.verify(staff, "8642")).outcome()).isEqualTo(Outcome.LOCKED);
            assertThat(tx.execute(s -> api.verify(staff, "7915")).outcome()).isEqualTo(Outcome.LOCKED);
            db.update("UPDATE mch_pos_staff_pin SET locked_until_ms=?", System.currentTimeMillis() - 1);
            assertThat(tx.execute(s -> api.verify(staff, "7915")).outcome()).isEqualTo(Outcome.MATCH);
            assertThat(tx.execute(s -> api.verify(staff, "8642")).remaining()).isEqualTo(2);
            LoginUser caller = mock(LoginUser.class);
            var accounts = mock(MerchantAccountService.class);
            var auth = mock(ai.neargo.shop.merchantbridge.impl.MerchantCredentialVerifier.class);
            // 老板 U1 的密码是 test-secret；其余一律 PASSWORD_INVALID
            doAnswer(invocation -> {
                if (!"U1".equals(invocation.getArgument(0)) || !"test-secret".equals(invocation.getArgument(1)))
                    throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.PASSWORD_INVALID);
                return null;
            }).when(auth).verifyPasswordOf(any(), any());
            var otp = mock(OtpSendService.class);
            when(accounts.account(caller)).thenReturn(new MerchantAccountService.Account(
                    "U1", "A1", "+886912345000", "synthetic@example.invalid", true, false, null, false, false, List.of()));
            when(otp.send(any(), any())).thenReturn(new OtpSendService.OtpSendResult(300, 60));
            when(otp.verifyAndConsume(any(), any())).thenAnswer(invocation -> {
                OtpSendService.VerifyCommand command = invocation.getArgument(0);
                return "654321".equals(command.code()) && "POS_PIN_RECOVERY".equals(command.scene());
            });
            var recovery = new PosPinRecoveryService(db, api, accounts, auth, otp);
            String session = "test-session";
            assertThat(recovery.methods(staff, caller)).containsExactly(PosPinRecoveryService.Method.PASSWORD,
                    PosPinRecoveryService.Method.PHONE_OTP, PosPinRecoveryService.Method.EMAIL_OTP);
            var passwordChallenge = tx.execute(t -> recovery.challenge(staff, caller, session,
                    PosPinRecoveryService.Method.PASSWORD, "127.0.0.1"));
            assertThat(recovery.verify(staff, caller, session, passwordChallenge.challengeId(), "wrong-secret", null)
                    .remaining()).isEqualTo(4);
            assertThat(recovery.verify(staff, caller, "different-session", passwordChallenge.challengeId(), "test-secret", null)
                    .outcome()).isEqualTo("EXPIRED");
            var proof = recovery.verify(staff, caller, session, passwordChallenge.challengeId(), "test-secret", null);
            assertThat(proof.outcome()).isEqualTo("VERIFIED");
            assertThat(tx.execute(t -> api.save(otherStore, "9516", null)).outcome()).isEqualTo(Outcome.SAVED);
            assertThat(tx.execute(t -> api.save(other, "9516", null)).outcome()).isEqualTo(Outcome.SAVED);
            assertThatThrownBy(() -> tx.execute(t -> recovery.reset(other, session, proof.resetToken(), "5816")))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> tx.execute(t -> recovery.reset(otherStore, session, proof.resetToken(), "5816")))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> tx.execute(t -> recovery.reset(staff, "different-session", proof.resetToken(), "5816")))
                    .isInstanceOf(BizException.class);
            assertThat(tx.execute(t -> recovery.reset(staff, session, proof.resetToken(), "5816")).outcome())
                    .isEqualTo(Outcome.SAVED);
            assertThat(tx.execute(t -> api.verify(staff, "5816")).outcome()).isEqualTo(Outcome.MATCH);
            assertThat(tx.execute(t -> api.verify(staff, "7915")).outcome()).isEqualTo(Outcome.WRONG);
            assertThatThrownBy(() -> tx.execute(t -> recovery.reset(staff, session, proof.resetToken(), "7931")))
                    .isInstanceOf(BizException.class);
            var emailChallenge = tx.execute(t -> recovery.challenge(staff, caller, session,
                    PosPinRecoveryService.Method.EMAIL_OTP, null));
            assertThat(emailChallenge.maskedRecipient()).endsWith("alid");
            var otpProof = recovery.verify(staff, caller, session, emailChallenge.challengeId(), "654321", null);
            assertThat(otpProof.outcome()).isEqualTo("VERIFIED");
            db.update("UPDATE auth_ticket SET expires_at=TIMESTAMP '2000-01-01 00:00:00' WHERE purpose='PIN_RESET' AND consumed_at IS NULL");
            assertThatThrownBy(() -> tx.execute(t -> recovery.reset(staff, session, otpProof.resetToken(), "7931")))
                    .isInstanceOf(BizException.class);
            tx.executeWithoutResult(s -> api.setEnabled(staff, false));
            assertThat(api.status(otherStore).enabled()).isFalse();
            assertThat(tx.execute(t -> api.verify(staff, "5816")).outcome()).isEqualTo(Outcome.DISABLED);

        } finally {
            root.execute("DROP DATABASE " + schema);
        }
    }
}
