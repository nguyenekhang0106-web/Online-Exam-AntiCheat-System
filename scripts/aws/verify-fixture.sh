#!/usr/bin/env bash
# Isolated filesystem rehearsal. All service, database and gate calls below are local stubs.
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/production.sh"
fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT

stat() {
    # Git Bash runs as a Windows account. Simulate the root ownership of the fixture store.
    if [[ $* == "-c %u:%a $backups" || $* == "-c %u:%a $backups/"* ]]; then
        printf '0:700\n'
    else
        command stat "$@"
    fi
}

if ! command -v flock >/dev/null; then
    lock_backend=stub
    flock() { return 0; }
else
    lock_backend=native
fi

setup() {
    catalina=$fixture/$1
    webapps=$catalina/webapps
    backups=$catalina/backups
    war=$webapps/online-exam.war
    expanded=$webapps/online-exam
    env_file=$catalina/environment
    caddy_file=$catalina/Caddyfile
    server_xml=$catalina/server.xml
    incoming=$catalina/incoming.war
    action=deploy
    mkdir -p "$expanded"
    printf old >"$war"
    printf old-exploded >"$expanded/marker"
    printf new >"$incoming"
    printf fixture >"$env_file"
    printf fixture >"$caddy_file"
    printf fixture >"$server_xml"
    printf 0 >"$catalina/attempts"
    printf '%032d' 1 >"$catalina/invocation"
    old=$(sha "$war")
    new=$(sha "$incoming")
}

new_id() {
    printf '%s-%032x\n' "$(date -u +%Y%m%dT%H%M%SZ)" "$BASHPID"
}
preflight() { printf 'fixture preflight\n'; }
disk_ok() { return 0; }
topology_ok() { return 0; }
schema_ok() {
    schema=V15
    if [[ -e $catalina/schema-v16 ]]; then schema=V16; fi
}
war_requires_v16() {
    [[ -e $catalina/migration && $(sha "$1") == "$new" ]]
}
gate_available() { [[ ! -e $catalina/no-gate ]]; }
gate_call() {
    case "$1" in
        acquire)
            printf '%s' "$2" >"$catalina/gate-held"
            if [[ -e $catalina/hangup-close ]]; then kill -HUP "$BASHPID"; fi
            if [[ -e $catalina/race ]]; then printf 1 >"$catalina/attempts"; fi ;;
        open) [[ ! -e $catalina/gate-held ]] ;;
        held) [[ -f $catalina/gate-held && $(cat "$catalina/gate-held") == "$2" ]] ;;
        release)
            if [[ -e $catalina/gate-held ]]; then
                [[ $(cat "$catalina/gate-held") == "$2" ]] || return 1
                rm -- "$catalina/gate-held"
            fi ;;
    esac
}
sql() {
    if [[ $1 == *"status='IN_PROGRESS'"* ]]; then
        local n
        n=$(cat "$catalina/attempts")
        printf '%s\t%s\n' "$n" "$n"
    else
        printf '0\n'
    fi
}
mysqldump() { printf '%s\n' '-- fixture dump' '-- Dump completed'; }
python3() { [[ $1 == -m && $2 == zipfile ]]; }
sleep() { SECONDS=$((SECONDS+100)); }
systemctl() {
    case "$1" in
        show) cat "$catalina/invocation" ;;
        is-active) return 0 ;;
        stop)
            printf 'stop\n' >>"$catalina/service"
            if [[ -e $catalina/hangup-stop ]]; then
                rm -- "$catalina/hangup-stop"
                kill -HUP "$BASHPID"
            fi ;;
        start)
            printf 'start\n' >>"$catalina/service"
            local count
            count=$(wc -l <"$catalina/service")
            printf '%032d' "$count" >"$catalina/invocation" ;;
    esac
}
check_release() {
    [[ $(sha "$war") == "$1" ]] || return 1
    [[ ! -e $catalina/all-health-fail ]] || return 1
    if [[ -e $catalina/health-fail ]]; then [[ $1 == "$old" ]]; fi
}

switch_case() (
    set -e
    begin_operation
    switch_release "$incoming" "$1"
)
expect_failure() {
    local code=0
    set +e
    "$@"
    code=$?
    set -e
    [[ $code != 0 ]]
}

setup active
printf 1 >"$catalina/attempts"
expect_failure switch_case "$new"
[[ ! -e $catalina/service && $(sha "$war") == "$old" ]]
echo 'PASS active attempt refuses service stop'

setup race
touch "$catalina/race"
expect_failure switch_case "$new"
[[ ! -e $catalina/service && ! -e $catalina/gate-held ]]
echo 'PASS an attempt appearing at gate acquisition refuses service stop'

setup no-gate
touch "$catalina/no-gate"
expect_failure switch_case "$new"
[[ ! -e $catalina/service ]]
echo 'PASS missing admission gate refuses service stop'

setup ssh-close
touch "$catalina/hangup-close"
expect_failure switch_case "$new"
[[ ! -e $catalina/service && ! -e $catalina/gate-held ]]
echo 'PASS SIGHUP after gate close restores admission without service stop'

setup checksum
expect_failure switch_case "$(printf '%064d' 0)"
[[ ! -e $catalina/service && ! -e $catalina/gate-held ]]
echo 'PASS remote checksum mismatch refuses service stop and removes swap workspace'
[[ -z $(find "$catalina" -name '.online-exam-swap.*' -print) ]]

