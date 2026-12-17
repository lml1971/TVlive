#!/usr/bin/env bash
# 茂哥影视（MaogeTV）本地构建脚本
#
# 用法：
#   ./build.sh                 # 构建签名 Release APK
#   ./build.sh debug           # 构建 Debug APK
#   ./build.sh release --clean # 先 clean 再构建 Release
#   ./build.sh --patch 126     # 指定版本号 2.0.126（默认 125）
#   ./build.sh --no-install    # 不自动下载 JDK / Android SDK，仅使用本机已有环境
#
# 缓存位置（JDK / Android SDK / Gradle / 依赖）：
#   1. MAOGE_BUILD_DIR 指定的目录
#   2. Windows D 盘：D:\maogetv-build（Git Bash 为 /d，WSL 为 /mnt/d）
#   3. 未检测到 D 盘时放进项目内的 .build-cache，随项目持久化，Trae 下次可直接复用
#
# 环境变量：
#   MAOGE_BUILD_DIR   工具链缓存目录，默认按上面的顺序自动选择
#   MAOGE_GRADLE_HOME Gradle 依赖缓存目录，默认 <缓存目录>/gradle-user-home
#   ANDROID_HOME / ANDROID_SDK_ROOT  已有的 Android SDK 目录
#   JAVA_HOME         已有的 JDK 17 目录
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) HOST_OS="windows" ;;
    Darwin) HOST_OS="mac" ;;
    *) HOST_OS="linux" ;;
esac
if [ "$HOST_OS" = "windows" ]; then SDK_OS="win"; else SDK_OS="$HOST_OS"; fi

# Git Bash / MSYS 下把路径转成 Java 能识别的 Windows 原生路径
to_shell_path() {
    if command -v cygpath >/dev/null 2>&1; then
        cygpath -u "$1" 2>/dev/null || printf '%s\n' "$1"
    else
        printf '%s\n' "$1"
    fi
}

to_native_path() {
    if command -v cygpath >/dev/null 2>&1; then
        cygpath -w "$1" 2>/dev/null || printf '%s\n' "$1"
    else
        printf '%s\n' "$1"
    fi
}

# 选择缓存目录：优先 D 盘，其次项目内持久化目录
detect_build_dir() {
    if [ -n "${MAOGE_BUILD_DIR:-}" ]; then
        to_shell_path "$MAOGE_BUILD_DIR"
        return
    fi
    local d=""
    if [ -d "/mnt/d" ]; then
        d="/mnt/d/maogetv-build"          # WSL
    elif [ -d "/d" ]; then
        d="/d/maogetv-build"              # Git Bash / MSYS
    elif command -v cygpath >/dev/null 2>&1; then
        d="$(cygpath -u 'D:\maogetv-build' 2>/dev/null || true)"
    fi
    if [ -n "$d" ] && mkdir -p "$d" 2>/dev/null && [ -w "$d" ]; then
        printf '%s\n' "$d"
        return
    fi
    if [ -w "$ROOT" ]; then
        printf '%s\n' "$ROOT/.build-cache"
        return
    fi
    printf '%s\n' "$HOME/.cache/maogetv-build"
}

BUILD_DIR="$(detect_build_dir)"
GRADLE_USER_DIR="$(to_shell_path "${MAOGE_GRADLE_HOME:-$BUILD_DIR/gradle-user-home}")"
export GRADLE_USER_HOME="$(to_native_path "$GRADLE_USER_DIR")"
mkdir -p "$BUILD_DIR" "$GRADLE_USER_DIR" 2>/dev/null || true
JDK_DIR="$BUILD_DIR/jdk17"
SDK_DIR=""
TASK="assembleRelease"
VARIANT="release"
INSTALL=1
CLEAN=0
PATCH="${RELEASE_PATCH:-}"

CMD_TOOLS_URL="https://dl.google.com/android/repository/commandlinetools-${SDK_OS}-11076708_latest.zip"
JDK_API="https://api.adoptium.net/v3/binary/latest/17/ga/${HOST_OS}"

