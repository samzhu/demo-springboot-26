#!/bin/sh
set -eu

default_model='TwinkleAI/gemma-3-4B-T1-it'

usage() {
  printf '%s\n' '執行 ./scripts/pull-ollama-model.sh [模型名稱]' \
    "依序採用命令列參數、SPRING_AI_OLLAMA_CHAT_MODEL 或預設模型 ${default_model}。" \
    '下載完成後會停止本腳本啟動的 Ollama。' \
    '已執行中的 Ollama 會保持執行。' \
    "./gradlew --no-daemon bootRun --args='--spring.profiles.active=dev,local'"
}

if [ "$#" -gt 1 ]; then
  printf '%s\n' '一次最多提供一個模型名稱。' >&2
  usage >&2
  exit 2
fi

if [ "$#" -eq 1 ] && [ "$1" = '--help' ]; then
  usage
  exit 0
fi

if [ "$#" -eq 1 ]; then
  model=$1
else
  model=${SPRING_AI_OLLAMA_CHAT_MODEL:-$default_model}
fi

case "$model" in
  -*|'')
    printf '%s\n' '模型名稱不可為空，也不能以連字號開頭。' >&2
    exit 2
    ;;
esac

cd "$(dirname "$0")/.."
running=$(docker compose ps --status running -q ollama)
if [ -z "$running" ]; then
  cleanup() {
    result=$?
    trap - 0
    printf '%s\n' '停止本腳本啟動的 Ollama。'
    docker compose stop ollama || {
      printf '%s\n' '停止 Ollama 失敗。' >&2
      exit 1
    }
    exit "$result"
  }
  trap cleanup 0
  trap 'exit 129' HUP
  trap 'exit 130' INT
  trap 'exit 143' TERM
  printf '%s\n' '啟動 Ollama。'
  docker compose up -d --no-deps ollama
fi

attempt=0
until docker compose exec -T ollama ollama list >/dev/null 2>&1; do
  attempt=$((attempt + 1))
  if [ "$attempt" -ge 30 ]; then
    printf '%s\n' '嘗試 30 次後，Ollama 仍未就緒。' >&2
    exit 1
  fi
  sleep 1
done

if docker compose exec -T ollama ollama show "$model" >/dev/null 2>&1; then
  printf '模型 %s 已存在，略過下載。\n' "$model"
else
  printf '正在下載模型 %s。\n' "$model"
  docker compose exec -T ollama ollama pull "$model"
fi
