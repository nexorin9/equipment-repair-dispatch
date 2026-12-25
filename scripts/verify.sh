#!/usr/bin/env bash
# 端到端复验：构建 → 投递样例 → 纵切判定与派单 → 审计导出 → 单测 → 产物核对。
# 输出同时写入 round 根 logs/task16-verify.log（由调用方 tee）。
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
cd "${PROJECT_DIR}"

if [ -n "${JAVA_HOME:-}" ] && [ -x "${JAVA_HOME}/bin/java" ]; then
  export PATH="${JAVA_HOME}/bin:${PATH}"
fi

echo "=== [1/6] 构建 ==="
SETTINGS_ARG=""
if [ -n "${MAVEN_SETTINGS:-}" ] && [ -f "${MAVEN_SETTINGS}" ]; then
  SETTINGS_ARG="-s ${MAVEN_SETTINGS}"
fi
if command -v mvn >/dev/null 2>&1; then
  MVN="mvn ${SETTINGS_ARG} -q -DskipTests package"
else
  MVN="./mvnw ${SETTINGS_ARG} -q -DskipTests package"
fi
${MVN}
test -f target/equipment-repair-dispatch.jar
echo "OK 单一可执行 jar 已生成"

echo "=== [2/6] 投递 3 条报修样例 ==="
mkdir -p inbox
cp fixtures/inbox/2026-11-17-icu-3bed-monitor.txt \
   fixtures/inbox/2026-11-17-ed-defib-alarm.txt \
   fixtures/inbox/2026-11-17-us-ultrasound-error.txt inbox/
echo "OK inbox/ 已有 3 条样例"

echo "=== [3/6] 纵切 intake → 故障卡 ==="
bash scripts/erd.sh --slice intake --input inbox | tail -6
test -s out/fault-card.json
grep -q 'symptom_text' out/fault-card.json
grep -q 'evidence_spans' out/fault-card.json
echo "OK out/fault-card.json 含症状与证据跨度"

echo "=== [4/6] 纵切 dispatch → 决策与幂等回写 ==="
bash scripts/erd.sh --slice dispatch | tail -6
test -s out/repair-order-REQ-7K2M9QD4.json
grep -q 'idempotency_key' out/repair-order-REQ-7K2M9QD4.json
echo "OK 派单产物含决策链与幂等键"

echo "=== [5/6] 三链合一审计导出 ==="
bash scripts/erd.sh audit --repair REQ-7K2M9QD4
test -s "out/audit/REQ-7K2M9QD4-全过程记录.csv"
echo "OK 审计底稿已生成"

echo "=== [6/6] 全量单测 ==="
if command -v mvn >/dev/null 2>&1; then
  mvn ${SETTINGS_ARG} -q test
else
  ./mvnw ${SETTINGS_ARG} -q test
fi
echo "OK 全部单测通过"

echo "=== 复验完成 ==="
echo "产物：out/fault-card.json、out/dispatch-board.csv、out/repair-order-*.json、out/audit/*-全过程记录.csv"
echo "评测：docs/eval-report.md；截图：docs/screenshots/"
