package ai.neargo.shop.food.scenario;

import ai.neargo.shop.food.service.support.ConfigReceipts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.food.service.impl.MenuServiceImpl;
import ai.neargo.shop.food.policy.MenuCompositionSource;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.dto.DisableMenuReq;
import ai.neargo.shop.food.dto.SetConfigStatusReq;
import java.util.function.BiFunction;
import ai.neargo.shop.food.policy.RecipePublicationSource;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.DishPresentation;
import ai.neargo.shop.food.dto.DishVO;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.food.dto.MenuCategoryInput;
import ai.neargo.shop.food.dto.MenuChannelBindingVO;
import ai.neargo.shop.food.dto.MenuCompositionVO;
import ai.neargo.shop.food.dto.MenuConfigResultVO;
import ai.neargo.shop.food.dto.MenuContextInput;
import ai.neargo.shop.food.dto.MenuItemInput;
import ai.neargo.shop.food.dto.MenuPublicationSnapshot;
import ai.neargo.shop.food.dto.MenuScheduleVO;
import ai.neargo.shop.food.dto.MenuVO;
import ai.neargo.shop.food.dto.WeekScheduleInput;
import ai.neargo.shop.food.dto.OptionGroupConfigVO;
import ai.neargo.shop.food.dto.PublicationSnapshot;
import ai.neargo.shop.food.entity.FnbConfigRevision;
import ai.neargo.shop.food.mapper.FoodMappers.MenuChannelBindingMapper;
import ai.neargo.shop.food.policy.MenuPublicationDocuments;
import ai.neargo.shop.food.policy.PublicationDocuments;
import ai.neargo.shop.food.spi.MenuChannelAuthorityPort;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import ai.neargo.shop.food.dto.RepublishConfigReq;
import ai.neargo.shop.food.dto.PublishConfigReq;
import ai.neargo.shop.food.dto.StationContracts.StationVO;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ModifierMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ModifierComponentMapper;
import ai.neargo.shop.food.policy.StationPublicationSource;
import ai.neargo.shop.food.policy.MenuPublicationSource;
import ai.neargo.shop.food.service.impl.ConfigRevisionServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

