"""Compare the Android permission constants with the merchant permission registry."""
import argparse
import re
from pathlib import Path

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--pocket", type=Path, default=root.parent / "pocket")
parser.add_argument("--table", type=Path, help="输出当前 Pocket 功能与服务端权限码对照 TSV")
parser.add_argument("--generate", action="store_true", help="从 BizPerms 生成 PermCodes.kt")
args = parser.parse_args()
common = args.pocket / "android/core/common/src/main/kotlin/ai/neargo/pos/core/common"
java = (root / "backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizPerms.java").read_text()
server = dict(re.findall(r'public static final String (\w+)\s*=\s*"([^"]+)"', java))
pairs = [line.split() for line in Path(__file__).with_name("pocket-permissions.tsv").read_text().splitlines()]
client = {key: server[name] for key, name in pairs}
if len(client) != len(pairs) or len(set(client.values())) != len(client):
    parser.error("权限名或权限码重复")
target = common / "PermCodes.kt"
generated = """package ai.neargo.pos.core.common

// Generated from ai-shop BizPerms.java by scripts/check-pocket-permissions.py --generate.
object PermCodes {
""" + "".join(f'    const val {k} = "{v}"\n' for k, v in client.items()) + "}\n"
# 接口依赖不向岗位模板增加功能或授权。
generated += "\nobject ApiPermCodes {\n" + "".join(
    f'    const val {key} = "{server[key]}"\n' for key in ("PAY_ORDER_VIEW", "CAMPAIGN")
) + "}\n"
if args.generate:
    target.write_text(generated)
elif target.read_text() != generated:
    parser.error("PermCodes.kt 与服务端不一致，运行 --generate")
hidden = re.search(r'NO_APP_ENTRY\s*=\s*Set\.of\((.*?)\);', java, re.S)
if not (server and client and hidden):
    parser.error("无法解析权限目录，请检查路径及定义格式")
codes = set(client.values())
blocked = {server[k] for k in re.findall(r'\b\w+\b', hidden[1]) if k in server}
missing = codes.difference(server.values())
if missing or codes & blocked:
    parser.error(f"服务端未定义 {sorted(missing)}，仍标记为无入口 {sorted(codes & blocked)}")
print(f"Pocket {len(codes)} 个权限码均有服务端定义，未被 NO_APP_ENTRY 隐藏")

source = (common / "Permissions.kt").read_text()
entries = re.findall(
    r'^    [A-Z]\w*\(\s*"([^"]+)",\s*"([^"]+)",\s*"([^"]+)",'
    r'.*?listOf\((PermCodes\.\w+(?:,\s*PermCodes\.\w+)*)\),\s*(true|false)',
    source, re.M | re.S,
)
rows = []
used = set()
for key, group, title, names, auth in entries:
    points = [client[n] for n in re.findall(r"PermCodes\.(\w+)", names)]
    used.update(points)
    rows.append((group, key, title, " | ".join(points), "仅终端退款，须在线核销" if key == "refund" else "否"))
# 打印代理与补打画面直接看这几个码，岗位模板里没有对应的功能项
page_only = {client[n] for n in ("PRINT_READ", "PRINT_RESOLVE", "PRINT_SUBMIT")}
if used != codes - page_only:
    parser.error(f"未在功能表找到 {sorted(codes - page_only - used)}")
print(f"共 {len(rows)} 个功能项")
if args.table:
    header = ("分组", "Pocket 功能键", "显示项", "服务端权限码（任一）", "当前 Pocket 缺权申请范围")
    args.table.write_text("".join("\t".join(row) + "\n" for row in [header, *rows]))

# 演示与测试也跟随同一份 n_base 种子。正式登录始终读取 /biz/context。
sql = (root / "deploy/ume/n-base-four-domains/18-role-p0.sql").read_text()
seed = sql.split("INSERT INTO p0_point VALUES")[1].split(";")[0]
roles = {}
for role, code in re.findall(r"\('([A-Z_]+)','([^']+)'\)", seed):
    if code not in server.values():
        parser.error(f"预置角色 {role} 使用未注册权限 {code}")
    roles.setdefault(role, []).append(code)
if len(roles) != 7:
    parser.error("员工岗位数发生变化，请核对预置岗位")
presets = """package ai.neargo.pos.core.common

// Generated from n_base by scripts/check-pocket-permissions.py --generate.
// 仅供演示和测试使用。正式授权取自 /biz/context。
object PresetRolePerms {
"""
for role, points in roles.items():
    presets += f'    val {role} = setOf(' + ", ".join(f'"{c}"' for c in points) + ')\n'
presets += '    val WAITER = ORDER_TAKER\n}\n'
fixture = common / "PresetRolePerms.kt"
if args.generate:
    fixture.write_text(presets)
elif fixture.read_text() != presets:
    parser.error("PresetRolePerms.kt 与 n_base 岗位不一致，运行 --generate")
