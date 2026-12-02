#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

if [[ ! -d .venv ]]; then
  python3 -m venv .venv
fi
# shellcheck source=/dev/null
source .venv/bin/activate
pip install -q -r requirements.txt

if [[ ! -f .env ]] && [[ -f .env.example ]]; then
  echo "Copy .env.example to .env and set HDB_PASSWORD before running." >&2
  exit 1
fi

export PYTHONPATH="$ROOT"
exec python -m app.main