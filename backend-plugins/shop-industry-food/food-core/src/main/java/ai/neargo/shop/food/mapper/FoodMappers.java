package ai.neargo.shop.food.mapper;
import ai.neargo.shop.food.dto.BusinessShareContracts.MembershipScope;
import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.food.dto.ProductionContracts.ListQuery;
import ai.neargo.shop.food.entity.FnbBusinessDay;
import ai.neargo.shop.food.entity.FnbCloseBalance;
import ai.neargo.shop.food.entity.FnbCloseRun;
import ai.neargo.shop.food.entity.FnbCloseException;
import ai.neargo.shop.food.entity.FnbCloseAdjustment;
import ai.neargo.shop.food.entity.FnbFeeSourceBinding;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbPrintFact;
import ai.neargo.shop.food.entity.FnbNoticeDelivery;
import ai.neargo.shop.food.entity.FnbNoticeRule;
import ai.neargo.shop.food.entity.FnbCourse;

import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbQueueTicket;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.entity.FnbChargeIntent;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderException;
import ai.neargo.shop.food.entity.FnbReservationPreorder;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbOrderLinePortion;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.food.entity.FnbCoreLineAllocation;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbStation;
import java.time.LocalDateTime;
import java.util.Collection;
import ai.neargo.shop.food.entity.FnbCheckCart;
import ai.neargo.shop.food.entity.FnbCheckCartItem;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbReturnAction;
import ai.neargo.shop.food.entity.FnbMenuChannelBinding;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbConfigRevision;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbRecipe;
import ai.neargo.shop.food.entity.FnbRecipeAdjustment;
import ai.neargo.shop.food.entity.FnbRecipeLine;
import ai.neargo.shop.food.entity.FnbReservation;
import ai.neargo.shop.food.entity.FnbSeat;
import ai.neargo.shop.food.entity.FnbServiceCalendar;
import ai.neargo.shop.food.entity.FnbStorePolicy;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableArea;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.entity.FnbTableOperation;
import ai.neargo.shop.food.entity.FnbTableToken;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 按实际落地的持久化资源增加嵌套 Mapper，不预生成全域空壳。 */
public final class FoodMappers {
    private FoodMappers() {
    }

    public interface CheckCartMapper extends IndustryTableMapper<FnbCheckCart> {
        @Select("SELECT COUNT(*) FROM fnb_order_batch WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND cart_no=#{cart} AND deleted=0 AND status IN "
                + "('PREPARED','PLACING','UNKNOWN','BOUND','ACCEPTED','" + FnbReturn.CANCEL_PENDING + "')")
        long activePlacementCount(@Param("entity") String entity, @Param("cart") String cart);
        /** 拿这个版本的车送单、后来作废的批次数 */
        @Select("SELECT COUNT(*) FROM fnb_order_batch WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND cart_no=#{cart} AND cart_version=#{version} AND deleted=0 AND status IN ('FAILED','CANCELLED')")
        long voidedPlacementCount(@Param("entity") String entity, @Param("cart") String cart,
                @Param("version") long version);
        /** 这辆车名下已下单、还没付的先付批次数 */
        @Select("SELECT COUNT(*) FROM fnb_order_batch WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND cart_no=#{cart} AND deleted=0 AND status='BOUND' AND pay_mode='PREPAY'")
        long unpaidPlacementCount(@Param("entity") String entity, @Param("cart") String cart);
        /**
         * 这辆车名下已经送出的批次数：有的话车该是关着的。先付堂食的批次绑定后还没付，不算（付清受理才算），
         * 车留在「提交中」，超时作废时才能解锁（TDD-餐饮先付堂食 §2.2）。
         */
        @Select("SELECT COUNT(*) FROM fnb_order_batch WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND cart_no=#{cart} AND deleted=0 AND (status='ACCEPTED' OR status='BOUND' "
                + "AND NOT (pay_mode='PREPAY' AND fulfillment='DINE_IN'))")
        long acceptedPlacementCount(@Param("entity") String entity, @Param("cart") String cart);
        /** 后付不建零售订单的批次受理后没有订单对应，也算已送出。 */
        @Select("SELECT COUNT(*) FROM fnb_order_batch b LEFT JOIN fnb_core_order_binding o "
                + "ON o.tenant_no=b.tenant_no AND o.entity_no=b.entity_no AND o.batch_no=b.batch_no AND o.deleted=0 "
                + "WHERE b.tenant_no='MAIN' AND b.entity_no=#{entity} AND b.store_no=#{store} "
                + "AND b.cart_no=#{cart} AND b.buyer_no=#{buyer} AND b.deleted=0 "
                + "AND (b.status IN ('BOUND','ACCEPTED') AND o.status='BOUND' "
                + "OR b.status='ACCEPTED' AND o.batch_no IS NULL)")
        long submittedBuyerBindingCount(@Param("entity") String entity, @Param("store") String store,
                @Param("cart") String cart, @Param("buyer") String buyer);
    }

    public interface SettlementMapper extends TradeTableMapper<FnbSettlement> {
        @Select("SELECT COUNT(*) FROM fnb_return WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND batch_no=#{batch} AND deleted=0 AND status NOT IN ('REJECTED','CANCELLED') "
                + "AND (status<>'CLOSED' OR financial_status IS NULL OR financial_status<>'NONE')")
        long localReturnCount(@Param("entity") String entity, @Param("batch") String batch);

        /**
         * 订单改造 V2：这桌有没有正在结帐（已冻结、收款中）的后付结帐单；有就不再加菜、不再结第二次。
         * 后付结帐单的 {@code quote_ref} 是 {@code CHECK:<账单号>}（见 DiningPostpayCheckout）。
         */
        @Select("SELECT COUNT(*) FROM fnb_settlement WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND quote_ref=CONCAT('CHECK:', #{check}) AND deleted=0 AND status IN ('FROZEN','COLLECTING')")
        long activeCheckoutCount(@Param("entity") String entity, @Param("check") String check);

        /** 这桌在交易库留下的事实：结帐明细与退菜，历史的、异常删除的也算。 */
        @Select("SELECT (SELECT COUNT(*) FROM fnb_settlement_item WHERE entity_no=#{entity} AND check_no=#{check})"
                + "+(SELECT COUNT(*) FROM fnb_return WHERE entity_no=#{entity} AND check_no=#{check})")
        long checkFacts(@Param("entity") String entity, @Param("check") String check);
    }
    public interface SettlementItemMapper extends TradeTableMapper<FnbSettlementItem> {
        @Select("SELECT COUNT(*) FROM fnb_settlement_item i JOIN fnb_settlement s ON s.tenant_no=i.tenant_no "
                + "AND s.entity_no=i.entity_no AND s.settlement_no=i.settlement_no WHERE i.tenant_no='MAIN' "
                + "AND i.entity_no=#{entity} AND s.store_no=#{store} AND i.payment_root_no=#{root} "
                + "AND i.scope_key=#{scope} AND i.deleted=0 AND s.deleted=0 "
                + "AND s.status IN ('FROZEN','COLLECTING','SETTLED')")
        long activeFullScopeCount(@Param("entity") String entity, @Param("store") String store,
                @Param("root") String root, @Param("scope") String scope);
    }
    public interface ChargeIntentMapper extends TradeTableMapper<FnbChargeIntent> { }

