package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Benefit;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Rule;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Schedule;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Trigger;
import ai.neargo.shop.promotion.dto.UnifiedActivityViews.SaveDraft;
import ai.neargo.shop.promotion.service.ActivityVersionService;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 建活动时门店号要核对：是不是本主体的店，是不是这个人能管的店。 */
@SpringBootTest(properties = {"shop.promotion.activity.enabled=true", "shop.promotion.presets.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:activity-store-scope;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class UnifiedActivityStoreScopeTest {

    @Autowired private ActivityVersionService activities;
    @Autowired private JdbcTemplate db;

    private final String entity = "M-ASC-" + key().substring(0, 12);
    private final String mine = store(entity);
    private final String sibling = "S-ASC-" + key().substring(0, 12);

    private static String key() {
        return "K" + UUID.randomUUID().toString().replace("-", "");
    }

    private static String store(String owner) {
        return "S-" + owner;
    }

    private void merchant(String entityNo, String... stores) {
        db.update("INSERT INTO mch_entity(entity_no,owner_user_no,name,status,tenant_no,created_at,updated_at)"
                + " VALUES (?,?,'scope','ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", entityNo, "U-" + entityNo);
        for (String no : stores) {
            db.update("INSERT INTO mch_store(store_no,entity_no,name,status,tenant_no,created_at,updated_at)"
                    + " VALUES (?,?,'scope','ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", no, entityNo);
        }
    }

    private void save(Set<String> allowed, String... stores) {
        var rule = new Rule(1, new Trigger("AMOUNT", 1000L, null),
                List.of(new Benefit("CUT", 100L, null, null, null)), List.of());
        var definition = new UnifiedActivityDefinition("满额优惠", "ORDER", "AP009", 1,
                new RedemptionScope("STORES", List.of(stores)), null,
                new Schedule("ALWAYS_ON", Instant.now(), null, "UTC", List.of(), null, null), rule, 10L, 1000L, 1, "TWD");
        activities.saveDraft(new ActivityActor("MAIN", entity, "U-ASC", allowed), new SaveDraft(null, null, definition), key());
    }

    private void refused(ErrorCode code, Set<String> allowed, String... stores) {
        assertThatThrownBy(() -> save(allowed, stores)).extracting(e -> ((BizException) e).errorCode()).isEqualTo(code);
    }

    @Test
    @DisplayName("别家的店、不存在的店、自己管不着的店都不能选")
    void storesMustBelongToTheMerchantAndTheActor() {
        String other = "M-ASC-" + key().substring(0, 12);
        merchant(entity, mine, sibling);
        merchant(other, store(other));

        save(null, mine, sibling);
        save(Set.of(mine), mine);
        refused(ErrorCode.NOT_FOUND, null, store(other));
        refused(ErrorCode.NOT_FOUND, null, mine, "S-NOBODY");
        refused(ErrorCode.FORBIDDEN, Set.of(mine), mine, sibling);

        assertThat(db.queryForObject("SELECT COUNT(*) FROM pmt_activity WHERE entity_no=?", Integer.class, entity)).isEqualTo(2);
    }
}
