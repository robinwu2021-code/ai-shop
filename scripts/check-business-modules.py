#!/usr/bin/env python3
"""从干净源码构建，独立核对 Maven 约束、测试报告、Boot 包和 MySQL 迁移。"""
import argparse
import io
import os
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
FOOD, BEAUTY, CHANNEL = "food-embedded", "beauty-embedded", "commerce-embedded"
RETAIL_BRIDGE, FOOD_BRIDGE = "retail-commerce-embedded", "food-commerce-embedded"
ALL = (FOOD, BEAUTY, CHANNEL, RETAIL_BRIDGE, FOOD_BRIDGE)
CASES = [
    (), ALL, (FOOD,), (BEAUTY,), (CHANNEL, RETAIL_BRIDGE), (FOOD, BEAUTY),
    (FOOD, CHANNEL, FOOD_BRIDGE), (CHANNEL,), ("food-standalone", "beauty-standalone"),
    ("food-standalone", CHANNEL, FOOD_BRIDGE, RETAIL_BRIDGE),
]
INVALID = {
    ("food-embeddedd",): "The requested profile doesn't exist: food-embeddedd",
    (RETAIL_BRIDGE,): "retail-commerce-embedded 需要 commerce-embedded",
    (FOOD_BRIDGE, FOOD): "food-commerce-embedded 需要 commerce-embedded",
    (FOOD_BRIDGE, CHANNEL): "food-commerce-embedded 需要 food-embedded 或 food-standalone",
    (FOOD, "food-standalone"): "food-standalone-no-local-writer",
    (BEAUTY, "beauty-standalone"): "beauty-standalone-no-local-writer",
}
TESTS = ["BusinessModuleBoundaryTest", "StoreFeatureMatrixTest", "IntegrationRegistryTest", "FoodHostConfigurationParsingTest",
         "FoodEmbeddedWiringTest", "BeautyEmbeddedWiringTest", "CommerceMapperScanIsolationTest"]
STORE_TEST = "ModuleDataSourceRegistrarTest"
MIGRATIONS = {FOOD: "db/industry/food/", BEAUTY: "db/industry/beauty/", CHANNEL: "db/commerce-integration/"}
MODULE_CLASS = re.compile(r"ai/neargo/shop/(food|beauty|commerce|retail/commerce)/")
COORDINATE = re.compile(r"META-INF/maven/(ai\.neargo\.(?:shop|commerce))/([^/]+)/pom.properties")


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def check_coordinates(found, profiles):
    # 采购与销售渠道都有 commerce-api/core，以 Maven 坐标区分，不能按文件名猜测。
    expected = {("ai.neargo.commerce", "commerce-" + suffix)
                for suffix in ("api", "core", "persistence", "spring-boot-starter")}
    if {FOOD, "food-standalone", CHANNEL}.intersection(profiles):
        expected.add(("ai.neargo.shop", "shop-internal-scope"))
    for profile in profiles:
        module, mode = profile.rsplit("-", 1)
        if profile in (RETAIL_BRIDGE, FOOD_BRIDGE):
            expected.add(("ai.neargo.shop", module))
            continue
        parts = ["api", "web"]
        if mode == "embedded":
            parts.append("core")
        if profile in (CHANNEL, "beauty-standalone"):
            parts.append("channel")
        expected.update(("ai.neargo.shop", module + "-" + part) for part in parts)
    require(sorted(found) == sorted(expected), f"构件不符，期望 {sorted(expected)}，实际 {sorted(found)}")


def check_host(jar):
    for entry in jar.namelist():
        path = entry.removeprefix("BOOT-INF/classes/")
        require(not MODULE_CLASS.match(path) and not path.startswith(tuple(MIGRATIONS.values())),
                f"宿主直接包含业务模块内容 {entry}")


def read_profiles(metadata):
    flags = {"sales-channel": CHANNEL, "food-commerce": FOOD_BRIDGE, "retail-commerce": RETAIL_BRIDGE}
    entries = [line.removeprefix("build.modules.").partition("=") for line in metadata.splitlines()
               if line.startswith("build.modules.")]
    fields = {key: value for key, _, value in entries}
    require(len(entries) == len(fields) and fields.keys() == {"food", "beauty", *flags},
            "业务模块清单缺失、重复或存在未知字段")
    profiles = []
    for name in ("food", "beauty"):
        mode = fields[name]
        require(mode in ("embedded", "standalone", "retail"), f"无效形态 {name}={mode}")
        if mode != "retail":
            profiles.append(f"{name}-{mode}")
    for name, profile in flags.items():
        require(fields[name] in ("true", "false"), f"无效标记 {name}")
        if fields[name] == "true":
            profiles.append(profile)
    if FOOD_BRIDGE in profiles or RETAIL_BRIDGE in profiles:
        require(CHANNEL in profiles, "桥接缺少销售渠道")
    require(FOOD_BRIDGE not in profiles or fields["food"] != "retail", "桥接缺少餐饮入口")
    return tuple(profiles)


