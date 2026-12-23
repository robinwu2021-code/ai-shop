package ai.neargo.shop.beauty.dto;

import java.time.LocalDate;

/**
 * 门店一天的来客概览（TDD-美业当日概览与服务历史）；{@code date} 按门店当地时区 {@code zoneId} 算。
 *
 * @param booked 当天的预约，不含已取消，含爽约
 * @param expected 其中还没到店的
 * @param visitors 当天到店的，含现场客；到店后又取消的也算，所以可能大于后三项之和
 * @param waiting 到了，还没开始做
 * @param inService 正在做
 * @param finished 做完了
 */
public record DayOverviewVO(LocalDate date, String zoneId, long booked, long expected, long visitors, long waiting,
        long inService, long finished) {}
