#!/bin/sh
# ---------------------------------------------------------------------------
# Maven Wrapper —— 医疗设备报修调度系统
#
# 优先使用本地已安装的 Maven 或已下载的 Maven 发行版；
# 两者都不存在时按 .mvn/wrapper/maven-wrapper.properties 的 distributionUrl
# 下载到 ~/.m2/wrapper/dists 后执行。
# 用法：./mvnw -o test（离线跑单测）｜./mvnw clean package（打包）
#
# 离线环境下：只要系统已装 Maven（或 MAVEN_HOME 已指��发行版），
# ./mvnw -o test 可直接跑通，不需要联网。
# ---------------------------------------------------------------------------
set -e

BASE_DIR=$(cd "$(dirname "$0")" && pwd)
WRAPPER_PROPS="$BASE_DIR/.mvn/wrapper/maven-wrapper.properties"

# ---- 1) 定位 JAVA_HOME（JDK 17+）----
if [ -z "$JAVA_HOME" ] || [ ! -x "$JAVA_HOME/bin/java" ]; then
  if command -v java >/dev/null 2>&1; then
    JAVACMD=$(command -v java)
  else
    for candidate in /usr/libexec/java_home /opt/homebrew/opt/openjdk/bin/java /usr/lib/jvm/*/bin/java; do
      if [ -x "$candidate" ]; then
        if [ -x "/usr/libexec/java_home" ] && [ "$candidate" = "/usr/libexec/java_home" ]; then
          JAVA_HOME=$(/usr/libexec/java_home -v 17 2>/dev/null || true)
          [ -n "$JAVA_HOME" ] && break
        else
          JAVA_HOME=$(dirname "$(dirname "$candidate")")
          break
        fi
      fi
    done
  fi
  if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    JAVACMD="$JAVA_HOME/bin/java"
  elif command -v java >/dev/null 2>&1; then
    JAVACMD=$(command -v java)
  else
    echo "[mvnw] 错误：未找到 Java 运行时，请安装 JDK 17 或设置 JAVA_HOME。" >&2
    exit 1
  fi
else
  JAVACMD="$JAVA_HOME/bin/java"
fi
export JAVACMD

# ---- 2) 读取 distributionUrl（供在线下载分支使用）----
distributionUrl=""
if [ -f "$WRAPPER_PROPS" ]; then
  distributionUrl=$(sed -n 's/^distributionUrl=//p' "$WRAPPER_PROPS" | tr -d '\r')
fi

# ---- 3) 优先使用已解压的 Maven 发行版 ----
if [ -n "$MAVEN_HOME" ] && [ -x "$MAVEN_HOME/bin/mvn" ]; then
  exec "$MAVEN_HOME/bin/mvn" "$@"
fi

MAVEN_USER_HOME="${MAVEN_USER_HOME:-$HOME/.m2}"
if [ -n "$distributionUrl" ]; then
  archive_name=$(basename "$distributionUrl")
  dist_dir="$MAVEN_USER_HOME/wrapper/dists/${archive_name%.*}"
  for d in "$dist_dir"/*/; do
    if [ -x "$d/bin/mvn" ]; then
      exec "$d/bin/mvn" "$@"
    fi
  done
fi

# ---- 4) 回退到系统已安装的 Maven ----
if command -v mvn >/dev/null 2>&1; then
  exec mvn "$@"
fi

# ---- 5) 仓库内自带 wrapper jar ----
WRAPPER_JAR="$BASE_DIR/.mvn/wrapper/maven-wrapper.jar"
if [ -f "$WRAPPER_JAR" ]; then
  exec "$JAVACMD" -Dmaven.multiModuleProjectDirectory="$BASE_DIR" \
    -classpath "$WRAPPER_JAR" org.apache.maven.wrapper.MavenWrapperMain "$@"
fi

# ---- 6) 最后尝试下载发行版（需联网）----
if [ -n "$distributionUrl" ]; then
  echo "[mvnw] 本机未找到 Maven，正在下载：$distributionUrl"
  dist_dir="$MAVEN_USER_HOME/wrapper/dists/${archive_name%.*}"
  mkdir -p "$dist_dir"
  archive_path="$dist_dir/$archive_name"
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL -o "$archive_path" "$distributionUrl"
  elif command -v wget >/dev/null 2>&1; then
    wget -q -O "$archive_path" "$distributionUrl"
  else
    echo "[mvnw] 错误：需要 curl 或 wget 才能下载 Maven 发行版。" >&2
    exit 1
  fi
  (cd "$dist_dir" && unzip -q -o "$archive_path" && rm -f "$archive_path")
  for d in "$dist_dir"/*/; do
    if [ -x "$d/bin/mvn" ]; then
      exec "$d/bin/mvn" "$@"
    fi
  done
fi

echo "[mvnw] 错误：无法定位 Maven。请安装 Maven 3.9+ 或设置 MAVEN_HOME。" >&2
exit 1
