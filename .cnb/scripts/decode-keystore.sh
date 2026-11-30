#!/bin/sh
# 把密钥仓库导入的 $KEYSTORE（base64）解码成 gradle-build.sh 期待的 keystore.jks。
# 调用方已用 `if: test -n "$KEYSTORE"` 保证变量存在。
set -eu

echo "$KEYSTORE" | base64 -d >keystore.jks
test -s keystore.jks
echo "已解码 keystore.jks ($(stat -c%s keystore.jks) bytes)"
