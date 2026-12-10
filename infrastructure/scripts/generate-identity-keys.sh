#!/bin/sh
# Explicit local setup only. Never run implicitly at application startup.
set -eu
umask 077
opspilot_key_dir=${1:-credentials/identity}
mkdir -p "$opspilot_key_dir"
if [ -e "$opspilot_key_dir/private.pem" ] || [ -e "$opspilot_key_dir/public.pem" ]; then
    printf '%s\n' 'Refusing to overwrite existing signing keys.' >&2
    exit 1
fi
# A directory lock prevents concurrent invocations from overwriting each other.
mkdir "$opspilot_key_dir/.key-generation-lock"
trap 'rmdir "$opspilot_key_dir/.key-generation-lock"' EXIT
if [ -e "$opspilot_key_dir/private.pem" ] || [ -e "$opspilot_key_dir/public.pem" ]; then
    printf '%s\n' 'Refusing to overwrite existing signing keys.' >&2
    exit 1
fi
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out "$opspilot_key_dir/private.pem"
openssl pkey -in "$opspilot_key_dir/private.pem" -pubout -out "$opspilot_key_dir/public.pem"
chmod 600 "$opspilot_key_dir/private.pem" "$opspilot_key_dir/public.pem"
printf '%s\n' 'Identity signing keys created. Keep the private PEM outside source control.'
