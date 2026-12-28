import { allowsLink } from "../business-modules";

/** 消息、推送和普通跳转共用当前会话的业务范围。 */
export function guardModuleNavigation(current: () => readonly string[]): void {
  const guard = {
    invoke({ url }: { url: string }) {
      if (!allowsLink(current(), url)) return false;
    },
  };
  for (const method of ["navigateTo", "redirectTo", "switchTab", "reLaunch"] as const) {
    uni.addInterceptor(method, guard);
  }
}
