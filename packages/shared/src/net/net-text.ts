// 传输层自己要对用户说的话：断网、登录失效、响应坏了、文件太大 —— 这些时候后端没有文案可用。
//
// 不放进两端的 i18n 词条：shared 够不到 vue-i18n 实例（见 utils/locale.ts），而且两端说的是同一句。
import { currentLang } from "@shared/utils/locale";
import type { I18nText } from "@shared/types";

const TEXT = {
  network: {
    "zh-CN": "网络连接失败，请检查网络后重试",
    en: "Can't connect. Check your network and try again",
    ar: "تعذّر الاتصال. تحقّق من الشبكة ثم أعد المحاولة",
  },
  sessionExpired: {
    "zh-CN": "登录已失效，请重新登录",
    en: "Your session has expired. Please sign in again",
    ar: "انتهت صلاحية الجلسة. يُرجى تسجيل الدخول مجددًا",
  },
  badResponse: {
    "zh-CN": "服务暂时不可用，请稍后再试",
    en: "Service is temporarily unavailable. Please try again later",
    ar: "الخدمة غير متاحة مؤقتًا. يُرجى المحاولة لاحقًا",
  },
  requestFailed: {
    "zh-CN": "操作没有成功，请重试",
    en: "Something went wrong. Please try again",
    ar: "حدث خطأ ما. يُرجى المحاولة مرة أخرى",
  },
  uploadFailed: {
    "zh-CN": "上传失败，请重试",
    en: "Upload failed. Please try again",
    ar: "فشل الرفع. يُرجى المحاولة مرة أخرى",
  },
  downloadFailed: {
    "zh-CN": "下载失败，请重试",
    en: "Download failed. Please try again",
    ar: "فشل التنزيل. يُرجى المحاولة مرة أخرى",
  },
  tooBig: {
    "zh-CN": "这个文件太大了，换一个小一点的",
    en: "This file is too large. Choose a smaller one",
    ar: "هذا الملف كبير جدًا. اختر ملفًا أصغر",
  },
  tooBigImage: {
    "zh-CN": "这张图太大了，换一张小一点的（最大 5MB）",
    en: "This image is too large. Choose a smaller one (5 MB max)",
    ar: "هذه الصورة كبيرة جدًا. اختر صورة أصغر (5 ميغابايت كحد أقصى)",
  },
  tooBigAvatar: {
    "zh-CN": "这张头像太大了，换一张小一点的（最大 5MB）",
    en: "This profile photo is too large. Choose a smaller one (5 MB max)",
    ar: "صورة الملف الشخصي كبيرة جدًا. اختر صورة أصغر (5 ميغابايت كحد أقصى)",
  },
  tooBigCert: {
    "zh-CN": "这张证照图太大了，换一张小一点的（最大 5MB）",
    en: "This license photo is too large. Choose a smaller one (5 MB max)",
    ar: "صورة الترخيص كبيرة جدًا. اختر صورة أصغر (5 ميغابايت كحد أقصى)",
  },
  tooBigZip: {
    "zh-CN": "压缩包太大了，拆成几个小包分次导入",
    en: "This ZIP file is too large. Split it and import the parts separately",
    ar: "الملف المضغوط كبير جدًا. قسّمه إلى ملفات أصغر واستوردها على دفعات",
  },
} satisfies Record<string, I18nText>;

export type NetTextKey = keyof typeof TEXT;

/** 每次现取语言，不缓存：用户切完语言，下一句提示就该是新语言 */
export function netText(key: NetTextKey): string {
  const text: I18nText = TEXT[key];
  return text[currentLang()] ?? text["zh-CN"];
}
