#!/usr/bin/env bash
set -euo pipefail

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
  if docker "$plugin" version >/dev/null 2>&1; then
    printf '%s\n' "Existing working $plugin plugin left unchanged."
    continue
  fi
  target="$plugin_dir/docker-$plugin"
  if [[ -e "$target" || -L "$target" ]]; then
    printf '%s\n' "Refusing existing nonworking plugin path: $target" >&2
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
  docker "$plugin" version
done
