package ai.neargo.shop.beauty.dto;

/** 一位技师现在为什么接不了这项服务；取的是换人准入第一处不过的地方。只说是哪一类，不带请假事由和占着时间的是谁。 */
public enum AssigneeUnavailableReason {
    /** 要接手的那一刻不在班：今天没班、已经下班或还没上班。 */
    OFF_DUTY,
    /** 接手时在班，但班次不够做完。 */
    SHIFT_TOO_SHORT,
    /** 有班，但请了假。 */
    ON_LEAVE,
    /** 不会做这个项目。 */
    SKILL_MISSING,
    /** 那段时间已经有别的安排。 */
    BUSY,
    /** 不是他的问题：同一项目要一起重排的房间、设备或另一位技师没空。换谁都一样。 */
    SHARED_RESOURCE_UNAVAILABLE,
    /** 其他，例如门店暂停营业。 */
    OTHER
}
