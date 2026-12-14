#!/bin/bash
# 用 basaball258 專屬登入跑 wrangler（這台電腦預設登入的是 entreetw，不要混用）
export XDG_CONFIG_HOME="$(cygpath -w ~/.xiaotongzhi/cf)"
export WRANGLER_HIDE_BANNER=true
cd "$(dirname "$0")" && npx wrangler "$@"
