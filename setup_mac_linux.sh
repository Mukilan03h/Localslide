#!/bin/sh
set -e; cd "$(dirname "$0")"
[ -d .venv ] || python3.11 -m venv .venv
case "$(uname)" in Darwin) L=mac;; *) L=linux;; esac
.venv/bin/python -m pip install --upgrade pip
.venv/bin/python -m pip install -r backend/install/$L.txt
.venv/bin/python -m pip install --no-deps backend/install/chatterbox_tts-0.1.7-py3-none-any.whl
# The built interface ships in frontend/dist; rebuild it only if Node is installed.
if command -v npm >/dev/null 2>&1; then (cd frontend && npm ci && npm run build); fi
echo "Ready. Run: ./start_mac_linux.sh"
