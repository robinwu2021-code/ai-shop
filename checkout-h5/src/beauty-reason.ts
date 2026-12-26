/**
 * 美业顾客接口的明细码 → 文案（简 / 繁 / 英 / 阿）。后端拒绝时原因在响应的 data.reason，文案由这里出
 * （TDD-美业旧柜台单收尾与明细码词条 §2.3）。美业预约页还没做，先备好词条；页面做好直接用 beautyReason。
 * 码表真源是后端 BeautyReasons.CUSTOMER，少一条 BeautyReasonsTest 就红。
 */
import type { Lang } from "./i18n";

type Copy = Record<Lang, string>;

/** 没有词条的码一律用这句，不把英文码显示给顾客 */
const FALLBACK: Copy = {
  "zh-CN": "没有完成，请刷新后再试",
  "zh-TW": "沒有完成，請重新整理後再試",
  "en": "This could not be completed. Please refresh and try again",
  "ar": "تعذّر إكمال العملية، يرجى تحديث الصفحة والمحاولة مرة أخرى",
};

const REASONS: Record<string, Copy> = {
  HOLD_NOT_LIVE: {
    "zh-CN": "预留的时间已失效，请重新选时间",
    "zh-TW": "預留的時間已失效，請重新選時間",
    "en": "The held time has expired. Please choose a time again",
    "ar": "انتهت صلاحية الموعد المحجوز مؤقتًا، يرجى اختيار الوقت من جديد",
  },
  CAPACITY_UNAVAILABLE: {
    "zh-CN": "这个时段已经约满，请换一个时间",
    "zh-TW": "這個時段已經約滿，請換一個時間",
    "en": "This time is fully booked. Please choose another time",
    "ar": "هذا الوقت محجوز بالكامل، يرجى اختيار وقت آخر",
  },
  RESOURCE_UNAVAILABLE: {
    "zh-CN": "这个时段暂时不能预约，请换一个时间",
    "zh-TW": "這個時段暫時不能預約，請換一個時間",
    "en": "This time is not available. Please choose another time",
    "ar": "هذا الوقت غير متاح، يرجى اختيار وقت آخر",
  },
  PLAN_START_IN_PAST: {
    "zh-CN": "选的时间已经过了，请重新选时间",
    "zh-TW": "選的時間已經過了，請重新選時間",
    "en": "That time has already passed. Please choose another time",
    "ar": "لقد مضى هذا الوقت، يرجى اختيار وقت آخر",
  },
  OUTSIDE_SALE_HOURS: {
    "zh-CN": "这个时间不提供选的项目，请换一个时间",
    "zh-TW": "這個時間不提供選的項目，請換一個時間",
    "en": "A selected service is not offered at that time. Please choose another time",
    "ar": "إحدى الخدمات المختارة غير متاحة في هذا الوقت، يرجى اختيار وقت آخر",
  },
  SERVICE_PRICE_ZERO: {
    "zh-CN": "这个项目暂时不能预约，请选其他项目或联系门店",
    "zh-TW": "這個項目暫時不能預約，請選其他項目或聯絡門店",
    "en": "This service cannot be booked right now. Please choose another or contact the store",
    "ar": "لا يمكن حجز هذه الخدمة حالياً، يرجى اختيار خدمة أخرى أو التواصل مع المتجر",
  },
  SERVICE_CHANGED: {
    "zh-CN": "项目的价格或内容刚改过，请重新选时间",
    "zh-TW": "項目的價格或內容剛改過，請重新選時間",
    "en": "The service was just updated. Please choose the time again",
    "ar": "تم تحديث الخدمة للتو، يرجى اختيار الوقت من جديد",
  },
  CURRENT_HOLD_EXISTS: {
    "zh-CN": "这笔预约已经占着一个时段，请刷新后再试",
    "zh-TW": "這筆預約已經佔著一個時段，請重新整理後再試",
    "en": "This booking already holds a time. Please refresh and try again",
    "ar": "هذا الحجز يشغل وقتًا بالفعل، يرجى تحديث الصفحة والمحاولة مرة أخرى",
  },
  RESOURCE_PLAN_REQUIRED: {
    "zh-CN": "请先选好时间",
    "zh-TW": "請先選好時間",
    "en": "Please choose a time first",
    "ar": "يرجى اختيار الوقت أولًا",
  },
  ALREADY_PAID: {
    "zh-CN": "这笔预约已经付过款",
    "zh-TW": "這筆預約已經付過款",
    "en": "This booking is already paid",
    "ar": "تم دفع هذا الحجز بالفعل",
  },
  CHECKOUT_FAILED: {
    "zh-CN": "这次结账建不成订单，请重新结账",
    "zh-TW": "這次結帳建不成訂單，請重新結帳",
    "en": "This checkout could not create an order. Please check out again",
    "ar": "تعذّر إنشاء طلب لهذا الدفع، يرجى إعادة المحاولة من جديد",
  },
  CUSTOMER_PAY_OFF: {
    "zh-CN": "请到柜台付款",
    "zh-TW": "請到櫃檯付款",
    "en": "Please pay at the counter",
    "ar": "يرجى الدفع عند الكاونتر",
  },
  DUE_CHANGED: {
    "zh-CN": "应付金额有变动，请重新确认账单",
    "zh-TW": "應付金額有變動，請重新確認帳單",
    "en": "The amount due has changed. Please review the bill again",
    "ar": "تغيّر المبلغ المستحق، يرجى مراجعة الفاتورة مرة أخرى",
  },
  PROPOSAL_CLOSED: {
    "zh-CN": "这项加项已经失效，请联系店员",
    "zh-TW": "這項加項已經失效，請聯絡店員",
    "en": "This added service is no longer available to confirm. Please ask the staff",
    "ar": "لم تعد هذه الخدمة الإضافية متاحة للتأكيد، يرجى سؤال الموظفين",
  },
  ITEM_TERMS_CHANGED: {
    "zh-CN": "价格或时间有变动，这一项没有加上，请联系店员",
    "zh-TW": "價格或時間有變動，這一項沒有加上，請聯絡店員",
    "en": "The price or duration has changed, so this service was not added. Please ask the staff",
    "ar": "تغيّر السعر أو المدة، لذلك لم تُضف هذه الخدمة، يرجى سؤال الموظفين",
  },
  TOO_MANY_ITEMS: {
    "zh-CN": "这张服务单的项目已经到上限，请联系店员",
    "zh-TW": "這張服務單的項目已達上限，請聯絡店員",
    "en": "This service order has reached its item limit. Please ask the staff",
    "ar": "بلغ طلب الخدمة هذا الحد الأقصى من العناصر، يرجى سؤال الموظفين",
  },
  CHECKOUT_UNCONFIRMED: {
    "zh-CN": "上一次结账还没有结果，请稍后再试",
    "zh-TW": "上一次結帳還沒有結果，請稍後再試",
    "en": "The previous checkout is still being confirmed. Please try again shortly",
    "ar": "لا يزال الدفع السابق قيد التأكيد، يرجى المحاولة بعد قليل",
  },
  ZERO_AMOUNT: {
    "zh-CN": "这张单合计 0 元，不用线上付款，请到柜台处理",
    "zh-TW": "這張單合計 0 元，不用線上付款，請到櫃檯處理",
    "en": "The total is zero, so there is nothing to pay online. Please see the counter",
    "ar": "الإجمالي صفر ولا يلزم الدفع عبر الإنترنت، يرجى مراجعة الكاونتر",
  },
  PAYMENT_IN_PROGRESS: {
    "zh-CN": "付款正在处理，请稍后再试",
    "zh-TW": "付款正在處理，請稍後再試",
    "en": "A payment is in progress. Please try again shortly",
    "ar": "هناك عملية دفع قيد التنفيذ، يرجى المحاولة بعد قليل",
  },
  APPOINTMENT_PAID_CONTACT_STORE: {
    "zh-CN": "预约已付款，要更改或取消请联系门店",
    "zh-TW": "預約已付款，要更改或取消請聯絡門店",
    "en": "This booking is paid. Contact the store to change or cancel it",
    "ar": "تم دفع هذا الحجز، يرجى التواصل مع المتجر لتغييره أو إلغائه",
  },
  SELF_CANCEL_CLOSED: {
    "zh-CN": "现在不能自己取消，请联系门店",
    "zh-TW": "現在不能自己取消，請聯絡門店",
    "en": "This booking can no longer be cancelled online. Contact the store",
    "ar": "لم يعد بالإمكان إلغاء هذا الحجز عبر الإنترنت، يرجى التواصل مع المتجر",
  },
  GOODS_SALE_PAUSED: {
    "zh-CN": "选的项目暂停销售，请换一个项目",
    "zh-TW": "選的項目暫停銷售，請換一個項目",
    "en": "A selected service is paused from sale. Please choose another one",
    "ar": "إحدى الخدمات المختارة متوقفة عن البيع مؤقتًا، يرجى اختيار خدمة أخرى",
  },
  GOODS_SALE_LIMIT_SHORT: {
    "zh-CN": "选的项目今天已经售完，请换一个项目或联系门店",
    "zh-TW": "選的項目今天已經售完，請換一個項目或聯絡門店",
    "en": "A selected service is sold out for today. Choose another one or contact the store",
    "ar": "نفدت إحدى الخدمات المختارة لهذا اليوم، يرجى اختيار خدمة أخرى أو التواصل مع المتجر",
  },
  PRICING_QUOTE_FAILED: {
    "zh-CN": "暂时无法计算价格，请联系门店",
    "zh-TW": "暫時無法計算價格，請聯絡門店",
    "en": "The price could not be calculated. Please contact the store",
    "ar": "تعذّر حساب السعر، يرجى التواصل مع المتجر",
  },
  PRICING_QUOTE_UNAVAILABLE: {
    "zh-CN": "暂时无法计算价格，请稍后再试",
    "zh-TW": "暫時無法計算價格，請稍後再試",
    "en": "The price cannot be calculated right now. Please try again later",
    "ar": "لا يمكن حساب السعر الآن، يرجى المحاولة لاحقًا",
  },
  PRICING_QUOTE_EXPIRED: {
    "zh-CN": "报价已过期，请重新提交",
    "zh-TW": "報價已過期，請重新送出",
    "en": "The quote has expired. Please submit again",
    "ar": "انتهت صلاحية السعر، يرجى الإرسال من جديد",
  },
  RESOURCE_REJECTED: {
    "zh-CN": "这个时段刚被约走，请换一个时间",
    "zh-TW": "這個時段剛被約走，請換一個時間",
    "en": "This time was just taken. Please choose another time",
    "ar": "تم حجز هذا الوقت للتو، يرجى اختيار وقت آخر",
  },
  ARRIVAL_REQUIRES_RESCHEDULE: {
    "zh-CN": "约定的时间已过，请改约",
    "zh-TW": "約定的時間已過，請改約",
    "en": "The booked time has passed. Please reschedule",
    "ar": "لقد مضى الوقت المحدد، يرجى إعادة تحديد الموعد",
  },
  REDO_ITEMS_FIXED: {
    "zh-CN": "补做只能是原来那个项目，时间可以改",
    "zh-TW": "補做只能是原來那個項目，時間可以改",
    "en": "A redo must be the original service. You can still change the time",
    "ar": "يجب أن تكون الإعادة للخدمة نفسها، ويمكنك تغيير الوقت",
  },
  REDO_FREE: {
    "zh-CN": "这次是免费补做，不用付款",
    "zh-TW": "這次是免費補做，不用付款",
    "en": "This redo is free. No payment is needed",
    "ar": "هذه الإعادة مجانية ولا حاجة إلى الدفع",
  },
  APPOINTMENT_CHANGED: {
    "zh-CN": "预约刚有变动，请重新打开再试",
    "zh-TW": "預約剛有變動，請重新打開再試",
    "en": "Your booking was just updated. Please open it again and retry",
    "ar": "تم تحديث حجزك للتو، يرجى فتحه من جديد والمحاولة مرة أخرى",
  },
  SEARCH_INCOMPLETE: {
    "zh-CN": "可约时间没能查全，请换一天或稍后再试",
    "zh-TW": "可約時間沒能查全，請換一天或稍後再試",
    "en": "Not all available times could be checked. Please try another day or try again later",
    "ar": "تعذر التحقق من جميع الأوقات المتاحة، يرجى اختيار يوم آخر أو المحاولة لاحقًا",
  },
  DEPENDENCY_UNAVAILABLE: {
    "zh-CN": "系统暂时不可用，请稍后再试",
    "zh-TW": "系統暫時無法使用，請稍後再試",
    "en": "The system is temporarily unavailable. Please try again later",
    "ar": "النظام غير متاح مؤقتًا، يرجى المحاولة لاحقًا",
  },
  STOCK_SHORT_ITEMS: {
    "zh-CN": "商品库存不足，请联系门店",
    "zh-TW": "商品庫存不足，請聯絡門店",
    "en": "Not enough stock. Please contact the store",
    "ar": "المخزون غير كافٍ، يرجى التواصل مع المتجر",
  },
};

/** @param data 错误响应的 data */
export function beautyReason(lang: Lang, data: unknown): string {
  const reason = (data as { reason?: unknown } | null | undefined)?.reason;
  const copy = typeof reason === "string" && Object.prototype.hasOwnProperty.call(REASONS, reason) ? REASONS[reason]! : FALLBACK;
  return copy[lang];
}
