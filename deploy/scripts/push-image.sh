#!/usr/bin/env bash
# 带重试的 docker push（跨境推阿里云 ACR 时单层偶发断连，重试等价于断点续传）
# 用法：bash deploy/scripts/push-image.sh <image> <tag1> [tag2 ...]
set -euo pipefail

image="$1"
shift

for tag in "$@"; do
  attempt=1
  while [ "$attempt" -le 5 ]; do
    echo "推送 ${image}:${tag}（第 ${attempt} 次）"
    if docker push "${image}:${tag}"; then
      break
    fi
    if [ "$attempt" -eq 5 ]; then
      echo "::error::推送 ${image}:${tag} 连续 5 次失败"
      exit 1
    fi
    echo "::warning::推送 ${image}:${tag} 失败，20 秒后重试"
    attempt=$((attempt + 1))
    sleep 20
  done
done
