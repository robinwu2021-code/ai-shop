package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.food.service.support.RowTimes;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.dto.ConfigRevisionContentVO;
import ai.neargo.shop.food.dto.ConfigRevisionVO;
import ai.neargo.shop.food.dto.MenuSourceContracts;
import ai.neargo.shop.food.dto.MenuWithdrawalSourceContracts;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.MenuDrafts;
import ai.neargo.shop.food.policy.MenuSourcePolicy;
import ai.neargo.shop.food.service.MenuWithdrawalSourceService;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Original FOOD-only RR read binds head, store membership, immutable publication and matching
 * disable audit.
 */
public final class MenuWithdrawalSourceServiceImpl implements MenuWithdrawalSourceService {
    private final MenuDrafts menus;
    private final ConfigRevisionMapper revisions;
    private final OperationReceiptMapper actions;
    private final ObjectMapper json;
    private final TransactionTemplate read;
    private final Clock clock;

    public MenuWithdrawalSourceServiceImpl(
            StoreMenuPort menus,
            ConfigRevisionMapper revisions,
            OperationReceiptMapper actions,
            ObjectMapper json,
            PlatformTransactionManager manager,
            Clock clock) {
        this.menus = new MenuDrafts(menus, json);
        this.revisions = revisions;
        this.actions = actions;
        this.json = json;
        this.clock = clock;
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public MenuWithdrawalSourceContracts.Disposition disposition(
            MenuWithdrawalSourceContracts.Query q) {
        if (q == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        var original =
                new MenuSourceContracts.Query(
                        q.entityNo(),
                        q.storeNo(),
                        q.menuNo(),
                        q.previousRevision(),
                        MenuSourceContracts.Kind.MENU,
                        q.menuNo(),
                        null,
                        null,
                        MenuSourceContracts.Mode.HISTORICAL);
        MenuSourcePolicy.validateQuery(original);
        return read.execute(
                tx -> {
                    var head =
                            menus.find(q.entityNo(), q.storeNo(), q.menuNo(), false);
                    require(
                            head != null
                                    && Set.of("DRAFT", "PUBLISHED", "DISABLED")
                                            .contains(head.status()));
                    var proof = "DISABLED".equals(head.status()) ? capture(q) : null;
                    var now = clock.instant();
                    return new MenuWithdrawalSourceContracts.Disposition(
                            q,
                            head.status(),
                            head.version(),
                            proof,
                            now,
                            now.plusSeconds(30),
                            PricingSnapshotHash.of(
                                    Arrays.asList(q, head.status(), head.version(), now)));
                });
    }

    @Override
    public MenuWithdrawalSourceContracts.Proof capture(MenuWithdrawalSourceContracts.Query q) {
        if (q == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        var originalQuery =
                new MenuSourceContracts.Query(
                        q.entityNo(),
                        q.storeNo(),
                        q.menuNo(),
                        q.previousRevision(),
                        MenuSourceContracts.Kind.MENU,
                        q.menuNo(),
                        null,
                        null,
                        MenuSourceContracts.Mode.HISTORICAL);
        MenuSourcePolicy.validateQuery(originalQuery);
        return read.execute(
                tx -> {
                    var head =
                            menus.find(q.entityNo(), q.storeNo(), q.menuNo(), false);
                    require(
                            head != null
                                    && "DISABLED".equals(head.status()));
                    var publication = revisions.findRevision(q.entityNo(), q.previousRevision());
                    require(
                            publication != null
                                    && q.menuNo().equals(publication.getConfigNo())
                                    && "MENU".equals(publication.getConfigKind())
                                    && !"CANCELLED".equals(publication.getStatus())
                                    && publication.getEffectiveAt() != null
                                    && !publication
                                            .getEffectiveAt()
                                            .toInstant(ZoneOffset.UTC)
                                            .isAfter(clock.instant()));
                    var frozen =
                            new ConfigRevisionContentVO(
                                    new ConfigRevisionVO(
                                            publication.getRevisionNo(),
                                            "MENU",
                                            q.menuNo(),
                                            publication.getRevision(),
                                            publication.getEffectiveAt().atOffset(ZoneOffset.UTC),
                                            publication.getContentHash(),
                                            "EFFECTIVE"),
                                    publication.getDefinitionSnapshot());
                    MenuSourcePolicy.project(json, originalQuery, frozen);
                    var view = head.view();
                    String after = FoodCommandFingerprint.hash(json.writeValueAsString(view));
                    var found =
                            actions.selectList(
                                    Wrappers.<FnbOperationReceipt>lambdaQuery()
                                            .eq(FnbOperationReceipt::getEntityNo, q.entityNo())
                                            .eq(FnbOperationReceipt::getStoreNo, q.storeNo())
                                            .eq(FnbOperationReceipt::getObjectType, "MENU")
                                            .eq(FnbOperationReceipt::getObjectNo, q.menuNo())
                                            .eq(FnbOperationReceipt::getAction, "DISABLE_MENU")
                                            .eq(FnbOperationReceipt::getResultHash, after)
                                            .orderByDesc(FnbOperationReceipt::getId)
                                            .last("LIMIT 1"));
                    // 内容摘要含版本号，真正做成的停用只有一条；更早的同摘要记录是中断后没做成的那次
                    require(!found.isEmpty() && found.getFirst().getCreatedAt() != null);
                    var action = found.getFirst();
                    var data =
                            new MenuWithdrawalSourceContracts.Data(
                                    q,
                                    head.version(),
                                    publication.getContentHash(),
                                    action.getOperationNo(),
                                    after,
                                    RowTimes.instant(action.getCreatedAt()));
                    var now = clock.instant();
                    require(!data.withdrawnAt().isAfter(now));
                    return new MenuWithdrawalSourceContracts.Proof(
                            data,
                            now,
                            now.plusSeconds(30),
                            PricingSnapshotHash.of(List.of(data, now)));
                });
    }

    private static void require(boolean value) {
        if (!value) throw BizException.of(ErrorCode.CONFLICT);
    }
}
