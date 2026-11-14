#!/bin/bash
set -euo pipefail
umask 077

if [[ "$(id -u)" != 0 || "$(uname -s)" != Linux ]]; then
  printf '%s\n' 'Run this helper with sudo on the Linux deployment host.' >&2
  exit 1
fi

state_dir=/opt/morrow
secret_dir="$state_dir/secrets"
for name in DB_PASSWORD MYSQL_ROOT_PASSWORD JWT_SECRET; do
  if [[ -e "$secret_dir/$name" || -L "$secret_dir/$name" ]]; then
    printf '%s\n' 'Secret files already exist. Nothing was changed; do not rotate initialized DB credentials blindly.' >&2
    exit 1
  fi
done
if [[ -L "$state_dir" || -L "$secret_dir" ]]; then
  printf '%s\n' 'Refusing a symlinked state directory.' >&2
  exit 1
fi
command -v openssl >/dev/null
install -d -m 0700 -o root -g root "$state_dir" "$secret_dir"
install -d -m 0755 -o root -g root "$state_dir/import" "$state_dir/import/data"

# New files only; no passwords are passed as command arguments, env or stdout.
set -o noclobber
openssl rand -hex 32 > "$secret_dir/DB_PASSWORD"
openssl rand -hex 32 > "$secret_dir/MYSQL_ROOT_PASSWORD"
openssl rand -base64 32 > "$secret_dir/JWT_SECRET"
chown 10001:10001 "$secret_dir/DB_PASSWORD" "$secret_dir/JWT_SECRET"
chown root:root "$secret_dir/MYSQL_ROOT_PASSWORD"
chmod 0400 "$secret_dir/DB_PASSWORD" "$secret_dir/MYSQL_ROOT_PASSWORD" "$secret_dir/JWT_SECRET"
printf '%s\n' 'Created new runtime secret files under /opt/morrow/secrets (values are not displayed).'
