#!/usr/bin/env bash
# Sends the phrase list to a real AI model and reports what it got wrong.
# Usage: scripts/voice-eval.sh [--key] [models from voice-models.json, comma-separated] [only phrases matching this regex]
# With --key first, only the 25 key phrases. Answers are remembered in local/voice-eval, so run it
# again to continue. VOICE_EVAL_FRESH=1 asks everything again.
# "local" runs the app's model on this Mac with llama.cpp and stops it afterwards.
# The Groq key comes from GROQ_EVAL_KEY, or from the gitignored file local/keys/groq-eval.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ "${1:-}" == --key ]]; then export VOICE_EVAL_KEY_PHRASES=1; shift; fi
export VOICE_EVAL_MODEL="${1:-groq-20b}" VOICE_EVAL_ONLY="${2:-}"
if [[ -z "${GROQ_EVAL_KEY:-}" && -f local/keys/groq-eval ]]; then
  GROQ_EVAL_KEY="$(tr -d '[:space:]' < local/keys/groq-eval)"
fi
export GROQ_EVAL_KEY="${GROQ_EVAL_KEY:-}"
reports=()
for model in ${VOICE_EVAL_MODEL//,/ }; do reports+=("app/build/reports/voice-eval/$model.txt"); done
rm -f "${reports[@]}"
if [[ ",$VOICE_EVAL_MODEL," == *,local,* ]]; then
  export LOCAL_EVAL_KEY=none
  model="${VOICE_EVAL_GGUF:-$(ls "$HOME"/Library/Caches/wristspan-models/gpt-oss-20b*.gguf 2>/dev/null | head -1)}"
  command -v llama-server >/dev/null || { echo "Install llama.cpp: brew install llama.cpp" >&2; exit 1; }
  [[ -f "$model" ]] || { echo "Download gpt-oss-20b first; see docs/development.md" >&2; exit 1; }
  if curl -s -o /dev/null http://127.0.0.1:18766/health; then
    echo "Port 18766 is already in use" >&2; exit 1
  fi
  mkdir -p app/build
  # Listens on this Mac only. The app also asks for low reasoning effort.
  llama-server --offline -m "$model" --host 127.0.0.1 --port 18766 -c 16384 -np 2 \
    --reasoning-effort low > app/build/llama-server.log 2>&1 &
  server=$!
  trap 'kill "$server" 2>/dev/null; wait "$server" 2>/dev/null || true' EXIT
  for ((i = 0; i < 120; i++)); do
    curl -fs -o /dev/null http://127.0.0.1:18766/health && break
    kill -0 "$server" 2>/dev/null || { tail -5 app/build/llama-server.log >&2; exit 1; }
    sleep 1
  done
  export VOICE_EVAL_THREADS="${VOICE_EVAL_THREADS:-2}"
  # Nothing to save on this computer, so show every failure.
  export VOICE_EVAL_MAX_FAILURES="${VOICE_EVAL_MAX_FAILURES:-0}"
fi
status=0
./gradlew --no-daemon -q :app:testDebugUnitTest --rerun --tests 'dev.watchvoice.groq.VoiceModelEval' || status=$?
for report in "${reports[@]}"; do [[ -f "$report" ]] && cat "$report"; done
exit "$status"
