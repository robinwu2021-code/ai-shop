package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;

/**
 * 一条待确认的加项（TDD-美业顾客自助付款与加项确认 §2.6），店员与顾客看到的一样。金额是最小货币单位。
 *
 * @param status {@code PENDING}、{@code CONFIRMED}、{@code DECLINED}、{@code EXPIRED}、{@code WITHDRAWN}；
 *     到时间没确认、服务单已做完或撤掉的都是 {@code EXPIRED}
 * @param name 项目名，暂时查不到为空
 * @param personnelName 指定的技师；没指定、由门店安排，或查不到为空
 * @param startAt 指定的开始时间；没指定为空，接在正在做的项目后面
 * @param plannedEndAt 发起时预计这一项做完的时刻
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ItemProposalVO(String proposalNo, String workOrderNo, String status, String skuNo, String name,
        String personnelName, OffsetDateTime startAt, long priceMinor, String currency, int addedMinutes,
        OffsetDateTime plannedEndAt, OffsetDateTime expiresAt) {}
