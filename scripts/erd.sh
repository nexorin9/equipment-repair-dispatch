#!/usr/bin/env bash
# 医疗设备报修调度系统 · 唯一命令行入口
#
#   bash scripts/erd.sh basis                 # 真实语料 → 规范义务索引（out/basis-index.json|csv）
#   bash scripts/erd.sh intake                # 报修原话 → 故障卡 + 优先级 + 依据（out/fault-card-*.json）
#   bash scripts/erd.sh intake --input <目录> # 指定报修输入目录或文件
#   bash scripts/erd.sh doctor                # 自检
#
# 路径约定：脚本按自身位置解析项目根，命令可以在任意目录执行。
# 凭据（资产台账 / 模型 / 企业微信）一律从环境变量读，见 .env.example。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
JAR="${PROJECT_DIR}/target/equipment-repair-dispatch.jar"

# JDK 17 优先用 JAVA_HOME；本机 Homebrew JDK 路径作为兜底（只在本机存在时生效）
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/java" ]; then
  for candidate in /opt/homebrew/opt/openjdk@17 /usr/libexec/java_home; do
    if [ -x "${candidate}/bin/java" ]; then
      JAVA_HOME="$(cd "${candidate}" && pwd)"
      break
    fi
  done
fi
if [ -n "${JAVA_HOME:-}" ] && [ -x "${JAVA_HOME}/bin/java" ]; then
  JAVA_BIN="${JAVA_HOME}/bin/java"
else
  JAVA_BIN="java"
fi

if [ ! -f "${JAR}" ]; then
  echo "[缺产物] 找不到 ${JAR}" >&2
  echo "        请先构建：cd ${PROJECT_DIR} && mvn -q -DskipTests package" >&2
  exit 4
fi

exec "${JAVA_BIN}" -Dfile.encoding=UTF-8 -Derd.home="${PROJECT_DIR}" -jar "${JAR}" "$@"
