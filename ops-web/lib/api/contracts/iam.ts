// 覆盖范围：员工账号、角色与 RBAC、数据域授权、操作审计（P-1.1）。
import type { AuditLog, CreatedStaff, MenuFunction, Page, RoleDef, Staff } from "@/lib/types";
import type { MyOpsApiKey, RegisterOpsApiKey } from "@/lib/types/ops-api-key";
import type { Role } from "@/lib/auth";
import type { AuditQ, StaffQ } from "../query";

export interface IamApi {
  /** 查询本人的 API 密钥元数据。 */
  listMyApiKeys(): Promise<MyOpsApiKey[]>;
  /** 绑定本机生成的密钥摘要。 */
  registerMyApiKey(request: RegisterOpsApiKey): Promise<MyOpsApiKey>;
  /** 撤销本人持有的 API 密钥。 */
  revokeMyApiKey(keyNo: string): Promise<void>;
  listStaffs(q?: StaffQ): Promise<Page<Staff>>;
  /** 停用/启用（软删除语义，不删账号 —— 审计要能追溯到人）。 */
  setStaffEnabled(staffNo: string, enabled: boolean): Promise<Staff>;
  /**
   * 免二次验证白名单（`POST /ops/staff/second-factor-exempt`）。
   * 理由必填（进审计）；不能给自己勾（后端 10420）。
   */
  setStaffSecondFactorExempt(staffNo: string, exempt: boolean, reason: string): Promise<Staff>;
  /**
   * 新建员工。邮件模式返回掩码收件邮箱，响应模式返回一次性初始密码。
   *
   * 密码由后端生成而不是界面传：收明文的问题不是加密与否，
   * 是谁都能在 devtools 里看到刚给同事设的密码，且它会顺着请求体进日志。
   */
  createStaff(username: string, realName: string, roles: string[]): Promise<CreatedStaff>;
  /**
   * 改角色（**多角色**）。权限取并集。
   *
   * ⚠️ **不能改自己**（10420）—— 否则有 iam:staff:update 的人能给自己加超管。
   * UI 上把自己那行的编辑入口禁掉，别让人点完才知道。
   */
  setStaffRoles(staffNo: string, roles: string[]): Promise<Staff>;
  /**
   * 数据域授权（P-1.1.3）。只对受限角色有意义 ——
   * 给全量角色配 scope 会让人以为它被限制了，实际没有，所以直接拒绝。
   */
  setStaffScope(staffNo: string, scope: { merchantNo?: string; communityNo?: string; pickupNo?: string }): Promise<Staff>;

  // ── 角色与功能点 ───────────────────────────────────────────────────────
  //
  // **2026-08-12 换源**：原来这一组调的是 `/ops/roles`，后端从来没有过那个路径 ——
  // 页面有完整的权限树和保存按钮，点下去 404。缺口在守卫里诚实登记着，
  // 但对着屏幕的人不知道。
  //
  // 现在接的是 `/ops/perm/**`，且授权单位从**权限码**换成**功能点**：
  // 勾什么 = 库里存什么 = 那个人登录后菜单长什么样，中间没有翻译层。

