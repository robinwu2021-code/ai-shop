"""Check backend delivery manifests against published contracts and Java handlers."""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def norm(p: str) -> str:
    return re.sub(r"\{[^}]*\}|\$\{[^}]*\}|:[A-Za-z_]\w*", "*", p.split("?")[0]).rstrip("/")


def backend(source_root=ROOT / "backend") -> set[tuple[str, str]]:
    out = set()
    for f in source_root.rglob("*.java"):
        if "/test/" in str(f) or "/target/" in str(f):
            continue
        src = f.read_text(encoding="utf-8", errors="ignore")
        if "Mapping(" not in src:
            continue
        cls = re.search(r'@RequestMapping\(\s*"([^"]+)"\s*\)', src)
        base = cls.group(1) if cls else ""
        for method, path in re.findall(
                r'@(Get|Post|Put|Delete|Patch)Mapping\(\s*(?:value\s*=\s*)?"([^"]*)"', src):
            full = path if (base and path.startswith(base)) or not base else base.rstrip("/") + path
            out.add((method.upper(), norm(full)))
        # 不带路径的 `@PostMapping` / `@GetMapping()`：路径就是类上的 @RequestMapping（2026-10-26 支付接入层的
        # 商家端控制器这么写）。此前只认带字符串的写法，这类端点一律被报成「后端没有」
        if base:
            for method in re.findall(r'@(Get|Post|Put|Delete|Patch)Mapping(?:\(\s*\))?(?=\s)', src):
                out.add((method.upper(), norm(base)))
    return out


# Manifest identifiers are part of the API contract.
APPS = {"b-app": "/biz", "c-app": "/mp"}


def validate_deferred(data, published, handlers, missing):
    """Keep explicitly staged backend delivery distinct from historical UI debt."""
    if data.get("version") != 1 or data.get("stage") != "JAVA_BACKEND_UI_DEFERRED" or not data.get("reason", "").strip():
        raise ValueError("Invalid backend/UI delivery stage or missing reason")
    result = set()
    for entry in data.get("entries", []):
        app, method, path = entry.get("app"), entry.get("method"), entry.get("path")
        if app not in APPS or not isinstance(path, str) or not path.startswith(APPS[app] + "/"):
            raise ValueError(f"Invalid staged app/path: {entry}")
        endpoint = (method, norm(path))
        key = f"{app} {method} {endpoint[1]}"
        if key in result or endpoint not in published or endpoint not in handlers:
            raise ValueError(f"Duplicate staged endpoint or missing published contract/handler: {key}")
        if key not in missing:
            raise ValueError(f"Staged endpoint is already connected or removed; remove its staging entry: {key}")
        result.add(key)
    return result


DEFAULT_CONTRACT = "docs/api/entitlement-backend.openapi.json"


def published_paths(contract_path):
    """(METHOD, path) published by one OpenAPI contract inside docs/api/."""
    if not isinstance(contract_path, str) or not contract_path.startswith("docs/api/") \
            or ".." in Path(contract_path).parts or not (ROOT / contract_path).is_file():
        raise ValueError(f"Staged delivery contract must be an existing docs/api/ OpenAPI file: {contract_path}")
    spec = json.loads((ROOT / contract_path).read_text(encoding="utf-8"))
    return {(method.upper(), norm(path)) for path, methods in spec["paths"].items()
            for method in methods if method in {"get", "post", "put", "patch", "delete"}}


def read_deferred_delivery(manifest, contract, missing):
    """One manifest: its frontend plan, and the contract its entries must exist in (`contract` in the file wins)."""
    file = ROOT / manifest
    if not file.exists():
        return set()
    data = json.loads(file.read_text(encoding="utf-8"))
    plan = data.get("plan", "")
    if not plan.startswith("docs/technical/") or ".." in Path(plan).parts or not (ROOT / plan).is_file():
        raise ValueError(f"Staged delivery must point to its existing frontend task plan: {file.name}")
    published = published_paths(data.get("contract", contract))
    return validate_deferred(data, published, set(backend()), missing)


def delivery_manifests():
    """(manifest, default contract): the original, per-domain `backend-ui-delivery-<domain>.json`, pricing and food."""
    domains = sorted(f"docs/api/{p.name}" for p in (ROOT / "docs/api").glob("backend-ui-delivery-*.json"))
    return ([("docs/api/backend-ui-delivery.json", DEFAULT_CONTRACT)]
            + [(file, DEFAULT_CONTRACT) for file in domains]
            + [("docs/api/pricing-config-biz-ui-delivery.json", "docs/api/pricing-config.openapi.json"),
               ("docs/api/food-business-support-ui-delivery.json", "docs/api/food-business-support.openapi.json")])


def deferred_delivery(missing):
    result = set()
    for manifest, contract in delivery_manifests():
        staged = read_deferred_delivery(manifest, contract, missing)
        if staged & result:
            raise ValueError(f"Endpoint staged in more than one manifest: {sorted(staged & result)}")
        result |= staged
    return result
