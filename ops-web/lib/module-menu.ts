import { allowsLink, allowsPermission } from "../../packages/shared/src/business-modules";
import type { NavSection } from "./nav";
import { UI_PERM_MAP } from "./perm-map";

export function moduleMenu(tree: NavSection[], modules: string[]): NavSection[] {
  const permitted = (code: string) => {
    const mapped = UI_PERM_MAP[code];
    return allowsPermission(modules, typeof mapped === "string" ? mapped : code);
  };
  return tree.flatMap((section) => {
    if (!allowsLink(modules, section.href)) return [];
    if (!section.children?.length) return [section];
    const children = section.children.filter((leaf) =>
      allowsLink(modules, leaf.href) && (!leaf.perm || permitted(leaf.perm))
      && (!leaf.anyPerms?.length || leaf.anyPerms.some(permitted)));
    return children.length ? [{ ...section, children }] : [];
  });
}
