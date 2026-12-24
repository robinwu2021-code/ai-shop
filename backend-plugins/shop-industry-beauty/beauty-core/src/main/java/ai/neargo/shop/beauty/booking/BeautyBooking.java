package ai.neargo.shop.beauty.booking;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AssigneeUnavailableReason;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 美业自己的资源预约引擎，表在行业库 {@code rsv_*}（TDD-美业预约收口行业库 §2.2、§2.5 B2）。
 *
 * <p>没有回执、许可与跨方协议：写操作一律跑在调用方已开的 {@code INDUSTRY_TX_MANAGER} 事务里，
 * 与预约单、修订行同一提交；防重归调用方的修订行唯一键，本引擎只保证资源不超卖、一单一条当前占用。
 * 资源根按编号排序 {@code FOR UPDATE}，与平台 {@code RsvCreateOrConfirm} 的锁序一致。
 *
 * <p>业务拒绝（时段在过去、容量不足、资源不可用、预留已过期）以 {@link Outcome#rejection()} 返回，
 * 由调用方记到修订行；数据自相矛盾（桶与单元对不上、目标版本不符）抛 {@code RESOURCE_DEPENDENCY_UNAVAILABLE}。
 * 拒绝码：{@code PLAN_START_IN_PAST}、{@code CAPACITY_UNAVAILABLE}、{@code RESOURCE_UNAVAILABLE}、{@code HOLD_NOT_LIVE}，
 * 另有平台原样保留的 {@code CURRENT_HOLD_EXISTS}（同来源已有当前占用）、{@code ACTUAL_OUTSIDE_BOOKING}（早于预约的开始），
 * 以及 {@link #expire} 的 {@code HOLD_NOT_EXPIRED}。被拒时引擎没写过任何行。
 */
public interface BeautyBooking {
    String SOURCE_APPOINTMENT = "APPOINTMENT";
    /** {@link #prolong} 会压到别人约好的时段。 */
    String NEXT_BOOKING_OVERLAP = BeautyReasons.NEXT_BOOKING_OVERLAP;

    /** 新占用：写 HELD（预留 900 秒，到期由恢复任务调 {@link #expire}）。 */
    Outcome reserve(Scope scope, Source source, String holdNo, String frozenPlan);

    /** 预留转确认：桶的 held_qty 移到 confirmed_qty。{@code frozenPlan} 必须与占用时相同。 */
    Outcome confirm(Scope scope, Source source, Target target, String frozenPlan);

    /**
     * 改约：释放旧的已确认占用（RESCHEDULED），按新计划直接写 CONFIRMED 的新占用。容量按「记回旧占用」先试算，
     * 被拒时旧占用原样保留、一行未写；调用方若仍选择回滚事务也无妨。
     */
    Outcome replace(Scope scope, Source source, Target previous, String holdNo, String frozenPlan);

    /**
     * 到店后加项：把 {@code addedPlan}（只含新加的项目）直接按确认计入现有占用，占用的状态与别的项目不动。
     * 占用须是 CONFIRMED 或 IN_USE；准入与新占用相同，被拒时一行未写。
     */
    Outcome extend(Scope scope, Source source, Target target, String addedPlan);

    /** 取消、爽约、作废：释放 HELD 或 CONFIRMED 占用，{@code reason} 记到 termination_reason。 */
    Outcome release(Scope scope, Source source, Target target, String reason);

    /**
     * 一个预约项目作废：立即放掉它还没开始的确认单元，别的项目与占用状态不动。占用须是 CONFIRMED 或 IN_USE；
     * 项目已经放过或已经开始时没有可放的，什么都不写。
     */
    Outcome releaseItem(Scope scope, Source source, Target target, String itemNo);

    /** 预留过期释放（LOCAL_TTL / 恢复任务）：只放 HELD 且 expires_at 已过的占用，否则拒绝 {@code HOLD_NOT_EXPIRED}。 */
    Outcome expire(Scope scope, Source source, Target target);

    /**
     * 一个预约项目开始使用资源：只消耗这个项目的确认单元、只开它自己的实际使用段，别的项目仍按预约时段占着。
     * 第一个开始的项目让占用进 IN_USE，此刻不能早于预约的开始，晚了从此刻起按原时长算；之后的项目不看时段（前一项超时、提前做完都照常）。
     * 要用的资源此刻必须空着，提前开始还不能占到别人约好的时段，否则拒绝 {@code CAPACITY_UNAVAILABLE}。
     * 班表只核每周规则：请假、停约不挡已约的客人。
     */
    Outcome start(Scope scope, Source source, Target target, String frozenPlan, String itemNo);

    /**
     * 做到一半换技师：前一位开着的使用段在此刻结束，后一位从同一时刻接上，预计结束不变；房间与别的项目不动，冻结计划也不动
     * （{@link #end} 顺着上一段编号找到最新一段）。接手的人从此刻到预计结束要在班、没请假、会做、没有别的占用，已经超时的至少
     * 空出此刻这一格；停约不挡，客人已经在店里了。不满足时拒绝 {@code RESOURCE_UNAVAILABLE} 或 {@code CAPACITY_UNAVAILABLE}。
     */
    Outcome handOver(Scope scope, Source source, Target target, String frozenPlan, String itemNo, HandOver change);

    /**
     * 没开始的项目换安排：放掉 {@code frozenPlan} 里有、{@code nextPlan} 里没有的确认单元，占上新的，两份计划只有这个项目不同
     * （见 {@code ItemReplacement}）。新的需求按 {@link #handOver} 同一套条件核，自己放掉的份额不算占用。
     */
    Outcome reassignItem(Scope scope, Source source, Target target, String frozenPlan, String nextPlan,
            String itemNo);

    /** 现在调 {@link #handOver} 为什么不行，行就为空；只读，提交时会再核。 */
    AssigneeUnavailableReason handOverObstacle(Scope scope, String holdNo, String frozenPlan, String itemNo,
            HandOver change);

    /** 现在调 {@link #reassignItem} 为什么不行，行就为空；{@code to} 是接手的人（资源号）。只读，提交时会再核。 */
    AssigneeUnavailableReason reassignObstacle(Scope scope, String holdNo, String frozenPlan, String nextPlan,
            String itemNo, String to);

    /**
     * 改一个正在做的项目的预计结束：以最晚的那一段为准改到 {@code endAt}，各段移动同样的分钟数，不早于此刻。多占的那段时间
     * 加上别人的超过容量、又没有 {@code allowOverlap} 时拒绝 {@link #NEXT_BOOKING_OVERLAP}；自己占用里的别的项目不算，
     * 请假、停约、下班也不挡。
     */
    Outcome prolong(Scope scope, Source source, Target target, String frozenPlan, String itemNo, Instant endAt,
            boolean allowOverlap);

    /** 一个预约项目做完：结束它的实际使用段，资源立即可用；占用仍是 IN_USE。 */
    Outcome end(Scope scope, Source source, Target target, String frozenPlan, String itemNo);

    /** 整单做完：占用进 FINISHED；还有没开始、也没经 {@link #releaseItem} 放掉的单元，一并释放。已开始的项目须都已 {@link #end}。 */
    Outcome finish(Scope scope, Source source, Target target);

    /** 一笔占用里正在用的各段。 */
    List<InUse> inUse(Scope scope, String holdNo);

    /** 按占用号读当前状态；不存在为空。 */
    Optional<Hold> hold(Scope scope, String holdNo);

    /** {@code at} 时刻本店有效的资源事实（STAFF 每条有效任职一行）。 */
    List<Fact> facts(Scope scope, Set<String> resourceNos, Instant at);

    /** 本店可约资源，按编号排序截 {@code limit}（1..50）。 */
    List<Fact> candidates(Scope scope, boolean publicOnly, Instant at, int limit);

    /** 五分钟一格的容量与已用；{@code credited} 非空时把该已确认占用自己的量记回（改约试算）。 */
    List<Capacity> capacity(Scope scope, Set<String> resourceNos, Instant from, Instant to, Target credited);

    /** 能接新安排的窗口（最长 31 天）：每周班表展开，再扣掉请假与停约。 */
    List<Window> windows(Scope scope, Set<String> resourceNos, Instant from, Instant to);

    /** 每周班表原样展开（最长 31 天），不扣请假与停约：已约的还算不算在班上，看这个。 */
    List<Window> rosterWindows(Scope scope, Set<String> resourceNos, Instant from, Instant to);

    /** 人员在本店（或主体级）已核验、{@code at} 时仍有效的技能（行业库 {@code rsv_personnel_skill}）。 */
    List<Skill> skills(Scope scope, Set<String> personnelNos, Instant at);

    record Scope(String tenantNo, String entityNo, String storeNo) {
    }

    record Source(String type, String no) {
    }

    record Target(String holdNo, long holdVersion) {
    }

    /** 换下 {@code from}、换上 {@code to}（资源号）；{@code reason} 记到后一段的 change_reason。 */
    record HandOver(String from, String to, String reason) {
    }

    record InUse(String itemNo, String resourceNo, Instant startAt, Instant expectedEndAt) {
    }

    record Hold(String holdNo, String sourceType, String sourceNo, String status, long version, boolean current,
            Instant expiresAt, Instant startedAt, Instant endedAt) {
    }

    /** 成功时 {@code hold} 非空；被拒时 {@code rejection} 为拒绝码、{@code hold} 为空。 */
    record Outcome(Hold hold, String rejection) {
        public static Outcome rejected(String code) {
            return new Outcome(null, code);
        }

        public boolean succeeded() {
            return rejection == null;
        }
    }

    enum Type {
        STAFF, ROOM, SEAT, DEVICE
    }

    /** STAFF 的 {@code storeNo} 为空（主体级）；实体资源归属本店。 */
    record Fact(String resourceNo, Type type, String storeNo, String personnelNo, String name, int capacity,
            boolean openOccupied, long actualUsed) {
    }

    record Capacity(String resourceNo, Instant from, Instant to, int capacity, int used) {
    }

    /** {@code storeNo}、{@code skuNo} 为空表示不限门店、不限规格。 */
    record Skill(String personnelNo, String storeNo, String goodsNo, String skuNo, Instant validFrom,
            Instant validTo) {
    }

    record Window(String resourceNo, String storeNo, String assignmentNo, Instant startAt, Instant endAt,
            List<String> ruleNos) {
        public Window {
            ruleNos = List.copyOf(ruleNos);
        }
    }
}