def check_package(jar_path, profiles, work, *, extract=False):
    found, sql = [], {}
    with ZipFile(jar_path) as boot:
        check_host(boot)
        manifest = read_profiles(boot.read("META-INF/build-info.properties").decode())
        if profiles is not None:
            require(sorted(manifest) == sorted(profiles), f"包内清单 {manifest} 与请求 {profiles} 不一致")
        profiles = manifest
        for name in boot.namelist():
            if not name.startswith("BOOT-INF/lib/") or not name.endswith(".jar"):
                continue
            with ZipFile(io.BytesIO(boot.read(name))) as lib:
                previous = len(found)
                for entry in lib.namelist():
                    match = COORDINATE.fullmatch(entry)
                    if match and match[2].startswith(("commerce-", "food-", "beauty-", "retail-commerce",
                                                      "shop-internal-scope")):
                        found.append(match.groups())
                    if entry.startswith(tuple(MIGRATIONS.values())) and entry.endswith(".sql"):
                        require(entry not in sql, f"迁移重复 {entry}")
                        sql[entry] = lib.read(entry)
                if len(found) == previous:
                    check_host(lib)
        check_coordinates(found, profiles)
        expected = {}
        for profile, folder in MIGRATIONS.items():
            if profile in profiles:
                files = list((work / "backend-modules").glob(f"*/*/src/main/resources/{folder}*.sql"))
                require(files, f"未找到 {folder} 迁移")
                expected.update({folder + f.name: f.read_bytes() for f in files})
        require(sql == expected, "包中迁移与源码的文件清单或原文不一致")
        print("成品核对通过", ",".join(profiles) or "零售", flush=True)
        if extract:
            boot.extractall(work / "release", [n for n in boot.namelist()
                                               if n.startswith(("BOOT-INF/lib/", "BOOT-INF/classes/"))])


def clear_reports(directory):
    if directory.exists():
        shutil.rmtree(directory)


def check_reports(directory, tests, profiles):
    allowed = set()
    if "food-standalone" not in profiles:
        allowed.add("standaloneIngressHasNoFoodCoreJar")
    if "beauty-standalone" not in profiles:
        allowed.update(["standaloneIngressHasNoBeautyCoreJar",
                        "standaloneAutoConfigurationProvidesBothRemoteServicesWithoutCore"])
    if CHANNEL not in profiles:
        allowed.add("globalScanAloneDoesNotRegisterPackagedMappers")
    for test in tests:
        reports = list(directory.glob(f"TEST-*.{test}.xml"))
        require(len(reports) == 1, f"{test} 缺少本轮唯一报告")
        suite = ET.parse(reports[0]).getroot()
        cases = suite.findall("testcase")
        skipped = [c.attrib["name"] for c in cases if c.find("skipped") is not None]
        require(suite.get("failures") == suite.get("errors") == "0"
                and int(suite.attrib["tests"]) == len(cases) > len(skipped)
                and set(skipped) <= allowed, f"{test} 测试失败、缺失或意外跳过 {skipped}")


