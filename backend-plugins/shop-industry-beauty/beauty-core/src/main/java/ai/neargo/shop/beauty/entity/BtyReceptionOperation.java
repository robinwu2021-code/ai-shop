package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** Durable scoped reception fact; never a shared customer master. */
@Getter
@Setter
@TableName("bty_reception_operation")
public class BtyReceptionOperation extends BaseEntity {
    /** 阶段取值（{@code phase}）：收下 → 待签到、待开单、待占用 → 成功或拒绝（两个终态）。只在这里写字面量。 */
    public static final String RECEIVED = "RECEIVED";
    public static final String ARRIVAL_PENDING = "TO_ARRIVE";
    public static final String OPEN_PENDING = "TO_OPEN";
    public static final String RESOURCE_PENDING = "TO_BOOK";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String REJECTED = "REJECTED";
    /** 散客登记（{@code action}）；登记与它在同一个事务里落成，没有中间阶段。 */
    public static final String REGISTER_GUEST = "REGISTER_GUEST";
    /** 接待异常（{@code action}）；了没了结看 {@code result} 里的状态。 */
    public static final String RECEPTION_EXCEPTION = "RECEPTION_EXCEPTION";
    /** entity_no; scoped internal persistence only. */
    private String entityNo;
    /** store_no; scoped internal persistence only. */
    private String storeNo;
    /** operation_no; scoped internal persistence only. */
    private String operationNo;
    /** actor_no; scoped internal persistence only. */
    private String actorNo;
    /** actor_realm; scoped internal persistence only. */
    private String actorRealm;
    /** actor_kind; scoped internal persistence only. */
    private String actorKind;
    /** endpoint; scoped internal persistence only. */
    private String endpoint;
    /** action; scoped internal persistence only. */
    private String action;
    /** key_hash; scoped internal persistence only. */
    private String keyHash;
    /** request_hash; scoped internal persistence only. */
    private String requestHash;
    /** appointment_no; scoped internal persistence only. */
    private String appointmentNo;
    /** work_order_no; scoped internal persistence only. */
    private String workOrderNo;
    /** identity_kind; scoped internal persistence only. */
    private String identityKind;
    /** identity_ref; scoped internal persistence only. */
    private String identityRef;
    /** phase; scoped internal persistence only. */
    private String phase;
    /** appointment_operation_no; scoped internal persistence only. */
    private String appointmentOperationNo;
    /** derived_key_hash; scoped internal persistence only. */
    private String derivedKeyHash;
    /** frozen_payload; scoped internal persistence only. */
    private String frozenPayload;
    /** result; scoped internal persistence only. */
    private String result;
    /** next_retry_at; scoped internal persistence only. */
    private LocalDateTime nextRetryAt;
    /** lease_until; scoped internal persistence only. */
    private LocalDateTime leaseUntil;
    /** failure_code; scoped internal persistence only. */
    private String failureCode;
}
