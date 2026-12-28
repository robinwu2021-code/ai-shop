#!/usr/bin/env bash
# 用当前源码验证美业模块和两种宿主装配。*IT 另走一次性 MySQL 验证。
# 共享构件由 -am 一起构建，无需 install 或复制本机 Maven 仓库。
set -euo pipefail

WT="${1:?用法：check-beauty-module.sh <干净副本根目录> [条数输出文件]}"
COUNT_OUT="${2:-}"
BEAUTY="$WT/backend-modules/shop-industry-beauty"
KNOWN="$BEAUTY/known-failures.txt"   # 判据取自被验的提交，不取谁的工作区
MIN_TESTS=150

if [ ! -f "$BEAUTY/pom.xml" ]; then
  echo "✗ $BEAUTY/pom.xml 不存在 —— 副本不对？"
  exit 1
fi
if [ ! -f "$KNOWN" ]; then
  echo "✗ 找不到 $KNOWN —— 没有基线就没法判断「有没有变长」，不能放行"
  exit 1
fi

SCRATCH="$(mktemp -d "${TMPDIR:-/tmp}/head-beauty.XXXXXX")"
# 日志写在 SCRATCH 外：通过时一起删，失败时保留并打印路径
LOG="$(mktemp "${TMPDIR:-/tmp}/head-beauty-test.XXXXXX")"
cleanup() { rm -rf "$SCRATCH"; }
trap cleanup EXIT

START=$(date +%s)
MVN=(mvn -o -B -f "$WT/backend/pom.xml" -am test -Dsurefire.failIfNoSpecifiedTests=false)

echo "→ 美业模块与宿主装配"
set +e
{
  # Surefire 输出的失败用例与下方基线比对，依赖或编译失败仍需直接拦截。
  "${MVN[@]}" -Pbeauty-verify -pl :beauty-web,:beauty-server \
      -Dtest='ai/neargo/shop/beauty/**/*Test' -Dmaven.test.failure.ignore=true
  echo "BEAUTY_RC=$?"
  for profile in beauty-embedded beauty-standalone; do
    "${MVN[@]}" -pl shop-app -P"$profile" -Dtest=BeautyEmbeddedWiringTest,IntegrationRegistryTest
    echo "WIRING_RC_$profile=$?"
  done
} > "$LOG" 2>&1
set -e
echo "  用时 $(( $(date +%s) - START )) 秒"

for marker in BEAUTY_RC WIRING_RC_beauty-embedded WIRING_RC_beauty-standalone; do
  rc="$(grep -E "^$marker=" "$LOG" | tail -1 | cut -d= -f2)"
  if [ "${rc:-1}" != "0" ]; then
    echo ""
    echo "✗ 美业闸门的「$marker」没有成功（退出码 ${rc:-无}）。日志：$LOG"
    tail -40 "$LOG"
    exit 1
  fi
done

TOTAL="$(grep -oE '^\[(INFO|ERROR|WARNING)\] Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$' "$LOG" \
  | sed -E 's/.*Tests run: ([0-9]+),.*/\1/' | awk 'NF{s+=$1} END{print s+0}')"
NOW="$SCRATCH/now.txt"; BASE="$SCRATCH/known.txt"
# 美业用 test.failure.ignore 时失败清单行以 [WARNING]/[ERROR] 开头都有可能，两种都收
{ grep -E '^\[(ERROR|WARNING)\]   [A-Za-z0-9_]+\.[a-zA-Z0-9_]+' "$LOG" || true; } \
  | sed -E 's/^\[(ERROR|WARNING)\]   ([A-Za-z0-9_]+)\.([a-zA-Z0-9_]+).*/\2.\3/' | sort -u > "$NOW"
{ grep -vE '^#|^$' "$KNOWN" || true; } \
  | sed -E 's/.*\.([A-Za-z0-9_]+)\.([a-zA-Z0-9_]+)$/\1.\2/' | sort -u > "$BASE"
NEW="$(comm -23 "$NOW" "$BASE")"
FIXED="$(comm -13 "$NOW" "$BASE")"

echo "  美业 $TOTAL 跑 / $(wc -l < "$NOW" | tr -d ' ') 红（基线 $(wc -l < "$BASE" | tr -d ' ') 条）"
if [ -n "$COUNT_OUT" ]; then printf '%s\n' "$TOTAL" > "$COUNT_OUT"; fi

if [ "$TOTAL" -lt "$MIN_TESTS" ]; then
  echo ""
  echo "✗ 美业测试没有正常跑起来（识别到 $TOTAL 条，下限 $MIN_TESTS）。日志：$LOG"
  tail -30 "$LOG"
  exit 1
fi
if [ -n "$FIXED" ]; then
  echo ""
  echo "🎉 这几条已经修好了，请从 backend-modules/shop-industry-beauty/known-failures.txt 里删掉对应行："
  echo "$FIXED" | sed 's/^/    /'
fi
if [ -n "$NEW" ]; then
  echo ""
  echo "✗ 美业新增了测试失败，这些不在 known-failures.txt 里："
  echo "$NEW" | sed 's/^/    /'
  echo "  完整日志：$LOG"
  exit 1
fi
echo "✓ 美业模块与宿主美业装配（embedded / standalone）没有新增失败"
rm -f "$LOG"