    public interface OrderBatchMapper extends IndustryTableMapper<FnbOrderBatch> {
        /** 这段时间里受理、不是定时出品的批次（补建出品单的候选）。 */
        @Select("SELECT entity_no,store_no,batch_no FROM fnb_order_batch WHERE status='ACCEPTED' AND deleted=0 "
                + "AND scheduled_at IS NULL AND accepted_at>=#{from} AND accepted_at<#{to} ORDER BY id LIMIT #{limit}")
        List<FnbOrderBatch> acceptedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                @Param("limit") int limit);

        /** 有零售订单的堂食、配送批次，{@code until} 之前交接过、还没记「已报零售」的。库存由餐饮自己占的不算。 */
        @Select("SELECT b.entity_no,b.store_no,b.batch_no FROM fnb_order_batch b WHERE b.status='ACCEPTED' "
                + "AND b.deleted=0 AND b.accepted_at>=#{from} AND b.fulfillment IN ('DINE_IN','DELIVERY') "
                + "AND b.stock_status IS NULL AND EXISTS (SELECT 1 FROM fnb_core_order_binding c "
                + "WHERE c.entity_no=b.entity_no AND c.batch_no=b.batch_no AND c.status='BOUND' AND c.deleted=0) "
                + "AND EXISTS (SELECT 1 FROM fnb_kitchen_ticket k "
                + "JOIN fnb_kitchen_task t ON t.entity_no=k.entity_no AND t.ticket_no=k.ticket_no "
                + "JOIN fnb_kitchen_event e ON e.entity_no=t.entity_no AND e.task_no=t.task_no "
                + "WHERE k.entity_no=b.entity_no AND k.batch_no=b.batch_no AND k.kind='MAKE' "
                + "AND e.event_type='CUSTODY_HANDOVER' AND e.custody_snapshot IS NOT NULL AND e.created_at<#{until} "
                + "AND NOT EXISTS (SELECT 1 FROM fnb_operation_receipt r WHERE r.entity_no=b.entity_no "
                + "AND r.store_no=b.store_no AND r.object_type='ORDER_BATCH' AND r.object_no=b.batch_no "
                + "AND r.action='HANDOVER_REPORTED' AND r.deleted=0 AND LOCATE(r.request_no,e.custody_snapshot)>0)) "
                + "ORDER BY b.id LIMIT #{limit}")
        List<FnbOrderBatch> unreportedHandovers(@Param("from") LocalDateTime from,
                @Param("until") LocalDateTime until, @Param("limit") int limit);

        /** 这段时间里受理、不是定时出品、没有出品单也没记过异常的批次（要人处理的候选）。 */
        @Select("SELECT b.entity_no,b.store_no,b.batch_no,b.check_no,b.table_no,b.accepted_at,b.frozen_request "
                + "FROM fnb_order_batch b WHERE b.status='ACCEPTED' AND b.deleted=0 AND b.scheduled_at IS NULL "
                + "AND b.accepted_at>=#{from} AND b.accepted_at<#{to} "
                + "AND NOT EXISTS (SELECT 1 FROM fnb_kitchen_ticket t WHERE t.entity_no=b.entity_no "
                + "AND t.batch_no=b.batch_no AND t.kind='MAKE') "
                + "AND NOT EXISTS (SELECT 1 FROM fnb_order_exception x WHERE x.entity_no=b.entity_no "
                + "AND x.store_no=b.store_no AND x.kind='KITCHEN_OVERDUE' AND x.source_no=b.batch_no) ORDER BY b.id LIMIT #{limit}")
        List<FnbOrderBatch> acceptedWithoutTicket(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                @Param("limit") int limit);

        /** 绑定了零售订单、还没付的先付批次，堂食与自提（超时作废的候选），最久没动的在前。 */
        @Select("SELECT entity_no,store_no,batch_no FROM fnb_order_batch WHERE status='BOUND' AND deleted=0 "
                + "AND pay_mode='PREPAY' AND check_no IS NULL AND updated_at<#{before} "
                + "ORDER BY updated_at,id LIMIT #{limit}")
        List<FnbOrderBatch> unpaidPrepaid(@Param("before") LocalDateTime before, @Param("limit") int limit);

        /** 批次所在门店与状态：出品在行业库，按批次号回交易库取门店与接单状态（不联表）。 */
        record BatchState(String batchNo, String storeNo, String status, LocalDateTime acceptedAt) {}

