#!/usr/bin/env bash
# Naming check: no links to EteSync's hosted services (etesync.com, etebase.com and subdomains).
# EteSync is allowed only as attribution. Exceptions: .names-allow ("path:regex" per line, # comments).
cd "$(git rev-parse --show-toplevel)" || exit 2
pattern='(^|[^a-z0-9.-])([a-z0-9-]+\.)*(etesync|etebase)\.com'
hits=$(git ls-files -z -s | tr '\0' '\n' | awk '$1 != "160000" { sub(/^[^\t]*\t/, ""); print }' | while IFS= read -r f; do
  case "$f" in
    ChangeLog*|*/ChangeLog*|CHANGELOG*|*/CHANGELOG*|LICENSE*|*/LICENSE*|*.lock|package-lock.json|*/package-lock.json|*/changelogs/*|changelogs/*|scripts/check-names.sh) continue ;;
  esac
  [ -f "$f" ] || continue
  grep -nIiE "$pattern" -- "$f" 2>/dev/null | while IFS= read -r l; do
    if [ -f .names-allow ]; then
      ok=0
      while IFS= read -r a; do
        case "$a" in ''|'#'*) continue ;; esac
        [ "${a%%:*}" = "$f" ] && printf '%s\n' "${l#*:}" | grep -qE "${a#*:}" && ok=1 && break
      done < .names-allow
      [ $ok = 1 ] && continue
    fi
    printf '%s:%s\n' "$f" "$l"
  done
done)
if [ -n "$hits" ]; then
  printf '%s\n' "$hits"
  echo "Naming rule: no links to EteSync's hosted services (etesync.com, etebase.com); EteSync only as attribution. Fix the link or add a path:regex line to .names-allow."
  exit 1
fi