def maven(work, args, profiles, failure=None):
    print("验证拒绝" if failure else "构建", ",".join(profiles) or "零售（无业务模块源码）", flush=True)
    command = ["mvn", "-B", "-ntp", "-T2", "-f", "backend/pom.xml", "-am", "-pl", "shop-app", *args]
    if profiles:
        command.append("-P" + ",".join(profiles))
    result = subprocess.run(command, cwd=work, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    errors = [line for line in result.stdout.splitlines() if "[ERROR]" in line]
    if failure:
        if result.returncode and any(failure in line for line in errors):
            if "no-local-writer" not in failure or any("<--- banned" in line for line in errors):
                return
    elif result.returncode == 0:
        return
    print("\n".join(result.stdout.splitlines()[-110:]), file=sys.stderr)
    raise RuntimeError(f"Maven 结果与预期不符 {failure or '应构建成功'}")


def build(work, options, profiles):
    target = work / "backend/shop-app/target"
    reports = target / "surefire-reports"
    store = work / "backend/shop-store-mybatis/target/surefire-reports"
    for path in (reports, store):
        clear_reports(path)
    for old in target.glob("*.jar*"):
        old.unlink()
    tests = TESTS + (["CommonTableAccessTest", "PlatformTableAccessTest"] if profiles == ALL else [])
    if "food-standalone" in profiles:
        tests.append("ReportStandaloneWorkerWiringTest")
    maven(work, options + ["package", "-Dmaven.compiler.useIncrementalCompilation=false",
                           "-Dsurefire.failIfNoSpecifiedTests=false", "-Dtest=" + ",".join(tests + [STORE_TEST])],
          (*profiles, "module-verify") if profiles == ALL else profiles)
    check_reports(reports, tests, profiles)
    check_reports(store, [STORE_TEST], profiles)
    jars = list(target.glob("shop-app-*.jar"))
    require(len(jars) == 1, "缺少本轮唯一的 shop-app 可执行包")
    check_package(jars[0], profiles, work, extract=profiles == ALL)
    # 保存同一次构建的三份实际成品，避免重新打包后验证的已不是原来的版本。
    if profiles in ((), (FOOD,), ALL):
        shutil.copyfile(jars[0], work / (",".join(profiles) or "retail"))


def check_lifecycle(work):
    link = work / "shop-app.jar"
    for step, profiles in [("零售", ()), ("增加餐饮", (FOOD,)), ("升级全量", ALL),
                           ("移除可选业务", ()), ("回滚全量", ALL)]:
        target = work / (",".join(profiles) or "retail")
        staged = work / "next.jar"
        staged.symlink_to(target.name)
        staged.replace(link)
        print(step, end=" ", flush=True)
        check_package(link, profiles, work)



def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true", help="Maven 使用本地仓库")
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--package", action="store_true", help="按 BUILD_PROFILES 构建并核对 shop-app")
    action.add_argument("--jar", type=Path, help="核对已有成品与当前源码")
    parser.add_argument("--source", type=Path, default=ROOT, help="用于打包或核对迁移的源码根目录")
    parser.add_argument("--sha", help="写入构建信息的完整提交号")
    args = parser.parse_args()
    options = ["-o"] if args.offline else []
    if args.package or args.jar:
        source = args.source.resolve()
        raw = os.environ.get("BUILD_PROFILES", "")
        profiles = tuple(raw.split(",")) if raw else ()
        known = {*ALL, "food-standalone", "beauty-standalone"}
        if not set(profiles) <= known or len(set(profiles)) != len(profiles):
            parser.error("BUILD_PROFILES 包含未知、空白或重复的业务模块")
        if args.package:
            sha = args.sha or subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=source, text=True).strip()
            maven(source, options + ["clean", "package", "-DskipTests", "-Dgit.sha=" + sha], profiles)
            jars = list((source / "backend/shop-app/target").glob("shop-app-*.jar"))
            require(len(jars) == 1, "缺少唯一的 shop-app 包")
            check_package(jars[0], profiles, source)
        else:
            check_package(args.jar, profiles if "BUILD_PROFILES" in os.environ else None, source)
        return
    for test in ("test_business_modules.py", "test_module_release.py"):
        subprocess.run([sys.executable, ROOT / "scripts/tests" / test], check=True)
    with tempfile.TemporaryDirectory(prefix="shop-matrix-") as tmp:
        work = Path(tmp)
        ignore = shutil.ignore_patterns("target", ".git", ".idea", "node_modules")
        shutil.copytree(ROOT / "backend", work / "backend", ignore=ignore)
        build(work, options, ())
        shutil.copytree(ROOT / "backend-modules", work / "backend-modules", ignore=ignore)
        for profiles, reason in INVALID.items():
            maven(work, options + ["validate"], profiles, reason)
        for profiles in CASES[1:]:
            build(work, options, profiles)
        check_lifecycle(work)
        subprocess.run([sys.executable, ROOT / "scripts/lib/module_mysql.py", work / "release/BOOT-INF"], check=True)
    print(f"业务模块矩阵通过，{len(CASES)} 组构建、{len(INVALID)} 组非法组合、MySQL 9 空库与升级")


if __name__ == "__main__":
    main()
