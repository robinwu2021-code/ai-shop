package ai.neargo.shop.merchant.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ai.neargo.shop.common.BizException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class RoleCatalogTest {
    @Test
    void adoptionIsIndependentOfPublicationAndClosure() {
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:catalog;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.execute("CREATE TABLE mch_role_local(tenant_no varchar,entity_no varchar)");
        db.execute("INSERT INTO mch_role_local VALUES('MAIN','A'),('MAIN','B')");
        db.execute("CREATE TABLE mch_role_template(tenant_no varchar,template_code varchar,category varchar,"
                + "sort_no int,availability varchar,audience varchar,published_rev int,draft_rev int,"
                + "lock_version int default 0,updated_by varchar)");
        db.execute("CREATE TABLE mch_role_template_rev(tenant_no varchar,template_code varchar,rev int,"
                + "display_name varchar,description varchar,applicability varchar,published_at timestamp,created_by varchar)");
        db.execute("CREATE TABLE mch_role_template_scope(tenant_no varchar,template_code varchar,entity_no varchar)");
        db.execute("CREATE TABLE mch_role_template_point(tenant_no varchar,template_code varchar,rev int,perm_code varchar)");
        db.execute("CREATE TABLE mch_role(tenant_no varchar,entity_no varchar,role_code varchar,name varchar,"
                + "builtin int,origin_kind varchar,template_code varchar,adopted_rev int,reviewed_rev int,"
                + "adopted_name varchar,adopted_at timestamp,created_by varchar,deleted int default 0,version int default 0)");
        db.execute("CREATE TABLE mch_role_point(tenant_no varchar,entity_no varchar,role_code varchar,"
                + "perm_code varchar,granted_at timestamp)");
        db.execute("CREATE TABLE mch_role_change_log(tenant_no varchar,entity_no varchar,request_no varchar,"
                + "actor_no varchar,action_code varchar,target_code varchar,request_hash varchar,before_data varchar,"
                + "after_data varchar,reason varchar,created_at timestamp default current_timestamp)");
        db.execute("CREATE TABLE mch_grant(tenant_no varchar,actor_no varchar,resource_no varchar,role_code varchar,"
                + "resource_type varchar,grant_kind varchar,deleted int,status varchar,valid_from timestamp,valid_to timestamp)");
        db.execute("CREATE TABLE mch_store(tenant_no varchar,entity_no varchar,store_no varchar,deleted int)");
        var service = new RoleCatalogImpl(db);
        var meta = new ai.neargo.shop.merchant.service.RoleCatalog.Meta("CORE", 15, "前台", "FOOD", "PRO");
        var policy = new ai.neargo.shop.merchant.service.RoleCatalog.Policy("FOOD", "PRO", java.util.Set.of("biz:order:create"));
        assertEquals(true, policy.accepts(meta, List.of("biz:order:create")));
        assertEquals(false, policy.accepts(meta, List.of("biz:goods")));
        assertEquals(false, new ai.neargo.shop.merchant.service.RoleCatalog.Policy("OTHER", "PRO", policy.points())
                .accepts(meta, List.of("biz:order:create")));
        var full = new ai.neargo.shop.merchant.service.RoleCatalog.Policy("FOOD", "PRO", ai.neargo.shop.auth.BizPerms.assignableCodes());
        var points = List.of("biz:order:create");
        service.draft(meta, "test", "ops", "CLERK", "收银员", points, 0);
        assertThrows(BizException.class, () -> service.publish("test", "ops", "CLERK", 0));
        service.publish("test", "ops", "CLERK", 1);
        service.availability("test", "ops", "CLERK", "OPEN", "ALLOWLIST", List.of("A"), 2);
        assertEquals(0, service.available(full, "B").size());
        assertEquals(1, service.available(full, "A").size());
        var code = service.adopt(full, "A", "owner", "CLERK", 1, "早班", "req1");
        assertEquals(code, service.adopt(full, "A", "owner", "CLERK", 1, "早班", "req1"));
        assertThrows(BizException.class, () -> service.adopt(full, "A", "owner", "CLERK", 1, "晚班", "req1"));
        service.draft(meta, "test", "ops", "CLERK", "新版", List.of("pay:cash:receive"), 3);
        service.publish("test", "ops", "CLERK", 4);
        assertEquals(0, service.available(policy, "A").size());
        assertThrows(BizException.class, () -> service.diff(policy, "A", code));
        assertEquals("test", service.audit("CLERK").getFirst().reason());
        db.update("INSERT INTO mch_role_point VALUES ('MAIN','A',?,'biz:review',CURRENT_TIMESTAMP)", code);
        db.update("INSERT INTO mch_store VALUES('MAIN','A','s',0)");
        db.update("INSERT INTO mch_grant VALUES('MAIN','employee','s',?,'STORE','ROLE',0,'ACTIVE',NULL,NULL)", code);
        var diff = service.diff(full, "A", code);
        assertEquals(1, diff.affectedCount());
        assertEquals(List.of("pay:cash:receive"), diff.add());
        assertEquals(List.of("biz:order:create"), diff.remove());
        assertThrows(BizException.class, () -> service.apply(full, "A", "owner", code, 2, 0, false,
                List.of("biz:goods"), List.of(), "bad"));
        service.apply(full, "A", "owner", code, 2, 0, false, diff.add(), List.of(), "apply1");
        assertThrows(BizException.class, () -> service.apply(full, "A", "owner", code, 2, 0, true,
                List.of(), List.of(), "stale"));
        service.availability("test", "ops", "CLERK", "CLOSED", "ALL", List.of(), 5);
        assertEquals(0, service.available(full, "A").size());
        assertThrows(BizException.class, () -> service.adopt(full, "B", "owner", "CLERK", 2, null, "req2"));
        assertEquals("早班", db.queryForObject("SELECT name FROM mch_role", String.class));
        assertEquals(List.of("biz:order:create", "biz:review", "pay:cash:receive"),
                db.queryForList("SELECT perm_code FROM mch_role_point ORDER BY perm_code", String.class));
        assertThrows(BizException.class, () -> service.diff(full, "A", code));
        assertThrows(BizException.class, () -> service.draft(meta, "test", "ops", "OTHER", "管理员", List.of("*"), 0));
    }
}