setup concurrency
(
    # Native flock is preferred. Git Bash on Windows uses atomic mkdir as
    # the fixture lock backend to exercise two competing deploy processes.
    if [[ $lock_backend == stub ]]; then
        flock() { mkdir -- "$catalina/test-lock" 2>/dev/null; }
    fi
    (
        begin_operation
        touch "$catalina/lock-ready"
        for _ in {1..200}; do
            if [[ -e $catalina/start-winner ]]; then switch_release "$incoming" "$new"; exit; fi
            command sleep .05
        done
        exit 1
    ) &
    winner=$!
    for _ in {1..200}; do
        [[ ! -e $catalina/lock-ready ]] || break
        command sleep .05
    done
    [[ -e $catalina/lock-ready ]]
    expect_failure switch_case "$new"
    [[ ! -e $catalina/service && ! -e $catalina/gate-held ]]
    touch "$catalina/start-winner"
    wait "$winner"
)
[[ $(sha "$war") == "$new" && $(wc -l <"$catalina/service") == 2 ]]
printf 'PASS two deploy processes, only lock holder swaps WAR backend=%s\n' "$lock_backend"

setup rollback
touch "$catalina/health-fail"
expect_failure switch_case "$new"
[[ $(sha "$war") == "$old" && ! -e $catalina/gate-held ]]
grep -q 'auto-rollback$' "$backups/history.tsv"
[[ $(wc -l <"$catalina/service") == 4 ]]
echo 'PASS failed application health check restores previous WAR and releases gate'

setup ssh-stop
touch "$catalina/hangup-stop"
expect_failure switch_case "$new"
[[ $(sha "$war") == "$old" && ! -e $catalina/gate-held ]]
grep -q 'auto-rollback$' "$backups/history.tsv"
echo 'PASS SIGHUP during service stop recovers the original WAR'

setup ssh-output
switch_case "$new" | head -n 0
[[ $(sha "$war") == "$new" && ! -e $catalina/gate-held ]]
grep -q 'success$' "$backups/history.tsv"
echo 'PASS disconnected output pipe leaves gate cleanup and history intact'

setup recovery
touch "$catalina/all-health-fail"
expect_failure switch_case "$new"
[[ $(sha "$war") == "$old" && -f $catalina/gate-held ]]
grep -q 'recovery-required$' "$backups/history.tsv"
echo 'PASS gate stays closed when rollback also fails readiness'
owner=$(cat "$catalina/gate-held")
recover_case() (
    set -e
    action=gate-recover
    recover_gate "$1" "$2" "$3"
)
expect_failure recover_case "$owner" "$old" reopen
[[ -f $catalina/gate-held ]]
rm -- "$catalina/all-health-fail"
recover_case "$owner" "$old" restore-backup
[[ $(sha "$war") == "$old" && ! -e $catalina/gate-held ]]
echo 'PASS explicit recovery restores the verified backup and reopens admission after readiness'

setup reopen-active
printf 1 >"$catalina/attempts"
printf '%s' "$owner" >"$catalina/gate-held"
recover_case "$owner" "$old" reopen
[[ ! -e $catalina/service && ! -e $catalina/gate-held ]]
echo 'PASS healthy reopen after interruption preserves an active attempt and never stops Tomcat'

setup success
switch_case "$new"
[[ $(sha "$war") == "$new" && ! -e $catalina/gate-held && ! -e $expanded ]]
grep -q 'success$' "$backups/history.tsv"
verified=$(find "$backups" -name VERIFIED.sha256 -print -quit)
saved=${verified%/*}
validate_backup "${saved##*/}"
[[ $(sha "$saved/online-exam.war") == "$old" ]]
action=rollback
incoming=$saved/online-exam.war
switch_case "$old"
[[ $(sha "$war") == "$old" && ! -e $catalina/gate-held ]]
[[ $(grep -c 'success$' "$backups/history.tsv") == 2 ]]
echo 'PASS verified backup, successful swap and explicit WAR-only rollback'

runuser() { shift 3; "$@"; }
timeout() {
    if [[ $2 != mysql ]]; then command timeout "$@"; return; fi
    cat >/dev/null
    [[ -e $catalina/gate-held && ! -e $catalina/service && ! -e $catalina/ddl-fails ]] || return 1
    [[ $(find "$backups" -name VERIFIED.sha256 -print -quit) ]]
    touch "$catalina/schema-v16"
}
v16_fixture() {
    setup "$1"
    printf 'fixture DDL\n' >"$catalina/migration"
    mkdir -- "$catalina/stage"
    candidate=$catalina/stage/release.war
    cp -- "$incoming" "$candidate"
    cp -- "$catalina/migration" "$catalina/stage/migration.sql"
    stage_user=fixture
}
v16_switch() (
    set -e
    action=deploy-v16
    begin_operation
    switch_release "$candidate" "$new" "$catalina/stage/migration.sql" "$(sha "$catalina/migration")" "$old"
)
v16_fixture migrate-old-warsafe
touch "$catalina/health-fail"
expect_failure v16_switch
[[ -f $catalina/schema-v16 && ! -e $catalina/gate-held && $(sha "$war") == "$old" ]]
grep -q 'auto-rollback$' "$backups/history.tsv"
echo 'PASS backup predates V16 DDL, failed V16 readiness restores only V15 WAR and preserves additive schema'

v16_fixture migrate-ddl-failure
touch "$catalina/ddl-fails"
expect_failure v16_switch
[[ -f $catalina/gate-held && ! -e $catalina/service && $(sha "$war") == "$old" ]]
grep -q 'recovery-required$' "$backups/history.tsv"
echo 'PASS migration failure preserves old WAR and keeps the gate closed for inspection'

v16_fixture migrate-success
v16_switch
[[ -f $catalina/schema-v16 && ! -e $catalina/gate-held && $(sha "$war") == "$new" ]]
grep -q 'success$' "$backups/history.tsv"
echo 'PASS V16 gate, verified backup, migration, readiness and release'