info() { printf '\033[36m[build]\033[0m %s\n' "$*"; }
warn() { printf '\033[33m[build]\033[0m %s\n' "$*" >&2; }
die() { printf '\033[31m[build]\033[0m %s\n' "$*" >&2; exit 1; }

info "缓存目录：$BUILD_DIR"

usage() {
    sed -n '2,20p' "$0" | sed 's/^# \{0,1\}//'
    exit 0
}

while [ $# -gt 0 ]; do
    case "$1" in
        release|debug)
            VARIANT="$1"
            [ "$VARIANT" = "debug" ] && TASK="assembleDebug" || TASK="assembleRelease"
            ;;
        --clean) CLEAN=1 ;;
        --no-install) INSTALL=0 ;;
        --patch)
            shift
            [ $# -gt 0 ] || die "--patch 需要一个版本号"
            PATCH="$1"
            ;;
        -h|--help) usage ;;
        *) die "未知参数：$1（--help 查看用法）" ;;
    esac
    shift
done

[ -x "$ROOT/gradlew" ] || die "找不到 gradlew，请在项目根目录运行本脚本"

# ---------- JDK 17 ----------
java_major() {
    "$1" -version 2>&1 | sed -n 's/.*version "\([0-9][0-9]*\)\..*/\1/p' | head -1
}

find_jdk17() {
    local candidate
    for candidate in \
        "${JAVA_HOME:+$JAVA_HOME/bin/java}" \
        "$BUILD_DIR/jdk17/bin/java" \
        "$(command -v java 2>/dev/null || true)" \
        /usr/lib/jvm/java-17-openjdk*/bin/java \
        /usr/lib/jvm/temurin-17*/bin/java; do
        candidate="$(to_shell_path "$candidate")"
        [ -n "$candidate" ] && [ -x "$candidate" ] || continue
        if [ "$(java_major "$candidate")" = "17" ]; then
            # 解析 mise / sdkman 等 shim，拿到真正的 JDK 目录
            local real
            real="$(readlink -f "$candidate" 2>/dev/null || printf '%s' "$candidate")"
            dirname "$(dirname "$real")"
            return 0
        fi
    done
    return 1
}

install_jdk17() {
    command -v curl >/dev/null 2>&1 || die "缺少 curl，无法自动下载 JDK 17"
    local arch jdk_arch url archive
    case "$(uname -m)" in
        x86_64|amd64) jdk_arch="x64" ;;
        aarch64|arm64) jdk_arch="aarch64" ;;
        *) die "不支持的 CPU 架构：$(uname -m)" ;;
    esac
    url="$JDK_API/$jdk_arch/jdk/hotspot/normal/eclipse"
    if [ "$HOST_OS" = "windows" ]; then
        archive="$BUILD_DIR/jdk17.zip"
    else
        archive="$BUILD_DIR/jdk17.tar.gz"
    fi
    info "下载 JDK 17（$HOST_OS / $jdk_arch）…"
    mkdir -p "$BUILD_DIR"
    curl -fL --retry 3 --connect-timeout 20 -o "$archive" "$url"
    rm -rf "$JDK_DIR"
    mkdir -p "$JDK_DIR"
    if [ "$HOST_OS" = "windows" ]; then
        command -v unzip >/dev/null 2>&1 || die "缺少 unzip，无法解压 JDK 17"
        local tmp="$BUILD_DIR/jdk-unzip"
        rm -rf "$tmp"
        mkdir -p "$tmp"
        unzip -q "$archive" -d "$tmp"
        mv "$tmp/"*/* "$JDK_DIR" 2>/dev/null || true
        rm -rf "$tmp"
    else
        command -v tar >/dev/null 2>&1 || die "缺少 tar，无法解压 JDK 17"
        tar -xzf "$archive" -C "$JDK_DIR" --strip-components=1
    fi
    rm -f "$archive"
    [ -x "$JDK_DIR/bin/java" ] || die "JDK 17 解压失败"
}

if JAVA_HOME="$(find_jdk17)"; then
    info "使用 JDK 17：$JAVA_HOME"
elif [ "$INSTALL" = "1" ]; then
    install_jdk17
    JAVA_HOME="$JDK_DIR"
    info "JDK 17 已安装：$JAVA_HOME"
else
    die "未找到 JDK 17，请安装后重试，或去掉 --no-install 自动下载"
fi
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

# ---------- Python 3.11（Chaquopy） ----------
find_python311() {
    local candidate
    for candidate in \
        /root/.pyenv/versions/3.11.17/bin/python3.11 \
        "$(command -v python3.11 2>/dev/null || true)" \
        "$HOME"/.pyenv/versions/3.11.*/bin/python3.11; do
        [ -n "$candidate" ] && [ -x "$candidate" ] || continue
        printf '%s\n' "$candidate"
        return 0
    done
    return 1
}

