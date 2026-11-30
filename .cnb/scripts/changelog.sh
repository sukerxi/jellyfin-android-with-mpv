#!/bin/sh
# 生成 Release 更新内容（与 GitHub release.yml 的 generateReleaseNotes 等价）：
# 取上一个 Tag 到 HEAD 的提交记录，写成标准多行 Markdown 文件 RELEASE_NOTES.md，
# 后续「创建 CNB Release」用 descriptionFromFile 读取该文件。
set -eu

# 构建镜像 eclipse-temurin 基于 Ubuntu，默认不含 git；缺 git 则安装并放行可疑属主。
if ! command -v git >/dev/null 2>&1; then
	apt-get update -qq >/dev/null 2>&1 || true
	apt-get install -y -qq git >/dev/null 2>&1 || true
fi
git config --global --add safe.directory '*' >/dev/null 2>&1 || true

# 补全历史。CNB 检出可能是浅克隆，失败不阻断流水线（仅丢失提交区间）。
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

# 头部与 GitHub release.yml 的 body 对齐；nightly 流水线导出了 NIGHTLY_TAG。
{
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
	echo "**更新内容（提交记录）**"
	echo
	echo "${RANGE_HEADER}"
	echo
	printf '%s\n' "$COMMITS"
} >RELEASE_NOTES.md

echo "上一个 Tag: ${PREV_TAG:-无（回退最近提交）}"
echo "===== RELEASE_NOTES.md ====="
cat RELEASE_NOTES.md
