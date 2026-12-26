#!/usr/bin/env bash
# Run before pushing to the public repo: fails on secrets or personal data in
# anything git would publish (tracked + untracked-but-not-ignored files).
#
# Personal strings to block (names, emails, private hosts, old keys…) go in
# .git/info/publish-denylist, one extended regex per line. That file lives in
# .git/, so the list itself is never published.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
fail=0

# gitleaks: from PATH, else via mise (it may be installed but not activated here).
gl() {
  if gitleaks version >/dev/null 2>&1; then gitleaks "$@"
  elif command -v mise >/dev/null; then mise x "gitleaks@$(mise ls gitleaks --json 2>/dev/null | grep -o '"version": *"[^"]*"' | head -1 | grep -o '[0-9][^"]*' || echo latest)" -- gitleaks "$@"
  else echo "gitleaks not found (install it: https://github.com/gitleaks/gitleaks)" >&2; return 2; fi
}

files=$( { git ls-files; git ls-files --others --exclude-standard; } | sort -u )

echo "== gitleaks (files that would be published)"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
while IFS= read -r f; do
  [ -f "$f" ] && mkdir -p "$tmp/$(dirname "$f")" && cp "$f" "$tmp/$f"
done <<< "$files"
if ! gl dir "$tmp" --no-banner --redact >/dev/null 2>&1; then
  gl dir "$tmp" --no-banner --redact -v 2>&1 | grep -E "File|RuleID" | sed "s#$tmp/##" || true
  fail=1
fi
echo "== gitleaks (git history)"
if git rev-parse --verify HEAD >/dev/null 2>&1 && ! gl git . --no-banner --redact >/dev/null 2>&1; then
  echo "secrets found in commit history (rewrite it before publishing)"; fail=1
fi

echo "== denylist"
deny=.git/info/publish-denylist
if [ -s "$deny" ]; then
  while IFS= read -r pat; do
    [ -z "$pat" ] && continue
    hits=$(echo "$files" | xargs -d '\n' grep -l -i -E -- "$pat" 2>/dev/null || true)
    if [ -n "$hits" ]; then echo "pattern #$(grep -n -F -x -- "$pat" "$deny" | cut -d: -f1) found in:"; echo "$hits" | sed 's/^/  /'; fail=1; fi
  done < "$deny"
else
  echo "(no $deny; add personal strings to block)"
fi

echo "== forbidden files"
bad=$(echo "$files" | grep -E '(^|/)(\.env|secret\.key|google-services\.json|local\.properties)$|\.(jks|keystore|p12|pem|db|db-wal|db-shm)$' | grep -v '^\.env\.example$' || true)
[ -n "$bad" ] && { echo "$bad"; fail=1; }

[ $fail -eq 0 ] && echo "OK: nothing to block" || { echo "BLOCKED: fix the findings above"; exit 1; }
