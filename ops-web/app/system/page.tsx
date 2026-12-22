"use client";

// 系统配置（矩阵 P-17.1）。平台端 18 个业务域的最后一个。
// 每个页签各自一个文件；这里只有页签、权限判断和挂载。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { TabHeader } from "@/components/ui/tab-header";
import { ApiResourceTab } from "./api-resource-tab";
import { AppVersionTab } from "./app-version-tab";
import { AppearanceTab } from "./appearance-tab";
import { AuthCodeTab } from "./auth-code-tab";
import { FlagsTab } from "./flags-tab";
import { IndustryTab } from "./industry-tab";
import { MarketTab } from "./market-tab";
import { ServiceScopeTab } from "./service-scope-tab";
import { StorageTab } from "./storage-tab";
import { StoreIndustryTab } from "./store-industry-tab";
import { TestIdentitySection } from "./test-identity-section";
import { TestPhoneTab } from "./test-phone-tab";
import { SYSTEM_COPY } from "./copy";

const TAB_KEYS = ["appearance", "market", "flags", "storage", "industry", "storeIndustry", "authCode", "scope",
  "testPhone", "appVersion", "apiResource"] as const;

export default function SystemPage() {
  return <Suspense fallback={null}><SystemInner /></Suspense>;
}

function SystemInner() {
  const c = useCopy(SYSTEM_COPY);
  const tabs = useNavTabs("/system", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "appearance" && <AppearanceTab c={c} canTheme={allow("system:theme:update")} canParam={allow("system:param:update")} />}
      {tab === "market" && <MarketTab c={c} canParam={allow("system:param:update")} />}
      {tab === "flags" && <FlagsTab c={c} canEnv={allow("system:env:switch")} />}
      {/* 看清单与发起回收是两个码：看是日常查看，删是不可逆操作 */}
      {tab === "storage" && <StorageTab c={c} canPurge={allow("system:media:purge")} />}
      {tab === "storeIndustry" && <StoreIndustryTab c={c} canWrite={allow("commerce:catalog:edit")} />}
      {tab === "industry" && <IndustryTab c={c} canWrite={allow("system:industry:update")} />}
      {/* 授权码字典改的是「一共有哪些门槛」，与类目树同权限（category:manage） */}
      {tab === "authCode" && <AuthCodeTab c={c} canWrite={allow("category:manage")} />}
      {tab === "scope" && <ServiceScopeTab c={c} canWrite={allow("system:industry:update")} />}
      {/*
        * 测试号白名单：读与写各一个独立码，**都不并进 system:param:***
        * —— 这一页把固定验证码明文显示出来，能看它就等于知道那几个号的登录码。
        */}
      {tab === "testPhone" && (
        <>
          <TestPhoneTab c={c} canWrite={allow("system:testphone:update")} />
          <TestIdentitySection c={c} canWrite={allow("system:testphone:update")} />
        </>
      )}
      {/* App 版本：看用 param:read（菜单），改最低版用单独的 app-version:update（已拍板 P5） */}
      {tab === "appVersion" && <AppVersionTab c={c} canWrite={allow("system:app-version:update")} />}
      {/* 接口资源：看用 param:read（菜单），停用与恢复用单独的 api-resource:update（只有超管） */}
      {tab === "apiResource" && <ApiResourceTab c={c} canWrite={allow("system:api-resource:update")} />}
    </div>
  );
}
