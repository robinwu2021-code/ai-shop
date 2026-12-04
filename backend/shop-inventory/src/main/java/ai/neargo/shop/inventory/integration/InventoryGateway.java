package ai.neargo.shop.inventory.integration;

import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryConsole;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 商城调独立库存服务的唯一入口（TDD-进销存独立服务与多业态 §2.36）。
 *
 * <p>商城不再内嵌进销存：所有商家的账都在服务上。这里统一做四件事，调用方不再各写一遍：
 * <ul>
 *   <li>拿客户端（寻址 Nacos → {@code base-url}、系统凭证、超时与熔断都在 {@code InventoryServiceClientConfiguration}）；</li>
 *   <li>定账本：当前登录商家，或调用方指定的商家号；</li>
 *   <li>定操作人：当前登录用户，没有时为 {@code SYSTEM}，原样透传给服务写进单据；</li>
 *   <li>翻错误：服务的 {@link InventoryException} 一律翻成商城 {@code BizException}（{@link InventoryErrors}）。</li>
 * </ul>
 * 写操作不在这里重试：网络未知不等于没执行，由调用方按幂等键查回。
 */
@Component
@ConditionalOnInventoryService
public class InventoryGateway {

    public static final String SYSTEM_ACTOR = "SYSTEM";

    private final InventoryClient client;

    public InventoryGateway(InventoryClient client) {
        this.client = client;
    }

    /** 当前商家、当前用户的后台转发（商家后台各端点） */
    public <T> T console(Function<InventoryConsole, T> call) {
        return invoke(() -> call.apply(client.reservations().console(BizContext.requireMerchantNo(), currentActor())));
    }

    public void consoleRun(Consumer<InventoryConsole> call) {
        console(c -> {
            call.accept(c);
            return null;
        });
    }

    /** 指定商家、指定操作人的后台转发（运营端、开放接口：不在商家登录上下文里） */
    public <T> T consoleFor(String entityNo, String actor, Function<InventoryConsole, T> call) {
        return invoke(() -> call.apply(client.reservations().console(entityNo, actorOrSystem(actor))));
    }

    /** 指定商家账本上的类型化调用（物料、单据、生产、留存、在库等） */
    public <T> T owner(String entityNo, String actor, Function<InventoryClient.Session, T> call) {
        return invoke(() -> call.apply(client.owner(entityNo, null, actorOrSystem(actor))));
    }

    public void ownerRun(String entityNo, String actor, Consumer<InventoryClient.Session> call) {
        owner(entityNo, actor, s -> {
            call.accept(s);
            return null;
        });
    }

    /** 系统凭证、不落在某个商家账上的调用（按订单号的轨迹、开放凭证、系统健康） */
    public <T> T system(Function<InventoryClient, T> call) {
        return invoke(() -> call.apply(client));
    }

    /** 预留（下单、处置、退货收货、原单回补） */
    public <T> T reservations(Function<InventoryReservationClient, T> call) {
        return invoke(() -> call.apply(client.reservations()));
    }

    public void reservationsRun(Consumer<InventoryReservationClient> call) {
        reservations(r -> {
            call.accept(r);
            return null;
        });
    }

    /** 熔断器开着：服务这会儿不可用，调用方可以先回「暂不可用」而不必等超时 */
    public boolean breakerOpen() {
        return client.breakerOpen();
    }

    /** 当前门店号（服务按它解析实际扣库存的库位） */
    public String store() {
        return BizContext.current().currentStoreNo();
    }

    /** 当前员工的门店范围（门店号，逗号分隔）；店主（整个商家）为空。服务按它判单据涉及的库位是否动得到 */
    public String scopeStores() {
        BizContext ctx = BizContext.current();
        if (ctx.owner()) {
            return null;
        }
        return String.join(",", ctx.storeNos() == null ? Set.of() : ctx.storeNos());
    }

    /** 当前登录用户，没有时为 {@link #SYSTEM_ACTOR} */
    public static String currentActor() {
        return actorOrSystem(SecurityUtils.currentUserNoOrNull());
    }

    private static String actorOrSystem(String actor) {
        return actor == null || actor.isBlank() ? SYSTEM_ACTOR : actor;
    }

    private static <T> T invoke(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (InventoryException e) {
            throw InventoryErrors.toShop(e);
        }
    }
}
