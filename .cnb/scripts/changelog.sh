#!/bin/sh
# 生成 Release 更新内容（与 GitHub release.yml 的 generateReleaseNotes 等价）：
# 取上一个 Tag 到 HEAD 的提交记录，写成标准多行 Markdown 文件 RELEASE_NOTES.md，
# 后续「创建 CNB Release」用 descriptionFromFile 读取该文件。
#
# git 不在构建镜像里（eclipse-temurin 裁剪掉了），而 CNB runner 上 Ubuntu 官方源
# 自 2026-11-30 起不可达（archive.ubuntu.com 被解析到 198.18.x，80 端口超时），
# apt 会为每个源反复重试。因此这里两级处理：
#   1. 换腾讯云镜像源重试安装，并给 apt 设超时（默认重试实测拖掉 171 秒）；
#   2. 仍装不上就降级成「只有版本信息」的说明，绝不阻断发版 ——
#      发版产物（APK/AAB）本身不需要 git，没理由因为生成 changelog 失败就发不出去。
set -eu

write_header() {
	if [ -n "${NIGHTLY_TAG:-}" ]; then
		echo "## Jellyfin Android (Libre)"
		echo
		echo "- 版本号：\`${JELLYFIN_VERSION}\`"
		echo "- 构建编号：\`${CNB_BUILD_ID}\`"
		echo "- 提交：\`${CNB_COMMIT}\`"
	else
		echo "## Jellyfin Android with MPV ${CNB_BRANCH}"
	fi
	echo
}

install_git() {
	command -v git >/dev/null 2>&1 && return 0
	for f in /etc/apt/sources.list /etc/apt/sources.list.d/*.sources; do
		[ -f "$f" ] || continue
		sed -i \
			-e 's|http://archive.ubuntu.com/ubuntu|https://mirrors.cloud.tencent.com/ubuntu|g' \
			-e 's|http://security.ubuntu.com/ubuntu|https://mirrors.cloud.tencent.com/ubuntu|g' \
			-e 's|http://ports.ubuntu.com/ubuntu-ports|https://mirrors.cloud.tencent.com/ubuntu-ports|g' \
			"$f" || true
	done
	apt-get -o Acquire::Retries=1 -o Acquire::http::Timeout=10 update -qq || return 1
	apt-get -y -qq install git || return 1
	command -v git >/dev/null 2>&1
}

if ! install_git; then
	echo "警告：构建环境没有 git，更新内容降级为版本信息（不影响发版产物）" >&2
	{
		write_header
		echo "**更新内容**"
		echo
		echo "本次构建环境没有 git，未生成提交记录；请查看仓库提交历史。"
	} >RELEASE_NOTES.md
	cat RELEASE_NOTES.md
	exit 0
fi

git config --global --add safe.directory '*' >/dev/null 2>&1 || true

# 补全历史。CNB 检出可能是浅克隆，失败不阻断（仅丢失提交区间）。
# 切勿使用 '+refs/tags/*:refs/tags/*' refspec，它会让 git 把 tag 名误识别成 refs/tags/<name>。
git fetch --unshallow >/dev/null 2>&1 || git fetch --deepen=500 >/dev/null 2>&1 || true
for R in $(git remote 2>/dev/null); do
	if git fetch --tags --force --prune "$R" >/dev/null 2>&1; then break; fi
done

# 找「上一个 Tag」。不能用 git describe：CNB API 创建的带注释 Tag，其对象内部的
# tag 名带 refs/tags/ 前缀（对象里写的是 refs/tags/<name>），describe 会输出不可用的
# refs/tags/<tag>-n-g<hash>，导致 git log 区间恒为空、回退成最近提交，相邻 Release
# 的更新内容因此雷同。改为按 Tag 创建时间倒序枚举，取第一个「指向 HEAD 祖先提交」
# 且不指向 HEAD 自身的 Tag（用 peel 后的提交 SHA 判断，与 Tag 内部名字无关；
# 同时兼容 tag_push / 失败重试场景）。
#
# while 用重定向读临时文件，不用管道：管道会让 while 跑在子 shell 里，PREV_TAG 丢失。
HEAD_SHA="$(git rev-parse HEAD)"
TAGS_LIST="$(mktemp)"
git for-each-ref --sort=-creatordate \
	--format='%(refname:strip=2) %(objecttype)' refs/tags >"$TAGS_LIST"
PREV_TAG=""
while read -r name type; do
	case "$name" in
	*[!A-Za-z0-9._-]*) continue ;;
	esac
	if [ "$type" = "tag" ]; then
		obj="$(git rev-parse "refs/tags/$name^{commit}" 2>/dev/null || true)"
	else
		obj="$(git rev-parse "refs/tags/$name" 2>/dev/null || true)"
	fi
	[ -n "$obj" ] || continue
	[ "$obj" = "$HEAD_SHA" ] && continue
	if git merge-base --is-ancestor "$obj" HEAD 2>/dev/null; then
		PREV_TAG="$name"
		break
	fi
done <"$TAGS_LIST"
rm -f "$TAGS_LIST"

# 不使用 --no-merges：GitHub 同步会产生 merge commit，过滤后可能整段区间为空。
COMMITS=""
RANGE_HEADER=""
if [ -n "$PREV_TAG" ]; then
	COMMITS="$(git log "${PREV_TAG}..HEAD" -n 300 --pretty='- `%h` %s (%an)' 2>/dev/null || true)"
	RANGE_HEADER="自 ${PREV_TAG} 以来的提交："
fi
# 区间为空（历史不全、HEAD 即最新 Tag、或本次确无新增提交）时回退最近 20 条。
if [ -z "$COMMITS" ]; then
	COMMITS="$(git log -n 20 --pretty='- `%h` %s (%an)' 2>/dev/null || true)"
	RANGE_HEADER="最近提交："
fi
[ -n "$COMMITS" ] || COMMITS="（暂无提交记录）"

{
	write_header
	echo "**更新内容（提交记录）**"
	echo
	echo "${RANGE_HEADER}"
	echo
	printf '%s\n' "$COMMITS"
} >RELEASE_NOTES.md

echo "上一个 Tag: ${PREV_TAG:-无（回退最近提交）}"
echo "===== RELEASE_NOTES.md ====="
cat RELEASE_NOTES.md
