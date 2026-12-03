#!/usr/bin/env bash
# First install on the existing production EC2. Pass a fresh backup ID and its staged config directory.
set -Eeuo pipefail
umask 077
backup_id=$1
stage=$2
[[ $EUID == 0 && $backup_id =~ ^[0-9]{8}T[0-9]{6}Z-[a-f0-9]{32}$ && $stage =~ ^/tmp/online-exam-turn-[a-f0-9]{32}$ ]]
backup=/var/backups/online-exam/$backup_id
envfile=/etc/online-exam/production.env
gate=/usr/local/sbin/online-exam-admission-gate
marker=/etc/online-exam/coturn-enabled
drop=/etc/systemd/system/coturn.service.d/online-exam.conf
renderer=/usr/local/sbin/online-exam-render-coturn
exec 9>/var/backups/online-exam/.operation.lock
flock -n 9
(cd "$backup" && sha256sum -c --quiet VERIFIED.sha256)
cmp -s "$backup/online-exam.war" /var/lib/tomcat10/webapps/online-exam.war
cmp -s "$backup/production.env" "$envfile"
[[ ! -e $marker ]]
[[ ! -e $renderer ]] || cmp -s "$stage/render-coturn.py" "$renderer"
[[ ! -e $drop ]] || cmp -s "$stage/coturn-dropin.conf" "$drop"
if systemctl is-active --quiet coturn || grep -q '^ONLINE_EXAM_TURN_' "$envfile"; then
    echo 'Existing TURN configuration requires review' >&2; exit 1
fi
owner=$(date -u +%Y%m%dT%H%M%SZ)-$(tr -d '-' </proc/sys/kernel/random/uuid)
echo "coturn_gate_owner=$owner"
"$gate" open
"$gate" acquire "$owner"
env_changed=0
finish(){
    local rc=$?
    trap - EXIT
    if (( rc != 0 )); then
        if [[ -f $marker ]]; then
            systemctl stop coturn || true
            unlink "$marker"
        fi
        if (( env_changed )); then
            install -m "$(stat -c '%a' "$envfile")" -o "$(stat -c '%u' "$envfile")" -g "$(stat -c '%g' "$envfile")" "$backup/production.env" "$envfile"
        fi
    fi
    if systemctl is-active --quiet tomcat10 && systemctl is-active --quiet caddy &&
       curl -fsS --max-time 10 https://dut-online-exam.duckdns.org/online-exam/login -o /dev/null; then
        "$gate" release "$owner"
    else
        echo "Readiness failed, gate held by $owner" >&2
        exit 1
    fi
    exit "$rc"
}
trap finish EXIT
"$gate" held "$owner"
n=$(mysql --protocol=socket -BN online_exam_prod -e "SELECT COUNT(*) FROM exam_attempts WHERE status='IN_PROGRESS'")
[[ $n == 0 ]] || { echo 'Active attempts. Aborting.' >&2; exit 1; }
# Install the fail-closed unit override before the package can register a listener.
install -D -m 0644 "$stage/coturn-dropin.conf" "$drop"
install -m 0755 "$stage/render-coturn.py" "$renderer"
systemctl daemon-reload
export DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=l
apt-get -s --no-install-recommends install coturn | grep -E '^([01] upgraded, .* 0 to remove)' >/dev/null
apt-get -q -y --no-install-recommends install coturn 9>&-
# The marker still prevents the package's postinst from starting the service.
systemctl is-active --quiet coturn && { echo 'Unexpected TURN activation' >&2; exit 1; }
next=$(mktemp /etc/online-exam/.turn-env.XXXXXXXX)
cp --preserve=mode,ownership "$envfile" "$next"
printf '\nONLINE_EXAM_TURN_HOST=dut-online-exam.duckdns.org\nONLINE_EXAM_TURN_SECRET=' >> "$next"
openssl rand -hex 32 >> "$next"
env_changed=1
mv -T "$next" "$envfile"
install -m 0600 /dev/null "$marker"
systemctl daemon-reload
systemctl enable --now coturn
for i in {1..12}; do
    if systemctl is-active --quiet coturn && ss -H -lun 'sport = :3478' | grep -q . &&
       ss -H -ltn 'sport = :3478' | grep -q .; then
        echo 'TURN UDP/TCP listeners ready'; exit 0
    fi
    sleep 1
done
echo 'TURN readiness failed' >&2
exit 1