if PY311="$(find_python311)"; then
    mkdir -p "$BUILD_DIR/pybin"
    ln -sf "$PY311" "$BUILD_DIR/pybin/python3"
    export PATH="$BUILD_DIR/pybin:$PATH"
    info "使用 Python 3.11：$PY311"
else
    warn "未找到 Python 3.11。Chaquopy 构建通常需要 3.8–3.12；若构建失败请先安装 python3.11"
fi

# ---------- Android SDK ----------
sdk_ready() {
    local s="$1"
    [ -n "$s" ] && [ -d "$s/platforms/android-34" ] \
        && [ -d "$s/build-tools/34.0.0" ] \
        && { [ -x "$s/platform-tools/adb" ] || [ -f "$s/platform-tools/adb.exe" ]; }
}

local_prop_sdk=""
if [ -f "$ROOT/local.properties" ]; then
    local_prop_sdk="$(sed -n 's/^sdk\.dir=//p' "$ROOT/local.properties" | tail -1)"
    [ -n "$local_prop_sdk" ] && local_prop_sdk="$(to_shell_path "$local_prop_sdk")"
fi

for candidate in \
    "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}" "$local_prop_sdk" \
    "$HOME/Android/Sdk" /opt/android-sdk /usr/local/android-sdk /root/Android/Sdk \
    "$BUILD_DIR/android-sdk"; do
    [ -n "$candidate" ] || continue
    candidate="$(to_shell_path "$candidate")"
    if sdk_ready "$candidate"; then
        SDK_DIR="$candidate"
        break
    fi
done

install_sdk() {
    command -v unzip >/dev/null 2>&1 || die "缺少 unzip，无法安装 Android SDK"
    local sdk="$1"
    mkdir -p "$sdk"
    info "下载 Android command-line tools…"
    curl -fL --retry 3 --connect-timeout 20 -o "$BUILD_DIR/cmdline-tools.zip" "$CMD_TOOLS_URL"
    rm -rf "$sdk/cmdline-tools.tmp"
    mkdir -p "$sdk/cmdline-tools.tmp"
    unzip -q "$BUILD_DIR/cmdline-tools.zip" -d "$sdk/cmdline-tools.tmp"
    rm -rf "$sdk/cmdline-tools/latest"
    mkdir -p "$sdk/cmdline-tools/latest"
    if [ -d "$sdk/cmdline-tools.tmp/cmdline-tools" ]; then
        mv "$sdk/cmdline-tools.tmp/cmdline-tools/"* "$sdk/cmdline-tools/latest/"
    else
        mv "$sdk/cmdline-tools.tmp/"* "$sdk/cmdline-tools/latest/"
    fi
    rm -rf "$sdk/cmdline-tools.tmp" "$BUILD_DIR/cmdline-tools.zip"
    local sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
    if [ "$HOST_OS" = "windows" ] && [ -f "$sdkmanager.bat" ]; then
        sdkmanager="$sdkmanager.bat"
    fi
    [ -x "$sdkmanager" ] || [ -f "$sdkmanager" ] || die "sdkmanager 不存在：$sdkmanager"
    info "接受 Android SDK 许可并安装 platform 34 / build-tools 34.0.0…"
    yes | "$sdkmanager" --sdk_root="$(to_native_path "$sdk")" --licenses >/dev/null 2>&1 || true
    "$sdkmanager" --sdk_root="$(to_native_path "$sdk")" \
        "platform-tools" "platforms;android-34" "build-tools;34.0.0"
}

