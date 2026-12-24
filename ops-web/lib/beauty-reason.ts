// 美业接口的明细码 → 人话（简 / 英；繁体由 toTraditional 从简体转）。
//
// 后端拒绝时 msg 只是「数据已变更」这类通用说法，真正的原因在 data.reason（TDD-美业旧柜台单收尾与明细码词条 §2.3）。
// 命中这里就换成具体说明；没命中的照旧显示后端的 msg，不把英文码露给运营。
// 码表真源是后端 BeautyReasons，少一条 BeautyReasonsTest 就红。
import { toTraditional } from "@/lib/i18n/zh-tw";

const REASONS: Record<string, [zh: string, en: string]> = {
  STORE_NOT_BEAUTY: ["这家门店不是美业门店，不能使用美业功能", "This store is not a beauty store, so beauty features are not available"],
  NO_PERMISSION: ["账号没有处理自己服务任务的权限，请联系店长", "This account cannot handle its own service tasks. Please contact the store manager"],
  ACCOUNT_NOT_LINKED: ["登录账号还没有绑定技师，请联系店长", "This account is not linked to a technician yet. Please contact the store manager"],
  NOT_IN_STORE: ["技师不在这家门店任职，请切换门店或联系店长", "The technician does not work at this store. Switch stores or contact the store manager"],
  ASSIGNMENT_NOT_EFFECTIVE: ["技师在这家门店的任职还没生效或已过期，请联系店长", "The technician's assignment at this store has not started or has ended. Please contact the store manager"],
  STORE_PAUSED: ["技师在这家门店已暂停，请联系店长", "The technician is paused at this store. Please contact the store manager"],
  HOLD_NOT_LIVE: ["预留的时间已失效，请重新选时间", "The held time has expired. Please choose a time again"],
  ACTUAL_OUTSIDE_BOOKING: ["还没到预约时间，不能提前开始", "It is before the booked time, so the service cannot start yet"],
  CAPACITY_UNAVAILABLE: ["这个时段已经约满，请换一个时间", "This time is fully booked. Please choose another time"],
  RESOURCE_UNAVAILABLE: ["这个时段技师或房间不可用，请换一个时间", "The technician or room is not available then. Please choose another time"],
  PLAN_START_IN_PAST: ["选的时间已经过了，请重新选时间", "That time has already passed. Please choose another time"],
  OUTSIDE_SALE_HOURS: ["这个时间不提供选的项目，请换一个时间", "A selected service is not offered at that time. Please choose another time"],
  SERVICE_CHANGED: ["项目的价格或内容刚改过，请重新选时间", "The service was just updated. Please choose the time again"],
  CURRENT_HOLD_EXISTS: ["这笔预约已经占着一个时段，请刷新后再试", "This booking already holds a time. Please refresh and try again"],
  NEXT_BOOKING_OVERLAP: ["延长会和后面的预约重叠", "The extra time overlaps the next booking"],
  BOOKINGS_AFFECTED: ["还有未完成的预约会受影响，请先改约再保存", "Open bookings would be affected. Reschedule them before saving"],
  SCHEDULE_OVERLAP: ["和其他班次或别家门店的班重叠，请调整时间", "This overlaps another shift or a shift at another store. Please adjust the time"],
  NO_SCHEDULE: ["这位技师还没有排班，本来就约不到，不用请假", "This technician has no schedule and cannot be booked, so no leave is needed"],
  STAFF_UNAVAILABLE: ["这位技师暂时不能接手，请换一位", "This technician cannot take over right now. Please choose someone else"],
  STAFF_CHANGED: ["技师已经换过，请重新查看", "The technician has already been changed. Please check again"],
  TRADE_ORDER_UNPAID: ["还没付清，收款后才能开始服务", "This is not fully paid. Collect the payment before starting"],
  STEPS_UNFINISHED: ["还有步骤没做完，不能完工", "Some steps are not finished, so the service cannot be completed"],
  GOODS_UNPAID: ["还有商品没付款，请先结账或撤掉再关单", "Some products are unpaid. Check out or remove them before closing"],
  RESOURCE_PLAN_REQUIRED: ["还没安排技师和时间，请先安排", "A technician and time must be arranged first"],
  TASK_STARTED: ["服务已经开始，不能再改", "The service has started and cannot be changed"],
  TOO_MANY_ITEMS: ["一张服务单最多 10 项", "A service order can have up to 10 items"],
  ADD_ITEM_FIRST: ["请先把项目加到服务单，再结账", "Add the item to the service order before checking out"],
  ALREADY_PAID: ["已经付过款，要取消请走退款", "This is already paid. To cancel, use a refund"],
  PAYMENT_IN_PROGRESS: ["正在付款，请完成或取消付款后再操作", "A payment is in progress. Finish or cancel it first"],
  APPOINTMENT_PAID_CONTACT_STORE: ["预约已付款，要更改或取消请联系门店", "This booking is paid. Contact the store to change or cancel it"],
  PRICING_QUOTE_FAILED: ["无法计算这笔服务的价格，请检查服务项目与定价", "The price could not be calculated. Please check the services and pricing"],
  PRICING_QUOTE_UNAVAILABLE: ["暂时无法计算价格，请稍后再试", "The price cannot be calculated right now. Please try again later"],
  PRICING_QUOTE_EXPIRED: ["报价已过期，请重新结账", "The quote has expired. Please check out again"],
  TASK_UNFINISHED: ["这项服务还没结束，结束后才能申请", "The service is not finished yet. Apply after it ends"],
  AFTERSALE_OPEN: ["这项已经有售后在处理", "An after-sales request is already open for this item"],
  REFUND_EXCEEDS: ["超过还能退的金额，请重新查看", "This is more than can still be refunded. Please check again"],
  OWN_APPLICATION: ["自己提的要请别人批准", "Someone else must approve a request you made"],
  UNBILLED_GOODS: ["还有商品没结账", "Some products have not been checked out"],
  UNBOUND_TASKS: ["还有服务没结账", "Some services have not been checked out"],
  NO_SOURCE: ["还没有结账", "Nothing has been checked out yet"],
  SOURCE_UNPAID: ["还有订单没付清", "Some orders are not fully paid"],
  SOURCE_UNAVAILABLE: ["暂时读不到订单金额，请稍后再看", "The order amount cannot be read right now. Please check later"],
  SOURCE_INCOMPLETE: ["有订单的金额还没确认", "Some order amounts are not confirmed yet"],
  CURRENCY_AGGREGATE_INCOMPLETE: ["合计金额还没确认", "The total is not confirmed yet"],
  LOCAL_SNAPSHOT_CHANGED: ["服务单刚被改过，请重新查看", "The service order was just changed. Please check again"],
  RESOURCE_REJECTED: ["这个时段已经被约走，请换一个时间", "This time was just taken. Please choose another time"],
  ARRIVAL_REQUIRES_RESCHEDULE: ["约定的时间已过，请改约", "The booked time has passed. Please reschedule"],
  APPOINTMENT_CHANGED: ["这笔预约刚被别人改过，请重新打开再试", "Someone just changed this booking. Please open it again and retry"],
  APPOINTMENT_CUSTOMER_SET: ["这笔预约已经登记了别的顾客", "This booking already has another customer"],
  WORK_ORDER_OPENED: ["已经开了服务单，不能再改预约的顾客", "A service order is already open, so the booking's customer cannot be changed"],
  EXCEPTION_RESOLVED: ["这条异常已经由别人处理了，请刷新查看", "Someone else already handled this. Please refresh"],
  REDO_SCHEDULED: ["这次补做已经排了预约", "This redo has already been scheduled"],
  REDO_ITEMS_FIXED: ["补做只能是原来那个项目，时间和技师可以改", "A redo must be the original service. Only the time and technician can change"],
  REDO_FREE: ["这是免费补做，不用付款", "This is a free redo. No payment is needed"],
  CHECKOUT_IN_PROGRESS: ["这些项目正在另一次结账里，请接着那一次收款", "These items are already in another checkout. Continue that one"],
  CHECKOUT_FAILED: ["这次结账建不成订单，请重新结账", "This checkout could not create an order. Please check out again"],
  CHECKOUT_UNCONFIRMED: ["还不确定这次结账有没有建成订单，请稍后再试", "It is not yet clear whether this checkout created an order. Please try again later"],
  TASK_BILLED: ["这些项目已经付过款了", "These items have already been paid"],
  APPOINTMENT_NOT_STARTED: ["还没到约定的时间", "The booked time has not come yet"],
  SEARCH_INCOMPLETE: ["可约时间没能查全，请缩小范围再试", "Not all available times could be checked. Please narrow the search and try again"],
  DEPENDENCY_UNAVAILABLE: ["系统暂时不可用，请稍后再试", "The system is temporarily unavailable. Please try again later"],
  RESOURCE_RELEASE_REQUIRED: ["请先取消这笔预约", "Please cancel this booking first"],
  CONFLICT: ["资料已更新，请刷新后再试", "This was just updated. Please refresh and try again"],
  STOCK_SHORT_ITEMS: ["商品库存不足，请减少数量或撤掉后再试", "Not enough stock. Reduce the quantity or remove the product"],
  SELF_CANCEL_CLOSED: ["现在不能自己取消，请联系门店", "This booking can no longer be cancelled online. Contact the store"],
  GOODS_SALE_PAUSED: ["有商品暂停销售，请撤掉后再结账", "A product is paused from sale. Remove it before checking out"],
  GOODS_SALE_LIMIT_SHORT: ["有商品超过今日限量，请减少数量或撤掉后再结账", "A product is over today's limit. Reduce the quantity or remove it before checking out"],
  SV_PARTIAL_REFUND: ["用储值付的不能只退一部分", "Stored-value payments cannot be partly refunded"],
  PAY_REFUND_EXCEEDS: ["超过这张订单还能退的金额", "This is more than can still be refunded on this order"],
  STORE_ORDER_STATE_INVALID: ["订单现在的状态不能这样操作", "The order's current status does not allow this"],
  AFTERSALE_AMOUNT_INVALID: ["退款金额不正确，请重新填写", "The refund amount is not valid. Please enter it again"],
};

/** 错误响应的 data → 当前语言的说明；没有原因码、或码没登记时返回 null */
export function beautyReason(data: unknown, locale: string): string | null {
  const reason = (data as { reason?: unknown } | null | undefined)?.reason;
  if (typeof reason !== "string" || !Object.hasOwn(REASONS, reason)) return null;
  const [zh, en] = REASONS[reason]!;
  return locale === "en" ? en : locale === "zh-TW" ? toTraditional(zh) : zh;
}
