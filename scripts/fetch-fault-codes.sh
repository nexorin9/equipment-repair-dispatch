#!/usr/bin/env bash
# 公开器械问题码字典下载 + 完整性校验 + 断网降级
#   首选：FDA MAUDE Device Problem Codes 官方 zip（deviceproblemcodes2025.zip）
#   降级：仓内 dictionaries/fault-codes.snapshot.csv，并显式标注「离线快照，本次未联网更新」
# 可重跑：内容未变化时幂等退出；行数 < 300 或表头错误即失败，不静默使用。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
DICT_DIR="${PROJECT_DIR}/dictionaries"
TARGET="${DICT_DIR}/fault-codes.csv"
SNAPSHOT="${DICT_DIR}/fault-codes.snapshot.csv"
# Windows/Git Bash 下 mktemp 会返回带盘符的路径，先转成 POSIX 路径再交给 rm，避免清理失败。
TMP_DIR="$(cd "$(mktemp -d)" && pwd -P)"
trap 'rm -rf "${TMP_DIR}"' EXIT

URL="${FDA_PROBLEM_CODES_URL:-https://www.accessdata.fda.gov/MAUDE/ftparea/deviceproblemcodes2025.zip}"
MIN_ROWS=300
HEADER='code,term,category'
COMPONENT_SOURCE="${DICT_DIR}/component-terms.csv"
COMPONENTS_TARGET="${DICT_DIR}/components.csv"
COMPONENT_HEADER='component_code,name,category'
MIN_COMPONENT_ROWS=10

write_official() {
  local zip="$1"
  local raw="${TMP_DIR}/official.txt"
  unzip -p "$zip" > "$raw" 2>/dev/null || return 1
  local candidate="${TMP_DIR}/official.csv"
  {
    echo "# 来源：FDA MAUDE Device Problem Codes（${URL}）"
    echo "# 获取日期：$(date +%F)；子集规模下限：${MIN_ROWS}"
    echo "$HEADER"
    awk -F'|' 'NF>=2 { code=$1; term=$2; gsub(/^[ \t]+|[ \t]+$/, "", code); gsub(/^[ \t]+|[ \t]+$/, "", term);
      if (code != "" && term != "") printf "FDPC-%s,%s,device_problem\n", code, term }' "$raw"
  } > "$candidate"
  local rows
  rows="$(grep -vc '^#' "$candidate" || true)"
  rows=$((rows - 1))
  if [ "$rows" -lt "$MIN_ROWS" ]; then
    echo "[错误] 官方下载行数 $rows < ${MIN_ROWS}，判定为不完整，未覆盖本地字典" >&2
    return 1
  fi
  cp "$candidate" "$TARGET"
  echo "官方字典已更新：${TARGET}（数据行 ${rows}）"
}

downloaded=0
for attempt in 1 2 3; do
  if curl -fsSL --max-time 30 -o "${TMP_DIR}/codes.zip" "$URL"; then
    downloaded=1
    break
  fi
  echo "[重试 ${attempt}/3] 官方字典下载失败，使用离线快照兜底" >&2
done

if [ "$downloaded" = "1" ] && write_official "${TMP_DIR}/codes.zip"; then
  :
else
  if [ ! -f "$SNAPSHOT" ]; then
    echo "[错误] 官方字典不可达且仓内快照缺失：${SNAPSHOT}" >&2
    exit 1
  fi
  local_rows="$(grep -vc '^#' "$SNAPSHOT" || true)"
  local_rows=$((local_rows - 1))
  if [ "$local_rows" -lt "$MIN_ROWS" ]; then
    echo "[错误] 快照不完整：${local_rows} 行 < ${MIN_ROWS} 行" >&2
    exit 1
  fi
  if [ -f "$TARGET" ] && cmp -s "$SNAPSHOT" "$TARGET"; then
    echo "离线快照，本次未联网更新；本地字典已是最新快照（数据行 ${local_rows}）"
  else
    cp "$SNAPSHOT" "$TARGET"
    echo "离线快照，本次未联网更新；已写入 ${TARGET}（数据行 ${local_rows}）"
  fi
fi

if ! grep -q "^${HEADER}$" "$TARGET"; then
  echo "[错误] 字典表头不符：期望 ${HEADER}" >&2
  exit 1
fi
final_rows="$(grep -vc '^#' "$TARGET" || true)"
final_rows=$((final_rows - 1))
echo "校验通过：${TARGET}（数据行 ${final_rows}，下限 ${MIN_ROWS}）"

# 部件候选词表：从仓内 component-terms.csv 派生固定三列结构，带来源标注与行数下限校验。
if [ ! -f "$COMPONENT_SOURCE" ]; then
  echo "[错误] 部件词表源文件缺失：${COMPONENT_SOURCE}" >&2
  exit 1
fi
{
  echo "# 来源：dictionaries/component-terms.csv（本轮自建部件词表；替换计划见 dictionaries/README.md）"
  echo "# 子集规模下限：${MIN_COMPONENT_ROWS}"
  echo "$COMPONENT_HEADER"
  awk -F, '!/^#/ && NF>=3 { printf "%s,%s,%s\n", $1, $2, $3 }' "$COMPONENT_SOURCE"
} > "${TMP_DIR}/components.csv"
component_rows="$(grep -vc '^#' "${TMP_DIR}/components.csv" || true)"
component_rows=$((component_rows - 1))
if [ "$component_rows" -lt "$MIN_COMPONENT_ROWS" ]; then
  echo "[错误] 部件词表行数 ${component_rows} < ${MIN_COMPONENT_ROWS}，未覆盖本地文件" >&2
  exit 1
fi
if ! grep -q "^${COMPONENT_HEADER}$" "${TMP_DIR}/components.csv"; then
  echo "[错误] 部件词表表头不符：期望 ${COMPONENT_HEADER}" >&2
  exit 1
fi
if ! cmp -s "${TMP_DIR}/components.csv" "$COMPONENTS_TARGET"; then
  cp "${TMP_DIR}/components.csv" "$COMPONENTS_TARGET"
  echo "部件词表已更新：${COMPONENTS_TARGET}（数据行 ${component_rows}）"
else
  echo "部件词表已是最新：${COMPONENTS_TARGET}（数据行 ${component_rows}）"
fi
echo "校验通过：${COMPONENTS_TARGET}（数据行 ${component_rows}，下限 ${MIN_COMPONENT_ROWS}）"
