#!/bin/bash
set -Eeuo pipefail
source /usr/local/lib/online-exam/production.sh
export PATH=/usr/local/bin:/usr/bin:/bin

auto=$backups/auto
recipient=/etc/online-exam/backup-recipient.asc
bucket=dut-online-exam-media
prefix=backups/prod/auto/

operation_lock
install -d -m 700 "$auto"
[[ ! -L $auto && $(stat -c '%u:%a' "$auto") == 0:700 ]]
exec {auto_lock}>"$auto/.lock"
flock -n "$auto_lock"
disk_ok "$(stat -c '%s' "$war")"
schema_ok
work=$(mktemp -d "$auto/.work.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
run=$(new_id)
valid_id "$run"
write_backup "$work" scheduled
schema_ok
gate_available
mv -T -- "$backup_path" "$auto/$run"
backup_path=$auto/$run
exec {lock_fd}>&-
printf 'local_verified=%s bytes=%s\n' "$run" "$(du -sb "$backup_path" | cut -f1)"

if [[ -e $recipient ]]; then
    [[ -f $recipient && ! -L $recipient && $(stat -c %u "$recipient") == 0 ]]
    mkdir -m 700 "$work/gnupg"
    tar -C "$backup_path" -czf - . |
        gpg --no-options --batch --homedir "$work/gnupg" --recipient-file "$recipient" \
            --output "$work/backup.gpg" --encrypt
    digest=$(sha "$work/backup.gpg")
    key=$prefix$run-$digest.tar.gz.gpg
    checksum=$(openssl dgst -sha256 -binary "$work/backup.gpg" | base64 -w0)
    s3() {
        env -i PATH="$PATH" HOME=/nonexistent AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null \
            aws --no-cli-pager --region ap-southeast-1 s3api "$@"
    }
    s3 put-object --bucket "$bucket" --key "$key" --body "$work/backup.gpg" \
        --server-side-encryption AES256 --checksum-sha256 "$checksum" >/dev/null
    s3 get-object --bucket "$bucket" --key "$key" "$work/readback.gpg" >/dev/null
    [[ $(sha "$work/readback.gpg") == "$digest" ]]
    printf 's3_verified=s3://%s/%s\n' "$bucket" "$key"
    s3 list-objects-v2 --bucket "$bucket" --prefix "$prefix" --output json >"$work/objects.json"
    python3 - "$work/objects.json" "$key" "$prefix" >"$work/expired" <<'PY'
import datetime
import json
import re
import sys

path, current, prefix = sys.argv[1:]
with open(path, encoding="utf-8") as stream:
    objects = json.load(stream).get("Contents", [])
if not any(item["Key"] == current for item in objects):
    raise SystemExit("Verified backup missing from bucket listing")
cutoff = datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(days=30)
pattern = re.escape(prefix) + r"[0-9]{8}T[0-9]{6}Z-[a-f0-9]{32}-[a-f0-9]{64}\.tar\.gz\.gpg"
for item in objects:
    if item["Key"] != current and re.fullmatch(pattern, item["Key"]):
        if datetime.datetime.fromisoformat(item["LastModified"]) < cutoff:
            print(item["Key"])
PY
    while IFS= read -r old; do
        s3 delete-object --bucket "$bucket" --key "$old" >/dev/null
    done <"$work/expired"
else
    printf 's3_skipped=missing_recovery_public_key\n'
fi

while IFS= read -r -d '' old; do
    id=${old##*/}
    if [[ $id != "$run" ]] && valid_id "$id" && [[ -f $old/VERIFIED.sha256 ]]; then
        rm -rf -- "$old"
    fi
done < <(find "$auto" -mindepth 1 -maxdepth 1 -type d -mmin +10080 -print0)
