#!/usr/bin/env bash
# Baut die Editor-Engine und kopiert sie nach app/src/main/assets/www.
#
# Engine: ONLYOFFICE-Editoren (sdkjs/web-apps) in der serverlosen Fassung von
# ranuts/document (AGPL-3.0) inkl. x2t-WebAssembly-Konverter. Die Version ist
# in engine.lock festgeschrieben, damit jeder Build reproduzierbar ist.
#
# Voraussetzungen: git, Node.js >= 24, pnpm 11.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENGINE_REPO="${ENGINE_REPO:-https://github.com/ranuts/document.git}"
ENGINE_COMMIT="${ENGINE_COMMIT:-$(tr -d '[:space:]' < "$ROOT/engine.lock")}"
SRC="$ROOT/.engine/document"
OUT="$ROOT/app/src/main/assets/www"

echo "==> Engine $ENGINE_REPO @ $ENGINE_COMMIT"
if [ ! -d "$SRC/.git" ] || [ "$(git -C "$SRC" rev-parse HEAD 2>/dev/null || true)" != "$ENGINE_COMMIT" ]; then
  rm -rf "$SRC"
  mkdir -p "$SRC"
  git -C "$SRC" init -q
  git -C "$SRC" remote add origin "$ENGINE_REPO"
  git -C "$SRC" fetch -q --depth 1 origin "$ENGINE_COMMIT"
  git -C "$SRC" checkout -q FETCH_HEAD
fi

cd "$SRC"
echo "==> Abhängigkeiten installieren"
pnpm install --frozen-lockfile
echo "==> Engine bauen"
pnpm run build

echo "==> Nach $OUT kopieren"
rm -rf "$OUT"
mkdir -p "$OUT"
cp -a dist/. "$OUT/"
# Große CJK-Schriften landen in .engine-fonts (werden als Release-Download veröffentlicht)
node "$ROOT/scripts/postprocess-engine.mjs" "$OUT" "$ROOT/.engine-fonts"

echo "==> Größe der Engine:"
du -sh "$OUT"
du -sh "$OUT"/* | sort -h | tail -12