if [ -n "$SDK_DIR" ] && ! sdk_ready "$SDK_DIR"; then
    SDK_DIR=""
fi

if [ -z "$SDK_DIR" ]; then
    if [ "$INSTALL" != "1" ]; then
        die "未找到完整的 Android SDK（需要 platform 34 + build-tools 34.0.0），请设置 ANDROID_HOME"
    fi
    # 已有 SDK 目录但缺组件时复用该目录，否则安装到缓存目录
    sdk_root_shell="$(to_shell_path "${ANDROID_SDK_ROOT:-}")"
    sdk_home_shell="$(to_shell_path "${ANDROID_HOME:-}")"
    if [ -n "$local_prop_sdk" ] && [ -d "$local_prop_sdk" ]; then
        SDK_DIR="$local_prop_sdk"
    elif [ -n "$sdk_root_shell" ] && [ -d "$sdk_root_shell" ]; then
        SDK_DIR="$sdk_root_shell"
    elif [ -n "$sdk_home_shell" ] && [ -d "$sdk_home_shell" ]; then
        SDK_DIR="$sdk_home_shell"
    else
        SDK_DIR="$BUILD_DIR/android-sdk"
    fi
    info "Android SDK 不完整，准备安装到：$SDK_DIR"
    install_sdk "$SDK_DIR"
    sdk_ready "$SDK_DIR" || die "Android SDK 安装失败：$SDK_DIR"
fi

SDK_DIR_NATIVE="$(to_native_path "$SDK_DIR")"
info "使用 Android SDK：$SDK_DIR"
export ANDROID_HOME="$SDK_DIR_NATIVE"
export ANDROID_SDK_ROOT="$SDK_DIR_NATIVE"
export PATH="$SDK_DIR/platform-tools:$SDK_DIR/cmdline-tools/latest/bin:$PATH"

# Gradle 通过 local.properties 找 SDK；路径不写入版本库
printf 'sdk.dir=%s\n' "$SDK_DIR_NATIVE" > "$ROOT/local.properties"

# ---------- Gradle ----------
GRADLE_VERSION="$(sed -n 's/.*gradle-\([0-9][0-9.]*\)-bin\.zip.*/\1/p' \
    "$ROOT/gradle/wrapper/gradle-wrapper.properties" 2>/dev/null | head -1)"
[ -n "$GRADLE_VERSION" ] || GRADLE_VERSION="8.9"
GRADLE_HOME_DIR="$BUILD_DIR/gradle-$GRADLE_VERSION"
GRADLE_CMD="$GRADLE_HOME_DIR/bin/gradle"

if [ ! -x "$GRADLE_CMD" ] && [ "$INSTALL" = "1" ]; then
    command -v unzip >/dev/null 2>&1 || die "缺少 unzip，无法安装 Gradle"
    info "下载 Gradle $GRADLE_VERSION…"
    mkdir -p "$BUILD_DIR"
    curl -fL --retry 3 --connect-timeout 20 -o "$BUILD_DIR/gradle.zip" \
        "https://downloads.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip"
    rm -rf "$GRADLE_HOME_DIR" "$BUILD_DIR/gradle-unzip"
    mkdir -p "$BUILD_DIR/gradle-unzip"
    unzip -q "$BUILD_DIR/gradle.zip" -d "$BUILD_DIR/gradle-unzip"
    mv "$BUILD_DIR/gradle-unzip/gradle-$GRADLE_VERSION" "$GRADLE_HOME_DIR"
    rm -rf "$BUILD_DIR/gradle-unzip" "$BUILD_DIR/gradle.zip"
    chmod +x "$GRADLE_CMD"
