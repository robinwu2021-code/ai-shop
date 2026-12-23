"use client";

// 页面级分期兜底：URL 直达「当前阶段未解锁」功能时，拦截并提示，不渲染真实页面。
// 集中在 AppShell 的 main 内，避免逐页包裹。可访问则透传 children。
import { usePathname, useSearchParams } from "next/navigation";
import Link from "next/link";
import { Lock, ShieldOff, type LucideIcon } from "lucide-react";
import { routeBackendPending, routeDenied, routeLockedPhase } from "@/lib/nav";
import { useServerMenu } from "@/lib/stores/server-menu";
import { PHASE_KEY, CURRENT_PHASE } from "@/lib/phase";
import { useAuth } from "@/lib/auth";
import { useI18n } from "@/lib/i18n";

export function PhaseGuard({ children }: { children: React.ReactNode }) {
  const pathname = usePathname();
  const sp = useSearchParams();
  const perms = useAuth((s) => s.perms);
  const { t } = useI18n();

  const serverHrefs = useServerMenu((s) => s.hrefSet);
  const loaded = useServerMenu((s) => s.loaded);

  // 后端还没有的页面：菜单已收起，收藏夹或直接输网址进来的给一句说明，不让接口逐个报错。
  // 先于权限判断：这种页面谁都用不了，说成「没有权限」会让人白找管理员授权
  if (routeBackendPending(pathname, sp.get("tab"))) {
    return <Blocked icon={Lock} title={t("phase.lockedTitle")} desc={t("phase.pendingDesc")} />;
  }
  // 菜单外的页面直接打开：说清楚是没权限，而不是让页面的接口一个个被网关拒成一片空白
  if (loaded && routeDenied(pathname, sp.get("tab"), sp.get("view"), serverHrefs, perms)) {
    return <Blocked icon={ShieldOff} title={t("phase.deniedTitle")} desc={t("phase.deniedDesc")} />;
  }

  const locked = routeLockedPhase(pathname, sp.get("tab"), sp.get("view"), perms);
  if (!locked) return <>{children}</>;

  return (
    <Blocked
      icon={Lock}
      title={t("phase.lockedTitle")}
      desc={t("phase.lockedDesc", {
        feature: `${t(PHASE_KEY[locked])} ${t("phase.suffix")}`,
        phase: t(PHASE_KEY[locked]),
        current: t(PHASE_KEY[CURRENT_PHASE]),
      })}
    />
  );
}

function Blocked({ icon: Icon, title, desc }: { icon: LucideIcon; title: string; desc: string }) {
  const { t } = useI18n();
  return (
    <div className="flex min-h-[60vh] flex-col items-center justify-center text-center">
      <div className="mb-4 flex size-14 items-center justify-center rounded-sheet bg-primary/8 text-primary-ink">
        <Icon className="size-6" />
      </div>
      <div className="mb-1 txt-title">{title}</div>
      <p className="max-w-md txt-body text-muted-foreground">{desc}</p>
      <Link
        href="/"
        className="focus-ring mt-5 rounded-field bg-secondary px-4 py-2 txt-strong text-foreground transition-colors hover:bg-accent"
      >
        {t("phase.backHome")}
      </Link>
    </div>
  );
}