  listRoles(): Promise<RoleDef[]>;
  /** 功能与功能点全集 —— 权限树的数据源。与 `menu()` 的差别：这个不按人切片。 */
  listPermFunctions(): Promise<MenuFunction[]>;
  /**
   * 菜单调序：同级内上移/下移。
   *
   * 顺序存在库里（`sys_function_point.sort`），改完所有人的菜单与页面 tab 都跟着变
   * —— 它不是个人偏好，所以挂在 `iam:role:grant` 上。
   * 边界（首项上移/末项下移）是 no-op，不报错。
   */
  movePermFunction(functionCode: string, direction: "UP" | "DOWN"): Promise<void>;
  movePermPoint(pointCode: string, direction: "UP" | "DOWN"): Promise<void>;
  /**
   * 整段重排（拖动用）：传该父级下的**完整顺序**。
   *
   * 与 move 并存而不是取代它 —— ↑/↓ 是键盘可达的那条路，
   * 而原生拖拽在触屏与辅助技术下不可靠。
   * 服务端会校验 codes 与现有集合完全相同，只是顺序不同。
   */
  reorderPermFunctions(codes: string[]): Promise<void>;
  reorderPermPoints(functionCode: string, codes: string[]): Promise<void>;
  /** 某个角色已勾的功能点码。 */
  getRolePoints(roleCode: string): Promise<string[]>;
  /**
   * 改角色的功能点。
   *
   * ⚠️ **内置角色会被拒（10440）**：它们是 `Perms.java` 的镜像，
   * 改了会与回落表分叉，而什么时候回落不由前端决定。UI 上禁用而不是隐藏。
   *
   * **不会踢会话**（2026-08-13 起）：判权是现算的，会话里存的是角色，
   * 角色没变 —— 改完下一个请求就是新配置，同实例 0 延迟，跨实例最坏一个 TTL。
   * 要立刻收回请用 {@link forceLogoutRole}。
   */
  setRolePoints(roleCode: string, pointCodes: string[]): Promise<RoleDef>;
  createRole(roleCode: string, name: string): Promise<RoleDef>;
  /** 改角色展示名。**只改名不改码** —— 码是授权的键。预置角色会被拒（10440）。 */
  renameRole(roleCode: string, name: string): Promise<RoleDef>;
  /**
   * 删角色。**还有人在用会被拒（10441）** —— 用 `staffCount` 提前拦在点击之前。
   *
   * 叫 `remove*` 而不是 `delete*` / `archive*`：命名约定禁止 `delete*`，
   * 而 `archive*` 按约定要配一个 `unarchive*`，角色没有「恢复」这条路。
   *
   * ⚠️ 实测更正：它**是逻辑删除**（行还在，`deleted=1`），
   * 我一开始在这里写的「角色这个是真删」是错的。
   */
  removeRole(roleCode: string): Promise<void>;
  /**
   * **强制该角色的成员重新登录**（紧急撤回）。
   *
   * 普通调权用不到它 —— 改完功能点本来就立刻生效。这条是给
   * 「权限开错了要立刻收回」准备的：跨实例最坏要等一个 TTL（60 秒），
   * 而那一刻 60 秒不能接受。
   *
   * ⚠️ **它会打断这些人正在做的事**（填了一半的表单、写了一半的裁决说明）。
   * 所以在界面上是二级按钮 + 二次确认，且后端单独记高危审计。
   *
   * @returns 实际踢掉的会话数 —— 一个人可能有多个设备/标签页
   */
  forceLogoutRole(roleCode: string): Promise<{ kicked: number }>;

  /** 审计日志（P-1.1.4）。**只读**：没有 delete/update，合规要求不可篡改。 */
  listAuditLogs(q?: AuditQ): Promise<Page<AuditLog>>;

  /**
   * 平台预置的 B 端角色（不含 OWNER）与可授的权限码表（`GET /ops/biz-roles`）。
   * 判权只读库里的 `mch_role_point`，改预置角色的码就是在这里改，不发版。
   */
  templates(): Promise<RoleTemplate[]>;
  templateAudit(templateCode: string): Promise<{ actor: string; action: string; time: string; reason: string }[]>;
  templateHistory(templateCode: string): Promise<RoleTemplate[]>;
  saveTemplate(cmd: TemplateCommand): Promise<void>;
  publishTemplate(cmd: TemplateCommand): Promise<void>;
  setAvailability(cmd: TemplateCommand): Promise<void>;
  listBizRoles(): Promise<BizBuiltinRoles>;
  /** 整体替换一个预置 B 端角色的权限码（`PUT /ops/biz-role/points`）；对所有商家下一个请求就生效 */
  setBizRolePoints(roleCode: string, points: string[]): Promise<BizRole>;
}

/** 一个 B 端角色：码、名、权限码与一一对应的中文说明（说明由后端给，前端不抄） */
export interface BizRole { roleCode: string; name: string; builtin: boolean; perms: string[]; permLabels: string[]; usedBy: number }
export interface BizBuiltinRoles { roles: BizRole[]; points: { code: string; label: string }[] }

export type TemplateAvailability = "OPEN" | "CLOSED" | "ARCHIVED";
export type TemplateAudience = "ALL" | "ALLOWLIST";

export interface RoleTemplate {
  meta: { category: string; description: string; industry: string; tier: string; sortNo: number };
  templateCode: string; rev: number; name: string; points: string[]; draft: boolean;
  availability: TemplateAvailability; audience: TemplateAudience;
  entities: string[]; lockVersion: number; adoptedCount: number; publishedPoints: string[];
}
export type TemplateCommand = Partial<RoleTemplate> & { templateCode: string; expectedVersion: number; reason: string };
