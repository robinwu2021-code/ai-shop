package ai.neargo.shop.merchant.chain;

import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 总部下发与门店套用（n_base 四域 09 §5.2 / §5.3，pocket Z08/Z09；门店侧原叫 updates，统一叫 dispatch）。
 *
 * <p>总部（当前连锁，权限 {@code chain.goods.release}）把一批调价、新品、活动或会员规则发给连锁里的门店；
 * 每家店一行待套用，门店（{@code biz:goods}）看明细后套用，可在总部允许时保留本地价的条目。
 *
 * <p><b>下发对象 = 本连锁在用成员且门店生命周期 ACTIVE</b>，不按「能否接单」：停业、强制下线、套餐只读都是暂时不接单，
 * 恢复营业那一刻价格与新品应已对齐；待开业、停用、关店的店不收。按门店分组下发（{@code GROUPS}）在分组表上线前拒绝（70123）。
 */
public interface ChainDispatchService {

    // ---------------------------------------------------------------- 总部侧（当前连锁）

    /** 本连锁的下发，新的在前：{@code [{dispatchNo, kind, title, scope, effectiveAt, status, storeCount, applied, pending}]} */
    List<Map<String, Object>> list(Actor a, String chainNo);

    /** 建一次下发并按范围生成每店待套用行；同 {@code Idempotency-Key} 同请求体重放首次结果，异体 409 */
    Map<String, Object> create(Actor a, String chainNo, DispatchCreate c, String key);

    /** 同一请求体试算：会发到哪些店、哪些成员因生命周期收不到；调价还给出每店已有本地价的 SKU 数。不落库 */
    Map<String, Object> preview(Actor a, String chainNo, DispatchCreate c);

    /** {@code {dispatchNo, status, total, applied, pending, failed, stores[]}} */
    Map<String, Object> progress(Actor a, String chainNo, String dispatchNo);

    /** 给仍待套用的店记一次催办时间；已撤回 → 70125 */
    Map<String, Object> nudge(Actor a, String chainNo, String dispatchNo);

    /** 撤回：未套用的店不再能套用；重复撤回返回当前状态 */
    Map<String, Object> withdraw(Actor a, String chainNo, String dispatchNo);

    // ---------------------------------------------------------------- 门店侧（当前门店）

    /** 本店收到的下发：{@code [{dispatchNo, kind, title, effectiveAt, status}]}，撤回的显示 WITHDRAWN */
    List<Map<String, Object>> storeList(Actor a, String storeNo);

    /** 明细（含下发内容）；首次打开记门店已读时间 */
    Map<String, Object> storeDetail(Actor a, String storeNo, String dispatchNo);

    /** 套用：记套用人与保留项；已撤回 / 已套用 → 70125（同键重放除外） */
    Map<String, Object> apply(Actor a, String storeNo, DispatchApply c, String key);

    /**
     * @param kind           PRICE 调价 / PRODUCT 新品 / PROMOTION 活动 / MEMBER_RULE 会员规则
     * @param payload        下发内容，按 kind 解释（调价为 {@code items[{skuNo, price}]}）
     * @param scope          ALL 全部门店 / GROUPS 按分组（暂未开放）/ STORES 指定门店
     * @param effectiveAt    计划生效时间；空 = 立即
     * @param keepLocalPrice 是否允许门店套用时保留本地价
     * @param title          给门店看的标题；空取 kind
     */
    record DispatchCreate(@NotNull @Pattern(regexp = "PRICE|PRODUCT|PROMOTION|MEMBER_RULE") String kind,
                          @NotNull Map<String, Object> payload,
                          @NotNull @Pattern(regexp = "ALL|GROUPS|STORES") String scope,
                          @Size(max = 100) List<@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String> groupNos,
                          @Size(max = 1000) List<@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String> storeNos,
                          Instant effectiveAt,
                          Boolean keepLocalPrice,
                          @Size(max = 128) String title) {
    }

    /** @param keep 保留本地的条目（如 SKU 号），只在下发允许保留本地价时可填 */
    record DispatchApply(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String dispatchNo,
                         @Size(max = 500) List<@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String> keep) {
    }

    /** 催办、撤回的请求体 */
    record DispatchRef(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String dispatchNo) {
    }
}
