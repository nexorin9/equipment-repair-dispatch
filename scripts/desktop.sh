#!/usr/bin/env bash
# 桌面常驻入口：主窗口 + 系统托盘 + 定时作业。
# 传 --demo 时灌入演示数据；传 --screenshot-dir <目录> 时采集真实运行截图后退出。
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
JAR="${PROJECT_DIR}/target/equipment-repair-dispatch.jar"
if [ ! -f "${JAR}" ]; then
  echo "[缺产物] 找不到 ${JAR}" >&2
  echo "        请先构建：cd ${PROJECT_DIR} && mvn -q -DskipTests package" >&2
  exit 4
fi
if [ -n "${JAVA_HOME:-}" ] && [ -x "${JAVA_HOME}/bin/java" ]; then
  JAVA_BIN="${JAVA_HOME}/bin/java"
else
  JAVA_BIN="java"
fi
exec "${JAVA_BIN}" -Dfile.encoding=UTF-8 -Derd.home="${PROJECT_DIR}" \
  -cp "${JAR}" org.chaosforge.repair.ui.DesktopApp "$@"
