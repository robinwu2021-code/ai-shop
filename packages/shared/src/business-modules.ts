/** 宿主实际交付的能力。未知字段、缺失的桥接依赖一律不授予。 */
const codes = ["food", "beauty", "sales-channel", "food-commerce", "retail-commerce"] as const;
export type BusinessModule = typeof codes[number];

export function businessModules(input: unknown): BusinessModule[] {
  if (!Array.isArray(input)) return [];
  return codes.filter((code) => {
    if (!input.includes(code)) return false;
    if (code === "food-commerce") return input.includes("food") && input.includes("sales-channel");
    return code !== "retail-commerce" || input.includes("sales-channel");
  });
}

export function allowsPermission(modules: readonly string[], code: string): boolean {
  if (/^biz:(booking|service)(:|$)/.test(code)) return modules.includes("beauty");
  if (code.startsWith("system:commerce:")) return modules.includes("sales-channel");
  return true;
}

/** 只识别独立路径段。采购商城 /commerce 和资质登记等基础业务保留。 */
export function allowsLink(modules: readonly string[], url: string): boolean {
  const parts: string[] = [];
  let path: string;
  try {
    path = decodeURIComponent(url.split("?")[0] ?? "").replace(/\\/g, "/").toLowerCase();
  } catch {
    return false;
  }
  for (const part of path.split("/")) {
    if (part === "..") parts.pop();
    else if (part && part !== ".") parts.push(part);
  }
  return parts.every((part, i) => {
    if (part === "commerce" && parts[i - 1] === "x") return modules.includes("sales-channel");
    if (part === "booking") return modules.includes("beauty");
    if (part === "dine") return modules.includes("food");
    return !codes.some((code) => code === part) || modules.includes(part);
  });
}
