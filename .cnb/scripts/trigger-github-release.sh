#!/bin/sh
# 从 CNB 触发 GitHub Actions 的 release.yml（workflow_dispatch）。
#
# 与 CNB 自己的 nightly-release 是两条独立的发版路径：
#   - nightly-release：在 CNB 构建 APK，创建 CNB Release
#   - 本脚本：只调用 GitHub REST API，由 GitHub Actions 构建、签名、创建 GitHub Release
#
# 前置条件：
#   1. 密钥仓库 sukerxi/secrets 的 github.yml 里的 GH_TOKEN 必须能调用 Actions 接口：
#      classic PAT 需 repo scope；fine-grained PAT 需 Actions: Read and write。
#   2. GitHub 镜像仓库默认分支为 main，且 main 上存在 release.yml（由 sync-github 同步）。
#   3. GitHub 仓库已配置 release.yml 用到的 KEYSTORE 等 secrets，否则签名会失败。
#   4. API 的 ref 固定为 main（workflow 定义所在分支）；按钮填的 GH_RELEASE_REF 只作为
#      workflow 的 inputs.ref，决定 GitHub Actions checkout 哪一份代码（默认 main）。
set -eu

# 精简镜像不保证带 curl，缺失时按需安装（与 prune-releases 一致）。
if ! command -v curl >/dev/null 2>&1; then
	apt-get update -qq >/dev/null 2>&1 || true
	apt-get install -y -qq curl >/dev/null 2>&1 || true
fi

if [ -z "${GH_TOKEN:-}" ]; then
	echo "错误：未读取到 GH_TOKEN，请检查密钥仓库 sukerxi/secrets 的 github.yml 是否已授权" >&2
	exit 1
fi
# 只打印 token 类型，绝不打印值；403 时据此判断该补哪种权限。
case "$GH_TOKEN" in
github_pat_*) echo "GH_TOKEN 类型: fine-grained PAT（需 Actions: Read and write）" ;;
ghp_*) echo "GH_TOKEN 类型: classic PAT（需 repo scope）" ;;
*) echo "GH_TOKEN 类型: 其他（常见于旧版 40 位 classic PAT，需 repo scope）" ;;
esac

GH_REPO="${GH_RELEASE_REPO:-sukerxi/jellyfin-android-with-mpv}"
WORKFLOW="release.yml"
API_REF="main"
INPUT_REF="${GH_RELEASE_REF:-main}"
case "$INPUT_REF" in
*[!A-Za-z0-9._/-]*)
	echo "错误：发版分支 / Tag 含非法字符（只允许字母、数字、. _ / -）：$INPUT_REF" >&2
	exit 1
	;;
esac
BODY="$(mktemp)"
payload="$(printf '{"ref":"%s","inputs":{"ref":"%s"},"return_run_details":true}' "$API_REF" "$INPUT_REF")"

echo "触发 GitHub Actions：${GH_REPO} / ${WORKFLOW} (workflow ref=${API_REF}, inputs.ref=${INPUT_REF})"
code="$(curl -sS -o "$BODY" -w '%{http_code}' -X POST \
	-H "Accept: application/vnd.github+json" \
	-H "Authorization: Bearer ${GH_TOKEN}" \
	-H "X-GitHub-Api-Version: 2022-11-28" \
	-H "Content-Type: application/json" \
	-d "$payload" \
	"https://api.github.com/repos/${GH_REPO}/actions/workflows/${WORKFLOW}/dispatches")" || code="000"
case "$code" in
200 | 204) ;;
*)
	echo "GitHub API 返回 HTTP ${code}：" >&2
	sed -n '1,40p' "$BODY" >&2
	case "$code" in
	401 | 403)
		echo "提示：token 无效或权限不足。fine-grained PAT 需 Actions: Read and write，classic PAT 需 repo scope" >&2
		echo "提示：403 Resource not accessible by personal access token 通常是密钥仓库 github.yml 里的 PAT 缺 Actions 权限" >&2
		;;
	404) echo "提示：token 无权限，或 GitHub main 上找不到 ${WORKFLOW}（检查 sync-github 是否已同步）" >&2 ;;
	422) echo "提示：参数无效，检查 ref 是否存在、workflow 是否支持 workflow_dispatch" >&2 ;;
	esac
	rm -f "$BODY"
	exit 1
	;;
esac

# return_run_details=true 时响应含 html_url；接口返回 204 空响应时回退到 Actions 列表页。
run_url="$(grep -o '"html_url"[[:space:]]*:[[:space:]]*"[^"]*"' "$BODY" | head -n 1 | cut -d'"' -f4 || true)"
if [ -n "$run_url" ]; then
	echo "已触发 GitHub Actions：${run_url}"
else
	echo "已触发 GitHub Actions：https://github.com/${GH_REPO}/actions/workflows/${WORKFLOW}"
fi
rm -f "$BODY"
