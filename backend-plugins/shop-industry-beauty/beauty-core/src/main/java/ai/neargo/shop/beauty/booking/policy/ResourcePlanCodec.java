package ai.neargo.shop.beauty.booking.policy;

import ai.neargo.shop.beauty.booking.policy.ResourceDemandNormalizer.Demand;
import ai.neargo.shop.beauty.booking.policy.ResourceDemandNormalizer.Interval;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import java.util.List;

/** 冻结计划的解码：严格校验交给平台的 {@link ResourcePlanContract}，这里只换成引擎内部类型。 */
public final class ResourcePlanCodec {
    private ResourcePlanCodec() {
    }

    public static FrozenPlan decode(String frozen) {
        var plan = ResourcePlanContract.decode(frozen);
        return new FrozenPlan(plan.demands().stream().map(value -> new Demand(value.resourceNo(),
                        value.sourceLineRef(), value.quantity(), value.intervals().stream()
                                .map(span -> new Interval(span.startAt(), span.endAt())).toList())).toList(),
                plan.qualifications().stream().map(value -> new Qualification(value.resourceNo(),
                        value.sourceLineRef(), value.goodsNo(), value.skuNo(), value.required())).toList());
    }

    /** 分组号固定以「项目号:」开头（见 {@code AppointmentMatching}）。 */
    public static boolean ofItem(String sourceLineRef, String itemNo) {
        return sourceLineRef.startsWith(itemNo + ":");
    }

    public static String itemNo(String sourceLineRef) {
        return sourceLineRef.substring(0, sourceLineRef.indexOf(':'));
    }

    /** 已经过 {@link ResourcePlanContract.FrozenPlan} 校验的不可变视图；不代表许可或容量。 */
    public record FrozenPlan(List<Demand> demands, List<Qualification> qualifications) {
        public FrozenPlan {
            demands = List.copyOf(demands);
            qualifications = List.copyOf(qualifications);
        }

        /** 只取一个预约项目的需求与资质。 */
        public FrozenPlan item(String itemNo) {
            return new FrozenPlan(demands.stream().filter(d -> ofItem(d.sourceLineRef(), itemNo)).toList(),
                    qualifications.stream().filter(q -> ofItem(q.sourceLineRef(), itemNo)).toList());
        }
    }

    /** 显式的资质要求；{@code required=false} 是豁免证据，不能从缺项目推断。 */
    public record Qualification(String resourceNo, String sourceLineRef, String goodsNo, String skuNo,
            boolean required) {
    }
}