fi
if [ ! -x "$GRADLE_CMD" ]; then
    if command -v gradle >/dev/null 2>&1; then
        GRADLE_CMD="$(command -v gradle)"
    elif [ -x "$ROOT/gradlew" ]; then
        GRADLE_CMD="$ROOT/gradlew"
    else
        die "未找到 Gradle，请安装后重试，或去掉 --no-install 自动下载"
    fi
fi
info "使用 Gradle：$GRADLE_CMD"

# Java 不读取 http_proxy 环境变量；有代理时显式传给 Gradle，避免下载依赖超时
PROXY_ARGS=()
proxy_url="${HTTPS_PROXY:-${https_proxy:-${HTTP_PROXY:-${http_proxy:-}}}}"
if [ -n "$proxy_url" ]; then
    proxy_hp="${proxy_url#*://}"
    proxy_hp="${proxy_hp%%/*}"
    proxy_host="${proxy_hp%%:*}"
    if [ "$proxy_hp" = "$proxy_host" ]; then
        proxy_port=8080
    else
        proxy_port="${proxy_hp##*:}"
    fi
    proxy_host="${proxy_host##*@}"
    PROXY_ARGS=("-Dhttp.proxyHost=$proxy_host" "-Dhttp.proxyPort=$proxy_port"
        "-Dhttps.proxyHost=$proxy_host" "-Dhttps.proxyPort=$proxy_port"
        "-Dhttp.nonProxyHosts=localhost|127.0.0.1")
    export GRADLE_OPTS="${GRADLE_OPTS:-} ${PROXY_ARGS[*]}"
    info "通过代理 $proxy_host:$proxy_port 下载依赖"
fi

run_gradle() {
    if [ ${#PROXY_ARGS[@]} -gt 0 ]; then
        "$GRADLE_CMD" --no-daemon "${PROXY_ARGS[@]}" "$@"
    else
        "$GRADLE_CMD" --no-daemon "$@"
    fi
}

# ---------- 构建 ----------
cd "$ROOT"

if [ -n "$PATCH" ]; then
    export RELEASE_PATCH="$PATCH"
    info "版本号：2.0.$PATCH"
fi

if [ "$CLEAN" = "1" ]; then
    info "清理旧构建产物…"
    run_gradle clean
fi

info "开始构建：$TASK"
run_gradle "$TASK"

# ---------- 收集产物 ----------
if [ "$VARIANT" = "debug" ]; then
    APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
else
    APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
fi
[ -f "$APK" ] || die "构建结束但找不到 APK：$APK"

AAPT2="$SDK_DIR/build-tools/34.0.0/aapt2"
[ -f "$AAPT2.exe" ] && AAPT2="$AAPT2.exe"
VERSION=""
if [ -x "$AAPT2" ]; then
    VERSION="$("$AAPT2" dump badging "$APK" 2>/dev/null \
        | sed -n "s/^package:.*versionName='\([^']*\)'.*/\1/p" | head -1)"
fi
[ -n "$VERSION" ] || VERSION="unknown"

DIST="$ROOT/dist"
mkdir -p "$DIST"
if [ "$VARIANT" = "debug" ]; then
    OUT="$DIST/MaogeTV-v${VERSION}-debug.apk"
else
    OUT="$DIST/MaogeTV-v${VERSION}.apk"
fi
cp -f "$APK" "$OUT"
( cd "$DIST" && sha256sum "$(basename "$OUT")" > SHA256.txt )

info "构建完成"
info "APK：$OUT"
info "SHA256：$(cut -d' ' -f1 < "$DIST/SHA256.txt")"
