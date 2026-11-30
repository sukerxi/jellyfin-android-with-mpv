#!/bin/sh
# 统一的 Gradle 构建入口：注入签名环境 + 失败退避重试。
#
# 用法：bash .cnb/scripts/gradle-build.sh <gradle 任务...>
#   pr      : assembleLibreDebug
#   nightly : assembleLibreRelease versionTxt
#   release : assemble bundleRelease versionTxt
#
# 为什么要重试：共享出口下 Maven Central / 插件源会返回 429 Too Many Requests。
# Gradle 把它当瞬时错误，但默认只试 3 次，退避窗口太短；gradle.properties 已把
# 尝试次数提到 8 次，这里再留一层整体兜底，让限流窗口过去。
# 失败过一次之后，已下载的依赖会命中 Gradle 缓存，第二次通常很快。
set -eu

# 签名配置只在密钥仓库导入了 KEYSTORE 时存在。用 export 让 gradlew 子进程可见。
if [ -f keystore.jks ]; then
	export KEYSTORE_FILE="$PWD/keystore.jks"
	export KEYSTORE_PASSWORD="${KEYSTORE_PASSWORD:-}"
	export SIGNING_KEY_ALIAS="${KEY_ALIAS:-}"
	export SIGNING_KEY_PASSWORD="${KEY_PASSWORD:-}"
	echo "检测到 keystore.jks，使用签名配置"
fi

run_gradle() {
	./gradlew --no-daemon --console=plain "$@" --stacktrace
}

if ! run_gradle "$@"; then
	echo "构建失败：等待 60s 后整体重试一次（应对依赖源限流等瞬时故障）..." >&2
	sleep 60
	run_gradle "$@"
fi