        @Select("<script>SELECT batch_no,store_no,status,accepted_at FROM fnb_order_batch "
                + "WHERE tenant_no='MAIN' AND entity_no=#{entity} AND deleted=0 AND batch_no IN "
                + "<foreach collection='batches' item='b' open='(' separator=',' close=')'>#{b}</foreach>"
                + "</script>")
        List<BatchState> states(@Param("entity") String entity, @Param("batches") Collection<String> batches);
    }
    public interface CoreOrderBindingMapper extends IndustryTableMapper<FnbCoreOrderBinding> { }
    public interface OrderLineMapper extends IndustryTableMapper<FnbOrderLine> {
        /** 某门店某 SKU 的点菜行：出品耗料按商品筛选时先在交易库取行号，再到行业库取事件。 */
        @Select("SELECT l.food_line_no FROM fnb_order_line l JOIN fnb_order_batch b ON b.tenant_no=l.tenant_no "
                + "AND b.entity_no=l.entity_no AND b.batch_no=l.batch_no AND b.deleted=0 "
                + "WHERE l.tenant_no='MAIN' AND l.entity_no=#{entity} AND b.store_no=#{store} "
                + "AND l.sku_no=#{sku} AND l.deleted=0")
        List<String> lineNosBySku(@Param("entity") String entity, @Param("store") String store,
                @Param("sku") String sku);

        /** 一批里每道菜现在归哪张帐单，规则同 {@link CheckMapper#owned}；分到几桌的一桌一行，homeCheckNo 是没分出去的那桌。 */
        @Select("SELECT l.food_line_no," + DishOwnership.OWNER + " AS check_no," + DishOwnership.HOME + " AS home_check_no"
                + " FROM fnb_order_batch b"
                + " JOIN fnb_order_line l ON l.entity_no=b.entity_no AND l.batch_no=b.batch_no AND l.deleted=0"
                + " LEFT JOIN fnb_check_line_membership lm ON lm.entity_no=b.entity_no AND lm.deleted=0"
                + " AND lm.active_line_no=l.food_line_no"
                + " LEFT JOIN fnb_check_batch_membership bm ON bm.entity_no=b.entity_no AND bm.batch_no=b.batch_no"
                + " AND bm.deleted=0 AND bm.detached_at IS NULL"
                + DishOwnership.JOIN_PORTIONS
                + " WHERE b.tenant_no='MAIN' AND b.deleted=0 AND b.entity_no=#{entity} AND b.batch_no=#{batch}"
                + " GROUP BY l.id,l.food_line_no," + DishOwnership.OWNER + "," + DishOwnership.HOME + " ORDER BY l.id")
        List<DishOwner> owners(@Param("entity") String entity, @Param("batch") String batch);
        record DishOwner(String foodLineNo, String checkNo, String homeCheckNo) { }
    }
    public interface CoreLineAllocationMapper extends IndustryTableMapper<FnbCoreLineAllocation> { }
    public interface OrderComponentMapper extends IndustryTableMapper<FnbOrderComponent> { }

    public interface CheckCartItemMapper extends IndustryTableMapper<FnbCheckCartItem> {
        @Select("SELECT * FROM fnb_check_cart_item WHERE entity_no=#{entity} AND cart_no=#{cart} "
                + "AND source_line_ref=#{source} FOR UPDATE")
        FnbCheckCartItem history(@Param("entity") String entity, @Param("cart") String cart,
                @Param("source") String source);
        @Update("UPDATE fnb_check_cart_item SET qty=#{qty},seat_no=#{seat},course_no=#{course},"
                + "selection=#{selection},deleted=#{deleted},version=version+1,updated_by=#{actor},"
                + "updated_at=#{at} WHERE entity_no=#{entity} AND cart_no=#{cart} AND source_line_ref=#{source}")
        int retain(@Param("entity") String entity, @Param("cart") String cart, @Param("source") String source,
                @Param("qty") BigDecimal qty, @Param("seat") String seat, @Param("course") String course,
                @Param("selection") String selection, @Param("deleted") int deleted,
                @Param("actor") String actor, @Param("at") LocalDateTime at);
    }

    public interface RecipeAdjustmentMapper extends IndustryTableMapper<FnbRecipeAdjustment> {
        @Delete("DELETE FROM fnb_recipe_adjustment WHERE entity_no=#{entity} AND recipe_no=#{recipe}")
        int replaceDraftRows(@Param("entity") String entity, @Param("recipe") String recipe);
    }







    public interface RecipeMapper extends IndustryTableMapper<FnbRecipe> { }
    public interface RecipeLineMapper extends IndustryTableMapper<FnbRecipeLine> {
        @Delete("DELETE FROM fnb_recipe_line WHERE entity_no=#{entity} AND recipe_no=#{recipe}")
        int replaceDraftRows(@Param("entity") String entity, @Param("recipe") String recipe);
    }

    /**
     * No generic update/delete API is exposed for publication facts.
     *
     * <p>配置修订已并入行业配置修订 ind_config_revision（TDD §2.5）：revision_no→policy_version_no、
     * config_no→policy_no、revision→revision_index、content_schema→schema_version、content_hash→snapshot_hash。
     * 查询按旧列名取别名（{@link #COLUMNS}），实体与服务不变；写入显式填 tenant_no='MAIN'（唯一键不约束空值）。
     */
    public interface ConfigRevisionMapper {
        String COLUMNS = "r.id,r.tenant_no,r.entity_no,r.created_at,r.created_by,r.updated_at,r.updated_by,"
                + "r.version,r.deleted,r.policy_version_no AS revision_no,r.config_kind,r.policy_no AS config_no,"
                + "r.revision_index AS revision,r.schema_version AS content_schema,r.definition_snapshot,"
                + "r.snapshot_hash AS content_hash,r.effective_at,r.status,r.previous_revision_no,r.scope_store_nos";
        // Fetch only timeline metadata; materialize large immutable JSON only for intersecting effective windows.
        // 菜单号由交易库的 MenuStoreMapper#activeMenuNos 给出，这里只查行业库的发布修订。
        @Select("<script>SELECT r.policy_version_no AS revision_no,r.entity_no,r.config_kind,"
                + "r.policy_no AS config_no,r.revision_index AS revision,r.effective_at,"
                + "r.status,r.scope_store_nos FROM ind_config_revision r "
                + "WHERE r.tenant_no='MAIN' AND r.entity_no=#{entity} AND r.config_kind='MENU' AND r.deleted=0 "
                + "AND r.status!='CANCELLED' AND r.policy_no IN "
                + "<foreach collection='menus' item='m' open='(' separator=',' close=')'>#{m}</foreach> "
                + "ORDER BY r.policy_no,r.effective_at,r.revision_index</script>")
        List<FnbConfigRevision> menuTimeline(@Param("entity") String entity, @Param("menus") Collection<String> menus);

        @Select("SELECT " + COLUMNS + " FROM ind_config_revision r WHERE r.tenant_no='MAIN' "
                + "AND r.entity_no=#{entity} AND r.config_kind=#{kind} "
                + "AND r.policy_no=#{number} AND r.deleted=0 ORDER BY r.revision_index DESC")
        List<FnbConfigRevision> findObject(@Param("entity") String entity, @Param("kind") String kind,
                @Param("number") String number);
        @Select("SELECT " + COLUMNS + " FROM ind_config_revision r WHERE r.tenant_no='MAIN' "
                + "AND r.entity_no=#{entity} AND r.policy_version_no=#{number} AND r.deleted=0")
        FnbConfigRevision findRevision(@Param("entity") String entity, @Param("number") String number);
        @Insert("INSERT INTO ind_config_revision(tenant_no,entity_no,created_at,created_by,updated_at,updated_by,"
                + "policy_version_no,config_kind,policy_no,revision_index,schema_version,definition_snapshot,snapshot_hash,"
                + "effective_at,status,previous_revision_no,scope_store_nos) VALUES('MAIN',#{entityNo},CURRENT_TIMESTAMP(3),"
                + "#{createdBy},CURRENT_TIMESTAMP(3),#{createdBy},#{revisionNo},#{configKind},#{configNo},#{revision},"
                + "#{contentSchema},#{definitionSnapshot},#{contentHash},#{effectiveAt},#{status},"
                + "#{previousRevisionNo},#{scopeStoreNos})")
        int append(FnbConfigRevision row);

        /** 只删刚写进去、发布没做成的修订。 */
        @Delete("DELETE FROM ind_config_revision WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND policy_version_no=#{number}")
        int discard(@Param("entity") String entity, @Param("number") String number);

        /** 中断留下的修订可能已被别的配置引用，只取消不删。 */
        @Update("UPDATE ind_config_revision SET status='CANCELLED',version=version+1 WHERE tenant_no='MAIN' "
                + "AND entity_no=#{entity} AND policy_version_no=#{number} AND deleted=0")
        int cancel(@Param("entity") String entity, @Param("number") String number);
    }

    public interface TableTokenMapper extends IndustryTableMapper<FnbTableToken> { }

    public interface GuestSessionMapper extends IndustryTableMapper<FnbGuestSession> { }

    public interface CheckMapper extends IndustryTableMapper<FnbCheck> {
        // Presence is intentionally fail-closed, including historical or anomalously deleted facts.
        @Select("SELECT (SELECT COUNT(*) FROM fnb_order_batch WHERE entity_no=#{entity} AND check_no=#{check})"
                +"+(SELECT COUNT(*) FROM fnb_check_batch_membership WHERE entity_no=#{entity} AND check_no=#{check})"
                +"+(SELECT COUNT(*) FROM fnb_check_line_membership WHERE entity_no=#{entity} AND check_no=#{check})"
                +"+(SELECT COUNT(*) FROM fnb_order_line_portion WHERE entity_no=#{entity} AND check_no=#{check})")
        long orderFacts(@Param("entity") String entity,@Param("check") String check);
        /** 还占着这张帐单的购物车：正在提交的、状态不明的，和开着而且里面有菜的。空车不算。 */
        @Select("SELECT COUNT(*) FROM fnb_check_cart c WHERE c.entity_no=#{entity} AND c.check_no=#{check} AND"
                +" (c.status IS NULL OR c.status NOT IN ('OPEN','CLOSED','ARCHIVED') OR c.status='OPEN' AND EXISTS"
                +" (SELECT 1 FROM fnb_check_cart_item i WHERE i.entity_no=c.entity_no AND i.cart_no=c.cart_no"
                +" AND i.deleted=0))")
        long cartFacts(@Param("entity") String entity,@Param("check") String check);
        /**
         * 挡住取消开桌的购物车各是什么状态：同 {@link #cartFacts}，但送单没成、程序重开后没人动过的车不算
         * （重开由 SYSTEM 改，版本最多比送出那次多一）。
         */
        @Select("SELECT COALESCE(c.status,'') FROM fnb_check_cart c WHERE c.entity_no=#{entity} AND c.check_no=#{check} AND"
                +" (c.status IS NULL OR c.status NOT IN ('OPEN','CLOSED','ARCHIVED') OR c.status='OPEN' AND EXISTS"
                +" (SELECT 1 FROM fnb_check_cart_item i WHERE i.entity_no=c.entity_no AND i.cart_no=c.cart_no"
                +" AND i.deleted=0) AND NOT EXISTS (SELECT 1 FROM fnb_order_batch b WHERE b.entity_no=c.entity_no"
                +" AND b.check_no=c.check_no AND b.cart_no=c.cart_no AND b.deleted=0 AND b.pay_mode='POSTPAY'"
                +" AND b.status IN ('FAILED','CANCELLED') AND c.updated_by='SYSTEM'"
                +" AND c.version BETWEEN b.cart_version AND b.cart_version+1))")
        List<String> cartsBlockingClear(@Param("entity") String entity,@Param("check") String check);
        /** 有菜占着的座位：这张帐单下单的菜，和没关的购物车里的菜。 */
        @Select("SELECT l.seat_no FROM fnb_order_batch b JOIN fnb_order_line l ON l.entity_no=b.entity_no"
                +" AND l.batch_no=b.batch_no AND l.deleted=0 AND l.seat_no IS NOT NULL WHERE b.entity_no=#{entity}"
                +" AND b.check_no=#{check} AND b.deleted=0 AND (b.status IS NULL OR b.status NOT IN ('CANCELLED','FAILED'))"
                +" UNION SELECT i.seat_no FROM fnb_check_cart c JOIN fnb_check_cart_item i ON i.entity_no=c.entity_no"
                +" AND i.cart_no=c.cart_no AND i.deleted=0 AND i.seat_no IS NOT NULL WHERE c.entity_no=#{entity}"
                +" AND c.check_no=#{check} AND (c.status IS NULL OR c.status NOT IN ('CLOSED','ARCHIVED'))")
        Set<String> usedSeats(@Param("entity") String entity,@Param("check") String check);
        @Select("SELECT b.batch_no FROM fnb_order_batch b LEFT JOIN fnb_check_batch_membership bm ON"
                +" bm.entity_no=b.entity_no AND bm.batch_no=b.batch_no AND bm.deleted=0 AND bm.detached_at IS NULL"
                +" WHERE b.tenant_no='MAIN' AND b.deleted=0 AND b.entity_no=#{entity} AND b.store_no=#{store}"
                +" AND EXISTS (SELECT 1 FROM fnb_order_line l LEFT JOIN fnb_check_line_membership lm ON"
                +" lm.entity_no=l.entity_no AND lm.active_line_no=l.food_line_no WHERE l.entity_no=b.entity_no"
                +" AND l.batch_no=b.batch_no AND l.deleted=0 AND "+DishOwnership.HELD_BY_CHECK+") ORDER BY b.batch_no")
        List<String> currentBatchNos(
                @Param("entity") String entity,
                @Param("store") String store,
                @Param("check") String check);

        /**
         * 这张帐单现在拥有的菜：份 → 行归属 → 整批归属 → 下单时的帐单。先按索引取碰过这张帐单的批次，不扫整店历史。还没有菜的批次也回一行，菜号为空。
         */
        @Select("SELECT b.batch_no,l.food_line_no FROM (SELECT batch_no FROM fnb_order_batch WHERE"
                +" entity_no=#{entity} AND check_no=#{check} UNION SELECT batch_no FROM fnb_check_batch_membership"
                +" WHERE entity_no=#{entity} AND check_no=#{check} UNION SELECT batch_no FROM"
                +" fnb_check_line_membership WHERE entity_no=#{entity} AND store_no=#{store} AND check_no=#{check}"
                +" UNION SELECT batch_no FROM fnb_order_line_portion WHERE entity_no=#{entity} AND check_no=#{check}) c"
                +" JOIN fnb_order_batch b ON b.batch_no=c.batch_no LEFT JOIN fnb_order_line l ON"
                +" l.entity_no=b.entity_no AND l.batch_no=b.batch_no AND l.deleted=0"
                +" LEFT JOIN fnb_check_line_membership lm ON lm.entity_no=b.entity_no AND lm.deleted=0"
                +" AND lm.active_line_no=l.food_line_no"
                +" LEFT JOIN fnb_check_batch_membership bm ON bm.entity_no=b.entity_no AND bm.batch_no=b.batch_no"
                +" AND bm.deleted=0 AND bm.detached_at IS NULL"
                +" WHERE b.tenant_no='MAIN' AND b.deleted=0 AND b.entity_no=#{entity} AND b.store_no=#{store}"
                +" AND "+DishOwnership.HELD_BY_CHECK+" ORDER BY b.id,l.id")
        List<OwnedLine> owned(@Param("entity") String entity,@Param("store") String store,@Param("check") String check);
        record OwnedLine(String batchNo,String foodLineNo) { }

        /** {@link #owned} 的批量版：几张帐单一次查 */
        @Select("<script>SELECT "+DishOwnership.OWNER+" AS check_no,b.batch_no,l.food_line_no FROM"
                +" (SELECT batch_no FROM fnb_order_batch WHERE entity_no=#{entity} AND check_no IN "+CHECKS
                +" UNION SELECT batch_no FROM fnb_check_batch_membership WHERE entity_no=#{entity} AND check_no IN "+CHECKS
                +" UNION SELECT batch_no FROM fnb_check_line_membership WHERE entity_no=#{entity} AND store_no=#{store}"
                +" AND check_no IN "+CHECKS+" UNION SELECT batch_no FROM fnb_order_line_portion WHERE entity_no=#{entity}"
                +" AND check_no IN "+CHECKS+") c"
                +" JOIN fnb_order_batch b ON b.batch_no=c.batch_no LEFT JOIN fnb_order_line l ON"
                +" l.entity_no=b.entity_no AND l.batch_no=b.batch_no AND l.deleted=0"
                +" LEFT JOIN fnb_check_line_membership lm ON lm.entity_no=b.entity_no AND lm.deleted=0"
                +" AND lm.active_line_no=l.food_line_no"
                +" LEFT JOIN fnb_check_batch_membership bm ON bm.entity_no=b.entity_no AND bm.batch_no=b.batch_no"
                +" AND bm.deleted=0 AND bm.detached_at IS NULL"
                +DishOwnership.JOIN_PORTIONS
                +" WHERE b.tenant_no='MAIN' AND b.deleted=0 AND b.entity_no=#{entity} AND b.store_no=#{store}"
                +" AND "+DishOwnership.OWNER+" IN "+CHECKS+" GROUP BY b.id,l.id,b.batch_no,l.food_line_no,"
                +DishOwnership.OWNER+" ORDER BY b.id,l.id</script>")
        List<CheckLine> ownedByChecks(@Param("entity") String entity,@Param("store") String store,
                @Param("checks") java.util.Collection<String> checks);
        String CHECKS="<foreach collection='checks' item='no' open='(' separator=',' close=')'>#{no}</foreach>";
        record CheckLine(String checkNo,String batchNo,String foodLineNo) { }

        String ATTACHED="SELECT operation_no,check_no,batch_no,NULL AS food_line_no,attached_at,created_by FROM"
                +" fnb_check_batch_membership WHERE entity_no=#{entity} AND deleted=0 AND ";
        String ATTACHED_LINES=" UNION ALL SELECT operation_no,check_no,batch_no,food_line_no,attached_at,created_by FROM"
                +" fnb_check_line_membership WHERE entity_no=#{entity} AND deleted=0 AND ";

        /** 移进这张帐单、以及这些批次和菜历次移动的归属记录（移走了的也算）；整批移动的菜号为空。时间是 UTC。 */
        @Select("<script>"+ATTACHED+"(check_no=#{check}<if test='batches.size()>0'> OR batch_no IN <foreach"
                +" collection='batches' item='no' open='(' separator=',' close=')'>#{no}</foreach></if>)"+ATTACHED_LINES
                +"(check_no=#{check}<if test='lines.size()>0'> OR food_line_no IN <foreach collection='lines' item='no'"
                +" open='(' separator=',' close=')'>#{no}</foreach></if>)</script>")
        List<Attachment> attachments(@Param("entity") String entity,@Param("check") String check,
                @Param("batches") java.util.Collection<String> batches,@Param("lines") java.util.Collection<String> lines);

        /** 这几次移动各移了什么。 */
        @Select("<script>"+ATTACHED+"operation_no IN "+OPERATIONS+ATTACHED_LINES+"operation_no IN "+OPERATIONS+"</script>")
        List<Attachment> attachmentsOf(@Param("entity") String entity,
                @Param("operations") java.util.Collection<String> operations);
        String OPERATIONS="<foreach collection='operations' item='no' open='(' separator=',' close=')'>#{no}</foreach>";
        record Attachment(String operationNo,String checkNo,String batchNo,String foodLineNo,LocalDateTime attachedAt,
                String createdBy) { }

        @Select(
                "SELECT membership_no AS membershipNo,check_no AS checkNo,batch_no AS"
                        + " batchNo,version,attached_at AS attachedAt,operation_no AS operationNo FROM"
                        + " fnb_check_batch_membership WHERE tenant_no='MAIN' AND deleted=0 AND"
                        + " entity_no=#{entity} AND batch_no=#{batch} AND detached_at IS NULL ORDER BY"
                        + " membership_no")
        List<MembershipScope> liveMemberships(
                @Param("entity") String entity, @Param("batch") String batch);

        @Select(
                "SELECT check_no FROM fnb_check_line_membership WHERE entity_no=#{entity} AND"
                        + " active_line_no=#{line}")
        List<String> lineOwners(@Param("entity") String entity, @Param("line") String line);
        /**
         * 帐单当前归属的菜品行（G-1）：归属按 份 → 行归属 → 整批归属 → 原批次帐单（同 {@link DiningBatchQueryMapper}）；
         * 取消、失败的批次不列。按下单先后，最多 500 行。
         */
        @Select("SELECT l.food_line_no,l.batch_no,b.status AS batch_status,l.goods_no,l.sku_no,l.qty,l.unit,l.seat_no,"
                +"l.course_no,b.created_at AS ordered_at,l.display_snapshot,l.unit_amount FROM fnb_order_line l JOIN fnb_order_batch b ON"
                +" b.tenant_no=l.tenant_no AND b.entity_no=l.entity_no AND b.batch_no=l.batch_no AND b.deleted=0"
                +" LEFT JOIN fnb_check_line_membership lm ON lm.tenant_no=l.tenant_no AND lm.entity_no=l.entity_no"
                +" AND lm.deleted=0 AND lm.active_line_no=l.food_line_no LEFT JOIN fnb_check_batch_membership bm ON"
                +" bm.tenant_no=l.tenant_no AND bm.entity_no=l.entity_no AND bm.batch_no=l.batch_no AND bm.deleted=0"
                +" AND bm.detached_at IS NULL WHERE l.tenant_no='MAIN' AND l.entity_no=#{entity} AND l.deleted=0"
                +" AND b.store_no=#{store} AND b.status NOT IN ('CANCELLED','FAILED')"
                +" AND "+DishOwnership.HELD_BY_CHECK
                +" ORDER BY b.created_at,l.batch_no,l.food_line_no LIMIT 500")
        List<LineRow> currentLines(@Param("entity") String entity,@Param("store") String store,@Param("check") String check);
        record LineRow(String foodLineNo,String batchNo,String batchStatus,String goodsNo,String skuNo,
                java.math.BigDecimal qty,String unit,String seatNo,String courseNo,LocalDateTime orderedAt,
                String displaySnapshot,Long unitAmount) { }
    }
    public interface TableOccupancyMapper extends IndustryTableMapper<FnbTableOccupancy> {
        @Select("SELECT * FROM fnb_table_occupancy WHERE entity_no=#{entity} AND table_no=#{table} AND ended_at IS NULL ORDER BY occupancy_no")
        List<FnbTableOccupancy> activeForTable(@Param("entity") String entity,@Param("table") String table);
        @Select("SELECT * FROM fnb_table_occupancy WHERE entity_no=#{entity} AND check_no=#{check} AND ended_at IS NULL ORDER BY occupancy_no")
        List<FnbTableOccupancy> activeForCheck(@Param("entity") String entity,@Param("check") String check);
    }
    public interface SeatMapper extends IndustryTableMapper<FnbSeat> {
        @Select("SELECT * FROM fnb_seat WHERE entity_no=#{entity} AND check_no=#{check} ORDER BY seat_no")
        List<FnbSeat> history(@Param("entity") String entity,@Param("check") String check);
        @Update("UPDATE fnb_seat SET label=#{label},guest_ref=NULL,deleted=#{deleted},version=version+1,"
                +"updated_by=#{actor},updated_at=#{at} WHERE entity_no=#{entity} AND check_no=#{check} "
                +"AND seat_no=#{seat} AND version=#{version}")
        int save(@Param("entity") String entity,@Param("check") String check,@Param("seat") String seat,
                @Param("version") long version,@Param("label") String label,@Param("deleted") int deleted,
                @Param("actor") String actor,@Param("at") LocalDateTime at);
    }
    public interface TableOperationMapper extends IndustryTableMapper<FnbTableOperation> {
        // Intent facts cannot be ignored just because a projection was logically archived.
        @Select("SELECT COUNT(*) FROM fnb_table_operation WHERE entity_no=#{entity} AND (check_no=#{check} OR target_check_no=#{check}) "
                +"AND (resource_operation_ref IS NOT NULL OR status IS NULL OR status NOT IN ('APPLIED','FAILED'))")
        long externalOrPendingForCheck(@Param("entity") String entity,@Param("check") String check);
    }

    public interface ReservationMapper extends IndustryTableMapper<FnbReservation> { }

    public interface ReservationPreorderMapper extends IndustryTableMapper<FnbReservationPreorder> {
        String SEATED = "SELECT p.* FROM fnb_reservation_preorder p "
                + "JOIN fnb_reservation r ON r.entity_no=p.entity_no AND r.reservation_no=p.reservation_no "
                + "JOIN fnb_check c ON c.entity_no=p.entity_no AND c.check_no=r.check_no "
                + "WHERE p.status IN ('DRAFT','PREPARING','READY','CONVERTING') AND p.deleted=0 "
                + "AND r.status='ARRIVED' AND r.deleted=0 AND c.status='OPEN' AND c.pay_mode='POSTPAY' AND c.deleted=0 ";

        /** 客人已到店开台、菜还没送厨房、到了该试的时候。没到、取消、未到、先付的桌都不在里面。 */
        @Select(SEATED + "AND (p.send_next_at IS NULL OR p.send_next_at<=#{now}) ORDER BY p.id LIMIT #{limit}")
        List<FnbReservationPreorder> due(@Param("now") LocalDateTime now, @Param("limit") int limit);

        /** 店员点「重试」：同样的条件，不看时间。 */
        @Select(SEATED + "AND p.entity_no=#{entity} AND p.store_no=#{store} AND p.preorder_no=#{number}")
        FnbReservationPreorder seated(@Param("entity") String entity, @Param("store") String store,
                @Param("number") String number);
    }

    /** 操作防重与留痕：和业务写在同一个行业事务。 */
    public interface OperationReceiptMapper extends IndustryTableMapper<FnbOperationReceipt> {
        /** 只删配置命令没做成的记录：先写的记录在业务回滚后撤掉，或同一请求重试时换掉。 */
        @Delete("DELETE FROM fnb_operation_receipt WHERE operation_no=#{operation}")
        int discard(@Param("operation") String operation);

        @Delete("DELETE FROM fnb_operation_receipt WHERE entity_no=#{entityNo} AND store_no=#{storeNo} "
                + "AND object_type=#{objectType} AND object_no=#{objectNo} AND action=#{action} "
                + "AND request_no=#{requestNo}")
        int discardRequest(FnbOperationReceipt request);

        /** 撤掉一条发布记录；返回 0 表示没有这样的记录。 */
        @Delete("DELETE FROM fnb_operation_receipt WHERE entity_no=#{entity} AND object_type=#{kind} "
                + "AND object_no=#{number} AND result_json=#{publication}")
        int discardPublication(@Param("entity") String entity, @Param("kind") String kind,
                @Param("number") String number, @Param("publication") String publication);

        /** 出品扣料标记按营业日、状态、料号筛；状态与料号在 result_json 里（ProductionMarks 写的原文）。 */
        String PRODUCTION = " FROM fnb_operation_receipt h "
                + "JOIN fnb_kitchen_event e ON e.tenant_no=h.tenant_no AND e.entity_no=h.entity_no AND e.event_no=h.object_no "
                + "JOIN fnb_kitchen_task t ON t.tenant_no=e.tenant_no AND t.entity_no=e.entity_no AND t.task_no=e.task_no "
                + "JOIN fnb_kitchen_ticket k ON k.tenant_no=t.tenant_no AND k.entity_no=t.entity_no AND k.ticket_no=t.ticket_no "
                + "JOIN fnb_order_batch b ON b.tenant_no=k.tenant_no AND b.entity_no=k.entity_no AND b.batch_no=k.batch_no "
                + "AND b.store_no=h.store_no WHERE h.tenant_no='MAIN' AND h.entity_no=#{entity} AND h.store_no=#{store} "
                + "AND h.object_type='PRODUCTION' AND h.action='CONSUME' AND h.deleted=0 "
                + "AND b.business_date &gt;= #{query.from} AND b.business_date &lt; #{query.to} "
                + "<if test='query.status != null'>AND LOCATE(CONCAT('\"status\":\"',#{query.status},'\"'),h.result_json)&gt;0 </if>"
                + "<if test='query.itemRef != null'>AND LOCATE(CONCAT('\"',#{query.itemRef},'\"'),h.result_json)&gt;0 </if>"
                + "<if test='events != null'>AND h.object_no IN "
                + "<foreach collection='events' item='ev' open='(' separator=',' close=')'>#{ev}</foreach> </if>";

        @Select("<script>SELECT COUNT(*)" + PRODUCTION + "</script>")
        long countProduction(@Param("entity") String entity, @Param("store") String store,
                @Param("query") ListQuery query, @Param("events") Collection<String> events);

        @Select("<script>SELECT h.*" + PRODUCTION
                + " ORDER BY e.created_at DESC,h.id DESC LIMIT #{size} OFFSET #{offset}</script>")
        List<FnbOperationReceipt> pageProduction(@Param("entity") String entity, @Param("store") String store,
                @Param("query") ListQuery query, @Param("events") Collection<String> events,
                @Param("offset") long offset, @Param("size") int size);
    }

    /** 要店员处理的点单异常。 */
    public interface OrderExceptionMapper extends IndustryTableMapper<FnbOrderException> { }
    /** 菜品行分出的份（V46）；规则与金额都在 {@code LinePortions}。 */
    public interface OrderLinePortionMapper extends IndustryTableMapper<FnbOrderLinePortion> { }
    /** 赠菜记录（V46）。 */
    public interface LineGiftMapper extends IndustryTableMapper<FnbLineGift> { }
    /** 收哪些附加费（V50）。 */
    public interface FeeSourceBindingMapper extends IndustryTableMapper<FnbFeeSourceBinding> { }

    /** 退菜操作记录：和退菜单写在同一个交易事务。 */
    public interface ReturnActionMapper extends TradeTableMapper<FnbReturnAction> { }

    public interface ServiceCalendarMapper extends IndustryTableMapper<FnbServiceCalendar> {
        /** 整行删掉：同一家店同一天只能有一行，逻辑删除的话之后就加不回来。谁删的看操作记录。 */
        @Delete("DELETE FROM fnb_service_calendar WHERE id=#{id} AND version=#{version}")
        int remove(@Param("id") Long id, @Param("version") Long version);
    }

    /** 门店当前策略：每店每行业一行（不保留历史，TDD §2.5）。 */
    public interface StorePolicyMapper extends IndustryTableMapper<FnbStorePolicy> {
        default FnbStorePolicy current(String entity, String store) {
            return first(entity, store, "LIMIT 1");
        }

        /** 锁住门店策略行：同一门店需要串行的业务域操作以它为锁（只在行业事务里用）。 */
        default FnbStorePolicy lockCurrent(String entity, String store) {
            return first(entity, store, "LIMIT 1 FOR UPDATE");
        }

        private FnbStorePolicy first(String entity, String store, String last) {
            var rows = selectList(com.baomidou.mybatisplus.core.toolkit.Wrappers.<FnbStorePolicy>lambdaQuery()
                    .eq(FnbStorePolicy::getTenantNo, "MAIN")
                    .eq(FnbStorePolicy::getEntityNo, entity)
                    .eq(FnbStorePolicy::getStoreNo, store)
                    .eq(FnbStorePolicy::getIndustryCode, FnbStorePolicy.INDUSTRY)
                    .eq(FnbStorePolicy::getDeleted, 0)
                    .last(last));
            return rows.isEmpty() ? null : rows.getFirst();
        }
    }

    public interface TableMapper extends IndustryTableMapper<FnbTable> {
        @Select("SELECT COUNT(*) FROM fnb_table_occupancy WHERE entity_no=#{entity} "
                + "AND table_no=#{table} AND ended_at IS NULL")
        long liveOccupancies(@Param("entity") String entity, @Param("table") String table);

        @Update("UPDATE fnb_table SET deleted=1,version=version+1,updated_at=CURRENT_TIMESTAMP(3),updated_by=#{actor} "
                + "WHERE entity_no=#{entity} AND store_no=#{store} AND table_no=#{table} "
                + "AND version=#{version} AND deleted=0")
        int archive(@Param("entity") String entity, @Param("store") String store, @Param("table") String table,
                @Param("version") long version, @Param("actor") String actor);
    }

    public interface TableAreaMapper extends IndustryTableMapper<FnbTableArea> {
        @Select("SELECT COUNT(*) FROM fnb_table t WHERE t.entity_no=#{entity} AND t.store_no=#{store} "
                + "AND t.area_no=#{area} AND t.deleted=0 AND t.status='ACTIVE'")
        long activeTables(@Param("entity") String entity, @Param("store") String store, @Param("area") String area);

        // An anomalous occupancy must still block even if its table was disabled or logically deleted.
        @Select("SELECT COUNT(*) FROM fnb_table t JOIN fnb_table_occupancy o ON o.table_no=t.table_no "
                + "AND o.entity_no=t.entity_no WHERE t.entity_no=#{entity} AND t.store_no=#{store} "
                + "AND t.area_no=#{area} AND o.ended_at IS NULL")
        long liveOccupancies(@Param("entity") String entity, @Param("store") String store, @Param("area") String area);
    }
    public interface MenuChannelBindingMapper extends TradeTableMapper<FnbMenuChannelBinding> { }
    public interface StationMapper extends IndustryTableMapper<FnbStation> {
        @Select("SELECT id FROM ind_store_policy WHERE tenant_no='MAIN' AND entity_no=#{entity} "
                + "AND store_no=#{store} AND industry_code='FNB' AND deleted=0 ORDER BY id FOR UPDATE")
        List<Long> lockStore(@Param("entity") String entity, @Param("store") String store);
    }
    public interface ReturnMapper extends TradeTableMapper<FnbReturn> {
        /** 厨房没做成时，把审批意图上先算好的停做数量清掉。 */
        @Update("UPDATE fnb_return_amendment SET command_snapshot=NULL,version=version+1 WHERE tenant_no='MAIN' "
                + "AND entity_no=#{entity} AND return_no=#{number} AND command_snapshot IS NOT NULL AND deleted=0")
        int clearPlannedStops(@Param("entity") String entity, @Param("number") String number);
    }
    public interface ReturnItemMapper extends TradeTableMapper<FnbReturnItem> {
        /** 已由厨房确认取消的主菜数量（原在出品单 Mapper 上；退菜是交易的事实，不在行业库）。 */
        @Select("SELECT COALESCE(SUM(i.qty),0) FROM fnb_return_item i JOIN fnb_return r "
                + "ON r.entity_no=i.entity_no AND r.return_no=i.return_no AND r.tenant_no=i.tenant_no "
                + "WHERE i.tenant_no='MAIN' AND i.entity_no=#{entity} AND i.food_line_no=#{line} "
                + "AND i.component_no IS NULL AND i.kitchen_disposition='CANCEL' "
                + "AND r.kitchen_status='HANDLED' AND i.deleted=0 AND r.deleted=0")
        BigDecimal cancelledMainQty(@Param("entity") String entity,@Param("line") String line);

        /** 同上，一次问多行；没有取消过的行不在结果里。 */
        @Select("<script>SELECT i.food_line_no,SUM(i.qty) AS qty FROM fnb_return_item i JOIN fnb_return r "
                + "ON r.entity_no=i.entity_no AND r.return_no=i.return_no AND r.tenant_no=i.tenant_no "
                + "WHERE i.tenant_no='MAIN' AND i.entity_no=#{entity} AND i.food_line_no IN "
                + "<foreach collection='lines' item='line' open='(' separator=',' close=')'>#{line}</foreach> "
                + "AND i.component_no IS NULL AND i.kitchen_disposition='CANCEL' "
                + "AND r.kitchen_status='HANDLED' AND i.deleted=0 AND r.deleted=0 GROUP BY i.food_line_no</script>")
        List<Cancelled> cancelledMainQtys(@Param("entity") String entity, @Param("lines") Collection<String> lines);
        record Cancelled(String foodLineNo, BigDecimal qty) { }

        /** 已核准退掉的整份菜数量（不管厨房怎么处理），一次问多行；没退过的行不在结果里。 */
        @Select("<script>SELECT i.food_line_no,SUM(i.qty) AS qty FROM fnb_return_item i JOIN fnb_return r "
                + "ON r.entity_no=i.entity_no AND r.return_no=i.return_no AND r.tenant_no=i.tenant_no "
                + "WHERE i.tenant_no='MAIN' AND i.entity_no=#{entity} AND i.food_line_no IN "
                + "<foreach collection='lines' item='line' open='(' separator=',' close=')'>#{line}</foreach> "
                + "AND i.component_no IS NULL AND r.status='APPROVED' AND i.deleted=0 AND r.deleted=0 "
                + "GROUP BY i.food_line_no</script>")
        List<Cancelled> returnedMainQtys(@Param("entity") String entity, @Param("lines") Collection<String> lines);

        /**
         * 做了又退掉（报损）的主菜数量，一次问多行。处理方式在动厨房之前就已写下，不等厨房那边定案：
         * 报损的出品事件会先到，那时就该当它退掉了。
         */
        @Select("<script>SELECT i.food_line_no,SUM(i.qty) AS qty FROM fnb_return_item i "
                + "WHERE i.tenant_no='MAIN' AND i.entity_no=#{entity} AND i.food_line_no IN "
                + "<foreach collection='lines' item='line' open='(' separator=',' close=')'>#{line}</foreach> "
                + "AND i.component_no IS NULL AND i.kitchen_disposition='LOSS' AND i.deleted=0 "
                + "GROUP BY i.food_line_no</script>")
        List<Cancelled> lossMainQtys(@Param("entity") String entity, @Param("lines") Collection<String> lines);
    }

    public interface CourseMapper extends IndustryTableMapper<FnbCourse> { }
    /** 制作任务在行业库（ADR-068 修订一）：与出品单、服务事件、道次同库同事务。 */
    public interface KitchenTaskMapper extends IndustryTableMapper<FnbKitchenTask> {
        /** 仍有未完结制作任务的批次号；门店与接单状态回交易库按 {@link OrderBatchMapper#states} 取。 */
        @Select("<script>SELECT DISTINCT k.batch_no FROM fnb_kitchen_task t "
                + "JOIN fnb_kitchen_ticket k ON k.tenant_no=t.tenant_no AND k.entity_no=t.entity_no AND k.ticket_no=t.ticket_no "
                + "WHERE t.tenant_no='MAIN' AND t.entity_no=#{entity} "
                + "AND t.deleted=0 AND k.deleted=0 "
                + "AND k.status&lt;&gt;'CLOSED' AND t.status NOT IN ('SERVED','VOIDED') "
                + "<if test='station != null'>AND t.station_no=#{station} </if>"
                + "</script>")
        List<String> activeTaskBatchNos(@Param("entity") String entity, @Param("station") String station);
    }
    public interface KitchenTicketMapper extends IndustryTableMapper<FnbKitchenTicket> {
        @Select("SELECT " + ConfigRevisionMapper.COLUMNS + " FROM ind_config_revision r WHERE r.tenant_no='MAIN' "
                + "AND r.entity_no=#{entity} "
                + "AND r.config_kind='STATION' AND r.deleted=0 AND r.effective_at<=CURRENT_TIMESTAMP(3) "
                + "AND r.status<>'CANCELLED' ORDER BY r.policy_no,r.effective_at DESC,r.revision_index DESC")
        List<FnbConfigRevision> stationPublications(@Param("entity") String entity);
    }
    public interface KitchenEventMapper extends IndustryTableMapper<FnbKitchenEvent> {
        /**
         * 会触发出品耗料的厨房事件（制作环节的开始、补料、损耗），带所属批次号。
         * 批次的门店与接单状态在交易库、耗料处理状态在耗料表，由服务按批次号与事件号分别补查（不跨库联表）。
         */
        record ProductionCandidate(long sourceId, String entityNo, String sourceEventNo, String taskNo,
                String action, String batchNo) {}

        @Select("<script>SELECT e.id AS source_id,e.entity_no,e.event_no AS source_event_no,e.task_no,e.event_type AS action,"
                + "k.batch_no FROM fnb_kitchen_event e "
                + "JOIN fnb_kitchen_task t ON t.tenant_no=e.tenant_no AND t.entity_no=e.entity_no AND t.task_no=e.task_no "
                + "JOIN fnb_kitchen_ticket k ON k.tenant_no=t.tenant_no AND k.entity_no=t.entity_no AND k.ticket_no=t.ticket_no "
                + "WHERE e.tenant_no='MAIN' <if test='entity != null'>AND e.entity_no=#{entity} </if>"
                + "AND e.deleted=0 AND t.deleted=0 AND k.deleted=0 AND t.task_role='MAKE' "
                + "AND e.event_type IN ('START','MATERIAL_SUPPLEMENT','MATERIAL_WASTE') "
                + "AND e.id&gt;#{afterId} ORDER BY e.id LIMIT #{limit}</script>")
        List<ProductionCandidate> productionCandidates(@Param("entity") String entity,
                @Param("afterId") long afterId, @Param("limit") int limit);

        /** 这些点菜行上的厨房事件号：出品耗料按商品筛选用。 */
        @Select("<script>SELECT e.event_no FROM fnb_kitchen_event e "
                + "JOIN fnb_kitchen_task t ON t.tenant_no=e.tenant_no AND t.entity_no=e.entity_no "
                + "AND t.task_no=e.task_no AND t.deleted=0 "
                + "WHERE e.tenant_no='MAIN' AND e.entity_no=#{entity} AND e.deleted=0 AND t.food_line_no IN "
                + "<foreach collection='lines' item='l' open='(' separator=',' close=')'>#{l}</foreach>"
                + "</script>")
        List<String> eventNosForLines(@Param("entity") String entity, @Param("lines") Collection<String> lines);

        /** @param lastUrgedAt 最近一次催菜，按 UTC 存 */
        record Urged(String taskNo, int times, LocalDateTime lastUrgedAt) {}

        /** 这些任务各催过几次、最近一次；没催过的不在结果里。同一个防重键只有一条事件，重送不会多算。 */
        @Select("<script>SELECT task_no,COUNT(*) AS times,MAX(created_at) AS last_urged_at FROM fnb_kitchen_event "
                + "WHERE tenant_no='MAIN' AND entity_no=#{entity} AND deleted=0 AND event_type='URGE' AND task_no IN "
                + "<foreach collection='tasks' item='t' open='(' separator=',' close=')'>#{t}</foreach> "
                + "GROUP BY task_no</script>")
        List<Urged> urged(@Param("entity") String entity, @Param("tasks") Collection<String> tasks);
    }

    /** 餐饮打印事实在行业库（TDD-餐饮点餐事件与旁路 P2a），与出品单同库。 */
    public interface PrintFactMapper extends IndustryTableMapper<FnbPrintFact> { }

    /** 餐饮门店通知在行业库（TDD-餐饮点餐事件与旁路 P4）：规则与待播。 */
    public interface NoticeRuleMapper extends IndustryTableMapper<FnbNoticeRule> { }

    public interface NoticeDeliveryMapper extends IndustryTableMapper<FnbNoticeDelivery> { }

    /** 日结 5 张表在行业库（TDD-餐饮日结收尾 §2）。 */
    public interface BusinessDayMapper extends IndustryTableMapper<FnbBusinessDay> { }
    public interface CloseRunMapper extends IndustryTableMapper<FnbCloseRun> { }
    public interface CloseBalanceMapper extends IndustryTableMapper<FnbCloseBalance> { }
    public interface CloseExceptionMapper extends IndustryTableMapper<FnbCloseException> { }
    public interface CloseAdjustmentMapper extends IndustryTableMapper<FnbCloseAdjustment> { }

    public interface QueueTicketMapper extends IndustryTableMapper<FnbQueueTicket> { }
}
