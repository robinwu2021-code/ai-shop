package ai.neargo.shop.merchant.brand;

import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.merchant.port.StoreChainPortImpl;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * 连锁门店侧与总部下发（WP5）的夹具：在 {@link BrandFixture} 上建一个连锁（E1 做连锁主体），挂五家成员店。
 *
 * <ul>
 *   <li>S1、S3：E1 的店，在用（直营）；S5：E1 的店，在用但运营停业（仍收下发）</li>
 *   <li>S4：E1 的店，已关店（成员行还在，不收下发）</li>
 *   <li>S2：E2 的店（E2 不在本集团 → 加盟），在用</li>
 *   <li>S6：E1 的店，不在连锁</li>
 * </ul>
 */
class ChainOpsFixture {
    final BrandFixture f;
    final String management;
    final String chain;
    final ChainScopeResolver resolver;

    ChainOpsFixture() throws Exception {
        f = new BrandFixture();
        management = f.no(f.space(), "managementNo");
        chain = f.chainNo(management, "下发连锁");
        String platform = Files.readString(Path.of("../shop-app/src/test/resources/schema-platform-test.sql"));
        for (String table : List.of("mch_hq_release", "mch_hq_release_store")) {
            var m = java.util.regex.Pattern.compile("(?s)CREATE TABLE IF NOT EXISTS " + table + " \\(.*?\n\\);").matcher(platform);
            if (!m.find()) throw new IllegalStateException("平台测试建表脚本里没有 " + table);
            f.jdbc.execute(m.group().replace("CONSTRAINT " + table + "__", "CONSTRAINT " + table + "_x_"));
        }
        for (String column : List.of("business_state varchar(8) DEFAULT 'OPEN'", "pause_reason varchar(16)",
                "offline_violation_no varchar(32)", "plan_suspended tinyint DEFAULT 0", "accepting_orders tinyint DEFAULT 1"))
            f.jdbc.execute("ALTER TABLE mch_store ADD COLUMN " + column);
        f.jdbc.update("INSERT INTO mch_store(tenant_no,store_no,entity_no,name,status) VALUES"
                + "('MAIN','S3','E1','丙店','ACTIVE'),('MAIN','S4','E1','丁店','CLOSED'),('MAIN','S5','E1','戊店','ACTIVE'),('MAIN','S6','E1','己店','ACTIVE')");
        f.jdbc.update("UPDATE mch_store SET accepting_orders=0 WHERE store_no='S4'");
        f.jdbc.update("UPDATE mch_store SET business_state='PAUSED',pause_reason='OPS',accepting_orders=0 WHERE store_no='S5'");
        f.jdbc.update("UPDATE mch_entity SET management_no='OTHER' WHERE entity_no='E2'");
        for (String store : List.of("S1", "S2", "S3", "S4", "S5")) {
            f.jdbc.update("INSERT INTO mch_chain_store(tenant_no,binding_no,chain_no,store_no,status,effective_from,scope_revision,change_no,active_store_no)"
                    + " VALUES('MAIN',?,?,?,'ACTIVE',?,0,?,?)", "B" + store, chain, store, Timestamp.from(Instant.now()), "C" + store, store);
        }
        resolver = new ChainScopeResolver(f.repo, f.scopes, new StoreChainPortImpl(f.jdbc));
    }
}