class CatalogPublicationServiceTest {
    @Test void stationAppendsFrozenRoutesAndReceiptReplaysAfterAuthorityOutage() {
        new ConfigRevisionServiceTest().run((c, f) -> {
            var station = mock(StationPublicationSource.class);
            var snapshot = new StationPublicationSource.Captured(
                    new StationVO("ST", 0, "DRAFT", "A", "吧台", "BAR", true, null),
                    List.of(new StationPublicationSource.Route("SKU", "MAKE", 1)), List.of("SKU"));
            when(station.capture(anyString(), anyString(), anyString(), anyBoolean())).thenReturn(snapshot);
            var goods = mock(GoodsCatalogQueryPort.class);
            when(goods.getSku(anyString(), anyString(), anyString())).thenAnswer(i -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return new GoodsCatalogQueryPort.SkuIdentityFact("SKU", "G", "E", "A", 0);
            });
            when(goods.getGoods(anyString(), anyString(), anyString())).thenReturn(new GoodsCatalogQueryPort.GoodsFact(
                    "G", "E", "A", "饮料", null, true, "APPROVED", 0,
                    List.of(new GoodsCatalogQueryPort.SkuFact("SKU", "中", 0))));
            when(station.currentVersion(anyString(), anyString(), anyString(), anyBoolean())).thenReturn(1L);
            var service = new ConfigRevisionServiceImpl(c.getBean(ConfigRevisionMapper.class),
                    c.getBean(ModifierMapper.class), c.getBean(ModifierComponentMapper.class),
                    c.getBean(OptionSpecPort.class),
                    c.getBean(ConfigReceipts.class), c.getBean(RequestIdempotencyPort.class),
                    c.getBean("foodOutboxPublisher", OutboxPublisher.class), c.getBean(ObjectMapper.class),
                    c.getBean(PlatformTransactionManager.class), goods, (e, ids) -> List.of(),
                    Clock.fixed(Instant.parse("2026-10-21T08:00:00Z"), ZoneOffset.UTC), null, null, null,
                    null, station, () -> null)
                    .withStoreMenus(mock(StoreMenuPort.class));
            var req = new PublishConfigReq(0L, OffsetDateTime.parse("2026-10-21T08:00:00Z"), null);
            var first = service.publishStation("E", "A", "ST", "actor", req, "station-publish");
            var content = service.getRevision("E", "A", first.publication().revisionNo());
            assertThat(JsonSnapshots.compact(content.definitionSnapshot())).contains("\"routeVersion\":1");
            when(station.capture(anyString(), anyString(), anyString(), anyBoolean())).thenReturn(
                    new StationPublicationSource.Captured(new StationVO("ST", 1, "DRAFT", "A", "新吧台", "BAR",
                            true, first.publication().revisionNo()),
                            List.of(new StationPublicationSource.Route("SKU", "MAKE", 1)), List.of("SKU")));
            var restored = service.republishRevision("E", "A", first.publication().revisionNo(), "actor",
                    new RepublishConfigReq(1L, req.effectiveAt(), "恢复原工位配置", "APR-RESTORE"), "restore");
            assertThat(restored.publication().revision()).isEqualTo(2);
            assertThat(f.sql().queryForObject("SELECT reason FROM fnb_operation_receipt WHERE action='REPUBLISH_CONFIG'",
                    String.class)).contains("APR-RESTORE", "恢复原工位配置");
            assertThat(service.getRevision("E", "A", restored.publication().revisionNo()).definitionSnapshot())
                    .isEqualTo(content.definitionSnapshot());
            assertThat(service.getRevision("E", "A", first.publication().revisionNo())).isEqualTo(content);
            when(goods.getSku(anyString(), anyString(), anyString())).thenThrow(new IllegalStateException("offline"));
            assertThat(service.publishStation("E", "A", "ST", "actor", req, "station-publish")).isEqualTo(first);
            assertThatThrownBy(() -> service.publishStation("E", "A", "ST", "actor", req, "new-command"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM ind_config_revision", Integer.class)).isEqualTo(2);
        });
    }
    @Test void historicalMenuCannotRepublishCancelledEmbeddedDependency() {
        menu(true,false,t -> {
            t.sql().update("UPDATE ind_config_revision SET status='CANCELLED' WHERE policy_version_no='DEP'");
            denied(t,"cancelled");
        });
    }
    @Test void historicalMenuCannotRepublishChangedEmbeddedDependencyHash() {
        menu(true,false,t -> {
            t.sql().update("UPDATE ind_config_revision SET snapshot_hash=? WHERE policy_version_no='DEP'","0".repeat(64));
            denied(t,"changed-hash");
        });
    }
    @Test void historicalMenuCannotRepublishDependencyOutsideCurrentStore() {
        menu(true,false,t -> {
            t.sql().update("UPDATE ind_config_revision SET scope_store_nos='[\"B\"]' WHERE policy_version_no='DEP'");
            denied(t,"wrong-store");
        });
    }
    @Test void historicalMenuCannotRepublishDisabledOrReboundLocalChannelDespiteUpstreamApproval() {
        menu(false,true,t -> {
            t.sql().update("UPDATE fnb_menu_channel_binding SET status='DISABLED' WHERE binding_no='BIND'");
            denied(t,"disabled");
            t.sql().update("UPDATE fnb_menu_channel_binding SET status='ACTIVE',external_store_ref='OTHER' "
                    +"WHERE binding_no='BIND'");
            denied(t,"rebound");
        });
    }
    @Test void historicalMenuRechecksLocalChannelAfterExternalAuthorityRead() {
        menu(false,true,t -> { t.disableDuringAuthority().set(true); denied(t,"raced-disable"); });
    }
    @Test void historicalMenuAcceptsCurrentEligibleChannelAndAppendsUnchangedFrozenDefinition() {
        menu(false,true,t -> {
            String bytes=t.sql().queryForObject("SELECT definition_snapshot FROM ind_config_revision "
                    +"WHERE policy_version_no='SOURCE'",String.class);
            var result=t.service().republishRevision("E","A","SOURCE","actor",restore(),"eligible");
            assertThat(result.publication().revision()).isEqualTo(2);
            assertThat(t.service().getRevision("E","A",result.publication().revisionNo()).definitionSnapshot())
                    .isEqualTo(bytes);
        });
    }
    @Test void publicationAndHistoricalRestoreRejectDistinctBindingsForTheSameChannelIdentity() {
        menu(false,true,t -> {
            overlappingChannels(t,"ACC");
            var counts=List.of("ind_config_revision","fnb_operation_receipt","sys_idempotent","sys_outbox").stream()
                    .map(table -> t.sql().queryForObject("SELECT COUNT(*) FROM "+table,Long.class)).toList();
            assertThatThrownBy(() -> t.service().publishMenu("E","A","MENU","actor",
                    new PublishConfigReq(1L,ConfigRevisionServiceTest.NOW,null),"same-channel-publish"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            assertThat(List.of("ind_config_revision","fnb_operation_receipt","sys_idempotent","sys_outbox").stream()
                    .map(table -> t.sql().queryForObject("SELECT COUNT(*) FROM "+table,Long.class)).toList())
                    .isEqualTo(counts);
            denied(t,"same-channel-restore");
        });
    }
    @Test void historicalRestoreRejectsDistinctBindingsForTheSameChannelIdentity() {
        menu(false,true,t -> { overlappingChannels(t,"ACC"); denied(t,"same-channel-only-restore"); });
    }
    @Test void genuinelyDifferentChannelAccountsCanPublishAndRestoreOverlappingExclusiveMenus() {
        menu(false,true,t -> {
            overlappingChannels(t,"DIFFERENT_ACCOUNT");
            assertThat(t.service().publishMenu("E","A","MENU","actor",
                    new PublishConfigReq(1L,ConfigRevisionServiceTest.NOW,null),"different-channel-publish"))
                    .isNotNull();
            assertThat(t.service().republishRevision("E","A","SOURCE","actor",restore(),
                    "different-channel-restore")).isNotNull();
        });
    }
    private static void overlappingChannels(HistoricalMenu t,String otherAccount) {
        var original=t.json().readValue(t.sql().queryForObject("SELECT definition_snapshot FROM ind_config_revision "
                +"WHERE policy_version_no='SOURCE'",String.class),MenuPublicationSnapshot.class);
        var current=channelSnapshot(original,"MENU","BIND","ACC",0);
        String document=MenuPublicationDocuments.freeze(t.json(),current);
        t.sql().update("UPDATE ind_config_revision SET definition_snapshot=?,snapshot_hash=? WHERE policy_version_no='SOURCE'",
                document,PublicationDocuments.hash(t.json(),document));
        var other=channelSnapshot(original,"OTHER_MENU","OTHER_BIND",otherAccount,0);
        t.revisions().append(revision(t.json(),"OTHER_REV","MENU","OTHER_MENU",4,
                MenuPublicationDocuments.freeze(t.json(),other)));
        ProductTables.menu(t.sql(),"E","A","OTHER_MENU","PUBLISHED");
        var working=channelSnapshot(original,"MENU","BIND","ACC",1).menu();
        when(t.menus().capture(anyString(),anyString(),anyString(),anyBoolean(),any(),any(),any()))
                .thenReturn(working);
        when(t.menus().skuNos(any())).thenReturn(List.of("SKU"));
        when(t.menus().goodsNos(any())).thenReturn(List.of("G"));
    }
    private static MenuPublicationSnapshot channelSnapshot(MenuPublicationSnapshot original,String number,
            String binding,String account,long version) {
        var previous=original.menu();
        var definition=new MenuConfigResultVO(new MenuVO(number,"A","Channel meal","TIME","UTC",0,"MEAL",
                "DRAFT",version,version),new MenuScheduleVO(null,null,
                        List.of(new WeekScheduleInput(3,"00:00","00:00",1)),List.of()),
                previous.definition().composition(),
                List.of(new MenuContextInput("CHANNEL","DELIVERY",binding,"PRICE")));
        var captured=new MenuPublicationSnapshot.Captured("E","A",definition,previous.dishes(),
                previous.itemOptions(),previous.dependencies(),List.of(new MenuChannelBindingVO(binding,number,"A",
                        "DELIVEROO",account,"EXT","ACTIVE",0L)));
        return new MenuPublicationSnapshot(4,"MENU",number,version,captured,
                original.skuFacts(),original.goodsFacts(),null);
    }
    @Test void reenabledMenuStaysHiddenUntilPublishedAgainEvenPastOldSchedules() {
        menu(false,false,t -> {
            var later=ConfigRevisionServiceTest.NOW.plusHours(1);
            var scheduled=t.revisions().findRevision("E","SOURCE");
            scheduled.setRevisionNo("SCHEDULED"); scheduled.setRevision(2L);
            scheduled.setEffectiveAt(later.toLocalDateTime());
            t.revisions().append(scheduled);
            assertThat(current(t,ConfigRevisionServiceTest.NOW)).isEqualTo("SOURCE");
            var s=t.menuService();
            s.disableMenu("E","A","MENU","actor",new DisableMenuReq(0L,"门店停售"),"stop");
            var request=new SetConfigStatusReq("MENU",1L,"DRAFT","恢复售卖");
            for(var denied:List.of(new SetConfigStatusReq("MENU",0L,"DRAFT","恢复售卖"),request)) {
                code(() -> s.setStatusMenu("E",denied==request?"B":"A","actor",denied,"denied"),
                        denied==request?ErrorCode.NOT_FOUND:ErrorCode.CONFLICT);
            }
            code(() -> s.setStatusMenu("E","A","actor",new SetConfigStatusReq("MENU",1L,"PUBLISHED","恢复售卖"),
                    "target"),ErrorCode.BAD_REQUEST);
            var enabled=s.setStatusMenu("E","A","actor",request,"enable");
            assertThat(enabled.menu().status()).isEqualTo("DRAFT");
            assertThat(enabled.menu().version()).isEqualTo(2);
            assertThat(s.setStatusMenu("E","A","actor",request,"enable")).isEqualTo(enabled);
            assertThat(t.sql().queryForObject("SELECT reason FROM fnb_operation_receipt WHERE action='ENABLE_MENU'",
                    String.class)).isEqualTo("恢复售卖");
            code(() -> s.setStatusMenu("E","A","actor",new SetConfigStatusReq("MENU",2L,"DRAFT","恢复售卖"),
                    "again"),ErrorCode.CONFLICT);
            for(var at:List.of(ConfigRevisionServiceTest.NOW,later.plusHours(1))) {
                code(() -> current(t,at),ErrorCode.NOT_FOUND);
            }
            var published=t.service().republishRevision("E","A","SOURCE","actor",restore(),"publish-again")
                    .publication().revisionNo();
            assertThat(current(t,ConfigRevisionServiceTest.NOW)).isEqualTo(published);
            assertThat(current(t,later.plusHours(1))).isEqualTo(published);
        });
    }
    private static String current(HistoricalMenu t,OffsetDateTime at) {
        return t.service().resolveRevision("E","A","MENU","MENU",at).publication().revisionNo();
    }
    private static void code(Runnable call,ErrorCode expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
    @Test void disabledRecipeHasNoUsableRevisionForNewMenuPublications() {
        menu(false,false,t -> {
            var row=t.revisions().findRevision("E","SOURCE");
            row.setRevisionNo("RECIPE_REV"); row.setConfigKind("RECIPE"); row.setConfigNo("R1");
            t.revisions().append(row);
            var seen=new ArrayList<Object>();
            when(t.menus().capture(anyString(),anyString(),anyString(),anyBoolean(),any(),any(),any()))
                    .thenAnswer(i -> {
                        BiFunction<String,String,FnbConfigRevision> selected=i.getArgument(4);
                        seen.add(selected.apply("RECIPE","R1"));
                        throw BizException.of(ErrorCode.BAD_REQUEST);
                    });
            for(boolean disabled:new boolean[]{false,true}) {
                when(t.recipes().disabled("E","A","R1")).thenReturn(disabled);
                assertThatThrownBy(() -> t.service().publishMenu("E","A","MENU","actor",
                        new PublishConfigReq(1L,ConfigRevisionServiceTest.NOW,null),"recipe-"+disabled))
                        .isInstanceOf(BizException.class);
            }
            assertThat(seen).hasSize(2);
            assertThat(seen.get(0)).isNotNull(); assertThat(seen.get(1)).isNull();
        });
    }
    record HistoricalMenu(ConfigRevisionServiceImpl service,JdbcTemplate sql,AtomicBoolean disableDuringAuthority,
            ObjectMapper json,ConfigRevisionMapper revisions,MenuPublicationSource menus,
            RecipePublicationSource recipes,MenuServiceImpl menuService) { }
    private static RepublishConfigReq restore() {
        return new RepublishConfigReq(1L,ConfigRevisionServiceTest.NOW,"Restore historical menu",null);
    }
    private static void denied(HistoricalMenu t,String key) {
        var counts=List.of("ind_config_revision","fnb_operation_receipt","sys_idempotent","sys_outbox").stream()
                .map(table -> t.sql().queryForObject("SELECT COUNT(*) FROM "+table,Long.class)).toList();
        assertThatThrownBy(() -> t.service().republishRevision("E","A","SOURCE","actor",restore(),key))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(List.of("ind_config_revision","fnb_operation_receipt","sys_idempotent","sys_outbox").stream()
                .map(table -> t.sql().queryForObject("SELECT COUNT(*) FROM "+table,Long.class)).toList())
                .isEqualTo(counts);
    }
    private void menu(boolean dependency,boolean channel,Consumer<HistoricalMenu> test) {
        new ConfigRevisionServiceTest().run((c,f) -> {
            var json=c.getBean(ObjectMapper.class); var revisions=c.getBean(ConfigRevisionMapper.class);
            f.sql().execute("CREATE TABLE fnb_menu_channel_binding (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                    +"tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),created_at DATETIME(3),"
                    +"created_by VARCHAR(32),updated_at DATETIME(3),updated_by VARCHAR(32),version BIGINT DEFAULT 0,"
                    +"deleted INT DEFAULT 0,binding_no VARCHAR(32),menu_no VARCHAR(32),store_no VARCHAR(32),"
                    +"provider VARCHAR(32),channel_account_ref VARCHAR(64),external_store_ref VARCHAR(64),"
                    +"status VARCHAR(16))");
            ProductTables.menu(f.sql(),"E","A","MENU","PUBLISHED");
            var template=c.getBean(SqlSessionTemplate.class);
            if(!template.getConfiguration().hasMapper(MenuChannelBindingMapper.class))
                template.getConfiguration().addMapper(MenuChannelBindingMapper.class);
            var deps=new ArrayList<MenuPublicationSnapshot.Dependency>();
            if(dependency) {
                var group=new PublicationSnapshot(1,"OPTION_GROUP","GROUP",0,null,
                        new OptionGroupConfigVO("GROUP","OPTION_GROUP",0,"DRAFT",new OptionGroupConfigVO.Data(
                                "Group",BigDecimal.ZERO,BigDecimal.ONE,null,Map.of(),List.of())),
                        List.of(),List.of(),List.of(),null);
                String bytes=PublicationDocuments.freeze(json,group);
                var row=revision(json,"DEP","OPTION_GROUP","GROUP",1,bytes); revisions.append(row);
                deps.add(new MenuPublicationSnapshot.Dependency("DEP","OPTION_GROUP","GROUP",1,1,
                        row.getContentHash(),bytes));
            }
            var groups=dependency?List.of("GROUP"):List.<String>of();
            var item=new MenuItemInput("ITEM","G",0,true,"EXPLICIT",List.of("SKU"),"REPLACE",groups,List.of());
            var definition=new MenuConfigResultVO(new MenuVO("MENU","A","Menu","TIME","UTC",0,null,"DRAFT",0L,0L),
                    new MenuScheduleVO(null,null,List.of(),List.of()),new MenuCompositionVO(List.of(
                            new MenuCategoryInput("CAT","Category",0,List.of(item)))),List.of(channel
                    ?new MenuContextInput("CHANNEL","DELIVERY","BIND","PRICE")
                    :new MenuContextInput("POS","DINE_IN",null,null)));
            var bindings=channel?List.of(new MenuChannelBindingVO("BIND","MENU","A","DELIVEROO","ACC","EXT",
                    "ACTIVE",0L)):List.<MenuChannelBindingVO>of();
            if(channel) f.sql().update("INSERT INTO fnb_menu_channel_binding(entity_no,binding_no,menu_no,store_no,"
                    +"provider,channel_account_ref,external_store_ref,status) "
                    +"VALUES ('E','BIND','MENU','A','DELIVEROO','ACC','EXT','ACTIVE')");
            var captured=new MenuPublicationSnapshot.Captured("E","A",definition,List.of(new DishVO("G","SINGLE",0,
                    new DishPresentation(null,List.of(),List.of(),List.of(),List.of()),
                    new MeasurementPolicy("EA","COUNT",0,null),0,0)),
                    List.of(new MenuPublicationSnapshot.ItemOptions("ITEM",groups)),deps,bindings);
            var sku=new GoodsCatalogQueryPort.SkuIdentityFact("SKU","G","E","A",0);
            var product=new GoodsCatalogQueryPort.GoodsFact("G","E","A","Goods",null,true,"APPROVED",0,
                    List.of(new GoodsCatalogQueryPort.SkuFact("SKU","Size",0)));
            var snapshot=new MenuPublicationSnapshot(4,"MENU","MENU",0,captured,List.of(sku),List.of(product),null);
            String bytes=MenuPublicationDocuments.freeze(json,snapshot);
            MenuPublicationDocuments.validate(json,"MENU",bytes);
            revisions.append(revision(json,"SOURCE","MENU","MENU",4,bytes));
            var menus=mock(MenuPublicationSource.class); var recipes=mock(RecipePublicationSource.class);
            when(menus.currentVersion(anyString(),anyString(),anyString(),anyBoolean())).thenReturn(1L);
            var goods=mock(GoodsCatalogQueryPort.class);
            when(goods.getSku(anyString(),anyString(),anyString())).thenAnswer(i -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); return sku;
            });
            when(goods.getGoods(anyString(),anyString(),anyString())).thenAnswer(i -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); return product;
            });
            var disable=new AtomicBoolean();
            MenuChannelAuthorityPort authority=new MenuChannelAuthorityPort() {
                @Override public boolean authorized(String e,String s,String p,String a,String x) {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    if(disable.getAndSet(false))
                        f.sql().update("UPDATE fnb_menu_channel_binding SET status='DISABLED'");
                    return true;
                }
                @Override public boolean pricePolicyAuthorized(String e,String s,String b,String p) {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); return true;
                }
            };
            var service=new ConfigRevisionServiceImpl(revisions,c.getBean(ModifierMapper.class),
                    c.getBean(ModifierComponentMapper.class),c.getBean(OptionSpecPort.class),
                    c.getBean(ConfigReceipts.class),
                    c.getBean(RequestIdempotencyPort.class),c.getBean("foodOutboxPublisher",OutboxPublisher.class),json,
                    c.getBean(PlatformTransactionManager.class),goods,(e,ids) -> List.of(),
                    Clock.fixed(ConfigRevisionServiceTest.NOW.toInstant(),ZoneOffset.UTC),null,recipes,null,menus,null,
                    () -> authority,template.getMapper(MenuChannelBindingMapper.class))
                    .withStoreMenus(ProductTables.menus(template,json));
            var port=ProductTables.menus(template,json);
            var menuService=new MenuServiceImpl(port,c.getBean(StorePolicyMapper.class),
                    c.getBean(ConfigReceipts.class),c.getBean(RequestIdempotencyPort.class),
                    (event,options) -> null,json,c.getBean(PlatformTransactionManager.class),
                    Clock.fixed(ConfigRevisionServiceTest.NOW.toInstant(),ZoneOffset.UTC),
                    new MenuCompositionSource(port,goods,c.getBean(OptionSpecPort.class)),
                    template.getMapper(MenuChannelBindingMapper.class),() -> authority);
            menuService.setRevisions(revisions);
            test.accept(new HistoricalMenu(service,f.sql(),disable,json,revisions,menus,recipes,menuService));
        });
    }
    private static FnbConfigRevision revision(ObjectMapper json,String rev,String kind,String number,int schema,
            String document) {
        var row=new FnbConfigRevision(); row.setEntityNo("E"); row.setCreatedBy("actor"); row.setRevisionNo(rev);
        row.setConfigKind(kind); row.setConfigNo(number); row.setRevision(1L); row.setContentSchema(schema);
        row.setDefinitionSnapshot(document); row.setContentHash(PublicationDocuments.hash(json,document));
        row.setEffectiveAt(ConfigRevisionServiceTest.NOW.toLocalDateTime()); row.setScopeStoreNos("[\"A\"]");
        row.setStatus("EFFECTIVE"); return row;
    }

}
