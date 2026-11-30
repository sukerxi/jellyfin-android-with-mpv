#!/bin/sh
# 准备 Android SDK（供 pr-build / nightly-release / release 三条流水线共用）。
#
# 设计前提：eclipse-temurin 镜像经过裁剪，不保证带 curl / wget / unzip，但它一定带
# JDK。因此这里所有外部动作都做了「不依赖系统包」的兜底，避免 apt 不可用时整条
# 流水线直接死掉（2026-11-30 的失败就是这么来的：apt 源被解析到 198.18.x 后
# 80 端口超时，`apt-get install unzip` 报 Unable to locate package，set -e 立刻中断）。
#
# 这个文件由 .cnb.yml 用 `bash` 显式调用，不依赖执行位。
set -eu

chmod +x ./gradlew

# 兜底下载：curl -> wget -> JDK 自带 HttpClient。最后一层用单文件源码模式直接跑
# （JDK 11+ 的 java Foo.java），TLS 走 JDK 内置 cacerts，不依赖系统 ca-certificates。
download_with_java() {
	rm -f "$2"
	cat >/tmp/Download.java <<'JAVA'
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

public class Download {
    public static void main(String[] args) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.ALWAYS)
                .build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(args[0])).build();
        HttpResponse<Path> response = client.send(
                request, HttpResponse.BodyHandlers.ofFile(Path.of(args[1])));
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }
    }
}
JAVA
	java /tmp/Download.java "$1" "$2"
}

download() {
	if command -v curl >/dev/null 2>&1 && curl -fsSL --retry 3 -o "$2" "$1"; then
		return 0
	fi
	if command -v wget >/dev/null 2>&1 && wget -q --tries=3 -O "$2" "$1"; then
		return 0
	fi
	if command -v java >/dev/null 2>&1 && download_with_java "$1" "$2"; then
		return 0
	fi
	echo "下载失败：curl / wget / java 均不可用或请求出错（$1）" >&2
	return 1
}

# 解压同样不依赖 unzip：unzip -> JDK 的 jar -> python3。
unzip_to() {
	if command -v unzip >/dev/null 2>&1; then
		unzip -q "$1" -d "$2"
	elif command -v jar >/dev/null 2>&1; then
		(cd "$2" && jar xf "$1")
	elif command -v python3 >/dev/null 2>&1; then
		python3 -m zipfile -e "$1" "$2"
	else
		echo "没有可用的解压工具（unzip / jar / python3）" >&2
		return 1
	fi
	# jar 与 python 的 zipfile 都不还原 Unix 权限位，sdkmanager 等脚本要补执行位。
	chmod +x "$2"/cmdline-tools/bin/* 2>/dev/null || true
}

# Android 17（API 37）起平台包采用小版本号（platforms;android-37.0），旧版
# cmdline-tools（11076708）无法识别，需使用 13114758 或更新版本。
# 用版本标记文件做守卫：数据卷里缓存的旧版 cmdline-tools 会被强制重装一次。
CMDLINE_TOOLS_BUILD=13114758
if [ ! -f "$ANDROID_SDK_ROOT/cmdline-tools/.ready-$CMDLINE_TOOLS_BUILD" ]; then
	install -d "$ANDROID_SDK_ROOT/cmdline-tools"
	rm -rf "$ANDROID_SDK_ROOT/cmdline-tools/latest"
	download \
		"https://dl.google.com/android/repository/commandlinetools-linux-${CMDLINE_TOOLS_BUILD}_latest.zip" \
		/tmp/cmdline-tools.zip
	unzip_to /tmp/cmdline-tools.zip "$ANDROID_SDK_ROOT/cmdline-tools"
	test -x "$ANDROID_SDK_ROOT/cmdline-tools/cmdline-tools/bin/sdkmanager"
	mv "$ANDROID_SDK_ROOT/cmdline-tools/cmdline-tools" \
		"$ANDROID_SDK_ROOT/cmdline-tools/latest"
	rm -f /tmp/cmdline-tools.zip
	touch "$ANDROID_SDK_ROOT/cmdline-tools/.ready-$CMDLINE_TOOLS_BUILD"
fi

export PATH="$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$PATH"
yes | sdkmanager --licenses >/dev/null
sdkmanager --install \
	"platform-tools" \
	"platforms;android-37.0" \
	"build-tools;37.0.0"
echo "sdk.dir=$ANDROID_SDK_ROOT" >local.properties
sdkmanager --version
