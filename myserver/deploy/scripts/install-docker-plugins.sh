#!/usr/bin/env bash
set -euo pipefail

compatible_version() {
  local required_major=0 required_minor=17
  case "$1" in compose) required_major=2; required_minor=20 ;; buildx) ;; *) return 1 ;; esac
  local pattern='(^|[[:space:]])v?([0-9]{1,4})\.([0-9]{1,4})\.([0-9]{1,4})($|[[:space:]])'
  [[ "$2" =~ $pattern ]] || return 1
  local major=$((10#${BASH_REMATCH[2]})) minor=$((10#${BASH_REMATCH[3]}))
  (( major > required_major || (major == required_major && minor >= required_minor) ))
}

# Pure Bash regression checks: no root, Docker, network or filesystem writes.
if [[ "${1:-}" == --self-test && "$#" == 1 ]]; then
  while IFS='|' read -r plugin wanted version; do
    result=0
    compatible_version "$plugin" "$version" || result=$?
    [[ "$result" == "$wanted" ]] || { printf '%s\n' "Version check failed: $plugin $version" >&2; exit 1; }
  done <<'CASES'
buildx|1|github.com/docker/buildx v0.16.2 distro
buildx|0|github.com/docker/buildx v0.17.0 stable
buildx|0|github.com/docker/buildx v0.39.0 stable
buildx|0|github.com/docker/buildx v1.0.0 stable
buildx|1|github.com/docker/buildx v0.17.0-rc1
buildx|1|github.com/docker/buildx v0.17
compose|1|Docker Compose version v1.29.2
compose|1|Docker Compose version v2.19.9
compose|0|Docker Compose version v2.20.0
compose|0|Docker Compose version v5.7.1
compose|1|unknown version
CASES
  printf '%s\n' 'PASS: 11 Compose/Buildx minimum-version checks.'
  exit 0
fi
[[ "$#" == 0 ]] || { printf '%s\n' 'Usage: install-docker-plugins.sh [--self-test]' >&2; exit 64; }

if [[ "$(id -u)" != 0 || "$(uname -s)" != Linux || "$(uname -m)" != x86_64 ]]; then
  printf '%s\n' 'Run with sudo on Linux x86_64 only.' >&2
  exit 1
fi
for tool in docker curl sha256sum install mktemp awk ln rmdir; do
  command -v "$tool" >/dev/null
done

plugin_dir=/usr/local/lib/docker/cli-plugins
[[ ! -L "$plugin_dir" && ( ! -e "$plugin_dir" || -d "$plugin_dir" ) ]]
plugin_tmp="$(mktemp -d /tmp/morrow-docker-plugins.XXXXXX)"
plugin_stage=
cleanup() {
  [[ -z "$plugin_stage" ]] || rm -f -- "$plugin_stage"
  for name in docker-compose-linux-x86_64 docker-compose-linux-x86_64.sha256 \
      buildx-v0.39.0.linux-amd64 checksums.txt; do
    rm -f -- "$plugin_tmp/$name"
  done
  rmdir -- "$plugin_tmp" || true
}
trap cleanup EXIT
fetch() {
  curl --fail --location --silent --show-error --proto '=https' --tlsv1.2 \
    --connect-timeout 10 --max-time 120 --retry 1 --retry-max-time 150 --output "$2" "$1"
}

for plugin in compose buildx; do
  if current="$(docker "$plugin" version 2>/dev/null)" && compatible_version "$plugin" "$current"; then
    printf '%s\n' "Existing compatible $plugin plugin left unchanged: $current"
    continue
  fi
  target="$plugin_dir/docker-$plugin"
  if [[ -e "$target" || -L "$target" ]]; then
    printf '%s\n' "Refusing existing incompatible plugin path: $target" >&2
    exit 1
  fi
  case "$plugin" in
    compose)
      asset=docker-compose-linux-x86_64
      release=https://github.com/docker/compose/releases/download/v5.7.1
      checksum="$asset.sha256"
      ;;
    buildx)
      asset=buildx-v0.39.0.linux-amd64
      release=https://github.com/docker/buildx/releases/download/v0.39.0
      checksum=checksums.txt
      ;;
  esac
  fetch "$release/$asset" "$plugin_tmp/$asset"
  fetch "$release/$checksum" "$plugin_tmp/$checksum"
  if [[ "$plugin" == compose ]]; then
    expected="$(awk 'NR == 1 { print $1 }' "$plugin_tmp/$checksum")"
  else
    expected="$(awk -v name="$asset" '$2 == name || $2 == "*" name { print $1 }' "$plugin_tmp/$checksum")"
  fi
  [[ "$expected" =~ ^[a-f0-9]{64}$ ]]
  printf '%s  %s\n' "$expected" "$plugin_tmp/$asset" | sha256sum --check --status
  install -d -m 0755 "$plugin_dir"
  plugin_stage="$(mktemp "$plugin_dir/.morrow-$plugin.XXXXXX")"
  install -m 0755 "$plugin_tmp/$asset" "$plugin_stage"
  ln -T -- "$plugin_stage" "$target" # Atomic: refuse any concurrent file collision.
  rm -f -- "$plugin_stage"
  plugin_stage=
  current="$(docker "$plugin" version)"
  compatible_version "$plugin" "$current" || { printf '%s\n' "Docker still selects an incompatible $plugin plugin." >&2; exit 1; }
  printf '%s\n' "$current"
done
