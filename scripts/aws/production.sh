#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
export LC_ALL=C

db=online_exam_prod
tomcat=tomcat10
catalina=/var/lib/tomcat10
webapps=$catalina/webapps
war=$webapps/online-exam.war
expanded=$webapps/online-exam
server_xml=/etc/tomcat10/server.xml
env_file=/etc/online-exam/production.env
caddy_file=/etc/caddy/Caddyfile
evidence=/var/lib/online-exam/evidence
backups=/var/backups/online-exam
gate=/usr/local/sbin/online-exam-admission-gate
schema=V15
mysql_options=(--protocol=socket --batch --skip-column-names --connect-timeout=5)

fail() {
    failure_reason=$*
    printf 'BLOCKED %s\n' "$failure_reason" >&2
    exit 1
}
sha() { sha256sum -- "$1" | cut -d ' ' -f 1; }
sql() { mysql "${mysql_options[@]}" "$db" -e "$1" 2>/dev/null; }
number() { [[ $1 =~ ^[0-9]{1,14}$ ]]; }
valid_id() { [[ $1 =~ ^[0-9]{8}T[0-9]{6}Z-[a-f0-9]{32}$ ]]; }
new_id() {
    local suffix
    suffix=$(tr -d '-' </proc/sys/kernel/random/uuid) || return 1
    printf '%s-%s\n' "$(date -u +%Y%m%dT%H%M%SZ)" "$suffix"
}

schema_ok() {
    local match has_audio
    match=$(sql "
        SELECT COUNT(*)=3 AND
          (SELECT COUNT(*)=1 FROM information_schema.columns
           WHERE table_schema=DATABASE() AND table_name='proctoring_warnings'
             AND column_name='rule_code' AND column_type=CONCAT('enum(',CHAR(39),
                 REPLACE('TAB_HIDDEN,FULLSCREEN_EXIT,WINDOW_BLUR,COPY_ATTEMPT,CUT_ATTEMPT,PASTE_ATTEMPT,NO_FACE,MULTIPLE_FACES,KEYBOARD_SHORTCUT,PAGE_RELOAD,CONCURRENT_TAB_DETECTED,CONCURRENT_SESSION_DETECTED',',',CONCAT(CHAR(39),',',CHAR(39))),CHAR(39),')')) AND
          (SELECT COUNT(*)=7 FROM information_schema.tables WHERE table_schema=DATABASE()
             AND table_name IN ('users','login_sessions','exams','proctoring_evidence','student_registration_requests','account_otp_challenges','password_reset_tokens'))
        FROM information_schema.columns
        WHERE table_schema=DATABASE() AND table_name='exam_attempts' AND is_nullable='YES' AND
          ((column_name IN ('client_owner_hash','client_owner_ref') AND column_type='char(64)' AND collation_name='ascii_bin')
            OR (column_name='client_lease_until' AND column_type='datetime(3)'))") || return 1
    [[ $match == 1 ]] || return 1
    has_audio=$(sql "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='attempt_audio_plays'") || return 1
    schema=V15
    if [[ $has_audio != 0 ]]; then
        verify_audio_schema || return 1
        schema=V16
        match=$(sql "SELECT
          (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='exam_attempts' AND column_name='current_position' AND column_default='1' AND is_nullable='NO' AND column_type='int')+
          (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='exams' AND column_name='answer_release_mode' AND character_maximum_length=48)+
          (SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND table_name='exams' AND constraint_name='ck_exams_release_v17')+
          (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('exam_answer_publications','exam_question_explanations') AND engine='InnoDB')+
          (SELECT COUNT(*) FROM information_schema.key_column_usage WHERE table_schema=DATABASE() AND referenced_table_schema=DATABASE() AND referenced_column_name='id' AND
          ((table_name='exam_answer_publications' AND ((column_name='exam_id' AND referenced_table_name='exams') OR (column_name='published_by' AND referenced_table_name='users'))) OR
           (table_name='exam_question_explanations' AND column_name='exam_question_id' AND referenced_table_name='exam_questions')))") || return 1
        case $match in
            0) ;;
            8) schema=V17 ;;
            *) return 1 ;;
        esac
    fi
}

verify_audio_schema() {
    local match
    match=$(sql "
        SELECT
         (SELECT COUNT(*)=1 FROM information_schema.tables WHERE table_schema=DATABASE()
          AND table_name='attempt_audio_plays' AND engine='InnoDB') AND
         (SELECT COUNT(*)=11 FROM information_schema.columns WHERE table_schema=DATABASE()
          AND table_name='attempt_audio_plays' AND
           ((column_name='id' AND column_type='bigint' AND is_nullable='NO' AND extra='auto_increment')
            OR (column_name='attempt_id' AND column_type='bigint' AND is_nullable='NO')
            OR (column_name='audio_key' AND column_type='binary(32)' AND is_nullable='NO')
            OR (column_name IN ('request_id','play_token','recovery_id') AND column_type='char(36)'
                AND collation_name='ascii_bin' AND is_nullable=IF(column_name='recovery_id','YES','NO'))
            OR (column_name='session_ref' AND column_type='varchar(128)' AND collation_name='ascii_bin' AND is_nullable='NO')
            OR (column_name IN ('opened_at','touched_at','finished_at') AND column_type='datetime(3)'
                AND is_nullable=IF(column_name='finished_at','YES','NO'))
            OR (column_name='progress_ms' AND column_type='int' AND is_nullable='NO' AND column_default='0'))) AND
         (SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index)='id'
          FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='attempt_audio_plays'
          AND index_name='PRIMARY') AND
         (SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index)='attempt_id,audio_key,request_id'
          FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='attempt_audio_plays'
          AND index_name='uq_attempt_audio_request' AND non_unique=0) AND
         (SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index)='attempt_id,audio_key,id'
          FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='attempt_audio_plays'
          AND index_name='ix_attempt_audio_latest') AND
         (SELECT COUNT(*)=1 FROM information_schema.key_column_usage WHERE table_schema=DATABASE()
          AND table_name='attempt_audio_plays' AND constraint_name='fk_attempt_audio_attempt'
          AND column_name='attempt_id' AND referenced_table_schema=DATABASE()
          AND referenced_table_name='exam_attempts' AND referenced_column_name='id') AND
         (SELECT COUNT(*)=1 FROM information_schema.referential_constraints WHERE constraint_schema=DATABASE()
          AND table_name='attempt_audio_plays' AND constraint_name='fk_attempt_audio_attempt' AND delete_rule='CASCADE') AND
         (SELECT COUNT(*)=1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE()
          AND table_name='attempt_audio_plays' AND constraint_name='ck_attempt_audio_progress' AND enforced='YES')") || return 1
    [[ $match == 1 ]]
}

war_requires_v16() {
    python3 - "$1" <<'PY'
import sys
from zipfile import BadZipFile, ZipFile
try:
    with ZipFile(sys.argv[1]) as war:
        sys.exit(0 if "WEB-INF/classes/vn/edu/onlineexam/dao/AttemptAudioDao.class" in war.namelist() else 1)
except (OSError, BadZipFile):
    sys.exit(2)
PY
}

war_requires_v17() {
    python3 - "$1" <<'PY'
import sys, zipfile
try:
    with zipfile.ZipFile(sys.argv[1]) as war:
        sys.exit(0 if "WEB-INF/classes/vn/edu/onlineexam/dao/ReviewDao.class" in war.namelist() else 1)
except (OSError,zipfile.BadZipFile):
    sys.exit(2)
PY
}

release_schema_compatible() {
    local requirement
    war_requires_v17 "$1" && requirement=0 || requirement=$?
    case $requirement in
        0) [[ $schema == V17 ]]; return ;;
        1) ;;
        *) return 1 ;;
    esac
    if [[ $schema == V17 ]]; then
        # Older releases cannot enforce sequential navigation, even after a restart.
        [[ $(sql "SELECT COUNT(*) FROM exams WHERE
             COALESCE(JSON_VALUE(policy_snapshot_json,'$.experience.sequential' RETURNING UNSIGNED),0)=1 OR
             COALESCE(JSON_VALUE(policy_snapshot_json,'$.experience.review' RETURNING UNSIGNED),0)=1 OR
             answer_release_mode NOT IN ('NEVER','AFTER_CLOSE','MANUAL')") == 0 ]] || return 1
        war_requires_v16 "$1"
        return
    fi
    war_requires_v16 "$1" && requirement=0 || requirement=$?
    case $requirement in
        0) [[ $schema == V16 ]]; return ;;
        1) ;;
        *) return 1 ;;
    esac
    [[ $schema == V15 ]] || [[ $(sql "
        SELECT COUNT(*) FROM exams WHERE status='PUBLISHED' AND
        (COALESCE(JSON_VALUE(policy_snapshot_json,'$.experience.page_size' RETURNING UNSIGNED),0)>0
        OR COALESCE(JSON_VALUE(policy_snapshot_json,'$.experience.listen_limit' RETURNING UNSIGNED),0)>0
        OR COALESCE(JSON_VALUE(policy_snapshot_json,'$.experience.pause_allowed' RETURNING UNSIGNED),1)=0
        OR COALESCE(JSON_VALUE(policy_snapshot_json,'$.experience.seek_allowed' RETURNING UNSIGNED),1)=0
        OR COALESCE(JSON_VALUE(policy_snapshot_json,'$.experience.speed_allowed' RETURNING UNSIGNED),1)=0)") == 0 ]]
}

read_attempts() {
    local counts
    counts=$(sql "SELECT COUNT(*),COUNT(CASE WHEN deadline_at>UTC_TIMESTAMP(3) THEN 1 END)
                  FROM exam_attempts WHERE status='IN_PROGRESS'") || fail 'Could not query exam attempts.'
    IFS=$'\t' read -r pending_attempts active_attempts <<< "$counts"
    number "$pending_attempts" && number "$active_attempts" || fail 'Unexpected attempt count.'
    printf 'attempts_in_progress=%s active_before_deadline=%s\n' "$pending_attempts" "$active_attempts"
}
assert_idle() {
    read_attempts
    [[ $pending_attempts == 0 ]] || fail 'IN_PROGRESS attempts exist. No service stop is allowed.'
}
gate_call() { timeout 45 "$gate" "$@" >/dev/null 2>&1; }
gate_available() {
    [[ -f $gate && ! -L $gate && -x $gate ]] &&
        [[ $(stat -c '%u' "$gate") == 0 && $(stat -c '%a' "$gate") =~ ^(700|755)$ ]] &&
        gate_call check
}

disk_ok() {
    local size=$1 bytes archive_free app_free staging_free needs
    bytes=$(sql "SELECT COALESCE(SUM(data_length+index_length),0) FROM information_schema.tables WHERE table_schema=DATABASE()") || fail 'Could not size database.'
    number "$bytes" || fail 'Unexpected database size.'
    archive_free=$(df -PB1 -- "$(dirname "$backups")" | awk 'NR==2{print $4}')
    app_free=$(df -PB1 -- "$webapps" | awk 'NR==2{print $4}')
    staging_free=$(df -PB1 -- /tmp | awk 'NR==2{print $4}')
    number "$archive_free" && number "$app_free" && number "$staging_free" || fail 'Could not read filesystem capacity.'
    needs=$((2*bytes+4*size+134217728))
    printf 'disk_available_bytes backup=%s app=%s staging=%s conservative_backup_budget=%s\n' "$archive_free" "$app_free" "$staging_free" "$needs"
    (( archive_free >= needs && app_free >= 4*size+134217728 && staging_free >= size+16777216 )) || fail 'Insufficient free disk space.'
}

topology_ok() {
    local mode=${1:-running} pid
    pid=$(systemctl show "$tomcat" -p MainPID --value) || return 1
    python3 - "$pid" "$catalina" "$server_xml" "$webapps" "$mode" <<'PY'
import os
import sys
import xml.etree.ElementTree as ET
pid, base, config, appbase, mode = sys.argv[1:]
try:
    if int(pid) > 0:
        data = open(f"/proc/{int(pid)}/cmdline", "rb").read().split(b"\0")
        assert ("-Dcatalina.base=" + base).encode() in data
    else:
        assert mode == "configured"
    services = ET.parse(config).getroot().findall("Service")
    assert len(services) == 1
    engine = services[0].find("Engine")
    assert engine is not None and len(engine.findall("Host")) == 1
    host = engine.find("Host")
    assert "xmlBase" not in host.attrib
    assert os.path.realpath(os.path.join(base, host.get("appBase", "webapps"))) == appbase
    assert not any(c.tag == "Context" for c in host)
    assert not os.path.lexists(os.path.join(base, "conf", engine.get("name"), host.get("name"), "online-exam.xml"))
    port = [c for c in services[0].findall("Connector") if c.get("port") == "8080"]
    assert len(port) == 1 and port[0].get("address") == "127.0.0.1"
except (AssertionError, OSError, TypeError, ValueError, ET.ParseError):
    raise SystemExit(1)
PY
}

check_lock_platform() {
    # Verify exclusive lock behavior on an anonymous inode. This does not touch the deployment lock.
    python3 - <<'PY'
import os
import subprocess

owner = os.memfd_create("online-exam-lock-probe")
peer = os.open(f"/proc/self/fd/{owner}", os.O_RDWR)
def lock(fd):
    return subprocess.run(["flock", "-n", str(fd)], pass_fds=(fd,)).returncode
assert lock(owner) == 0 and lock(peer) == 1
os.close(owner)
assert lock(peer) == 0
PY
}

preflight() {
    local size=$1 current_sha
    systemctl is-active --quiet "$tomcat" && systemctl is-active --quiet caddy || fail 'Tomcat and Caddy must be active.'
    [[ -f $war && ! -L $war && -s $war && -r $env_file && -r $server_xml && -r $caddy_file ]] ||
        fail 'Expected WAR or Production config is missing.'
    schema_ok || fail 'Could not verify the V15/V16/V17 schema footprint over the local MySQL socket.'
    current_sha=$(sha "$war")
    printf 'schema_footprint=%s deployed_war_sha256=%s\n' "$schema" "$current_sha"
    read_attempts
    disk_ok "$size"
    check_release "$current_sha" read-only || fail 'Baseline HTTPS, runtime asset or endpoint check failed.'
    printf 'baseline_https=200 served_assets=verified evidence_directory=%s\n' "$([[ -d $evidence ]] && echo present || echo missing)"
    check_lock_platform 2>/dev/null || fail 'Exclusive flock could not be verified.'
    printf 'flock_contention_probe=pass\n'
}

switch_precheck() {
    topology_ok || fail 'Unexpected running Tomcat topology or context override.'
    [[ $(stat -c '%d' "$catalina") == "$(stat -c '%d' "$webapps")" ]] || fail 'WAR and swap workspace must share one filesystem.'
    assert_idle
    gate_available || fail 'Verified admission gate is unavailable.'
    gate_call open || fail 'Admission is closed by another run. Check status and recover that run first.'
}

operation_lock() {
    if [[ ! -e $backups && ! -L $backups ]]; then
        mkdir -m 700 -- "$backups" || [[ -d $backups ]] || fail 'Could not create backup directory.'
    fi
    [[ ! -L $backups && $(stat -c '%u:%a' "$backups") == 0:700 ]] || fail 'Backup directory must be root-owned mode 0700.'
    exec {lock_fd}>"$backups/.operation.lock"
    flock -n "$lock_fd" || fail 'Another backup, deploy or rollback holds the operation lock.'
}

write_backup() {
    local parent=${1:-$backups} mode=${2:-deployment}
    local -a dump_target=("$db") manifest=(online-exam.war production.env Caddyfile server.xml database.sql.gz schema)
    if [[ $mode == scheduled ]]; then
        dump_target=(--databases online_exam_admission_ops "$db")
        manifest+=(runtime-config.tar.gz versions)
        gate_available || return 1
    fi
    backup_path=$parent/$run
    mkdir -m 700 -- "$backup_path" || return 1
    install -m 600 -- "$war" "$backup_path/online-exam.war" &&
        install -m 600 -- "$env_file" "$backup_path/production.env" &&
        install -m 600 -- "$caddy_file" "$backup_path/Caddyfile" &&
        install -m 600 -- "$server_xml" "$backup_path/server.xml" || return 1
    # Single transaction requires transactional tables for a consistent application backup.
    [[ $(sql "SELECT COUNT(*) FROM information_schema.tables WHERE
        (table_schema=DATABASE() OR ('$mode'='scheduled' AND table_schema='online_exam_admission_ops'))
        AND table_type='BASE TABLE' AND engine<>'InnoDB'") == 0 ]] || return 1
    mysqldump --protocol=socket --single-transaction --quick --no-tablespaces --set-gtid-purged=OFF \
        --routines --events "${dump_target[@]}" 2>/dev/null | gzip >"$backup_path/database.sql.gz" || return 1
    gzip -t "$backup_path/database.sql.gz" &&
        gzip -dc "$backup_path/database.sql.gz" | tail -n 12 | grep '^-- Dump completed' >/dev/null || return 1
    printf '%s\n' "$schema" >"$backup_path/schema" || return 1
    if [[ $mode == scheduled ]]; then
        local path
        local -a config=("${gate#/}")
        for path in etc/systemd/system/tomcat10.service.d etc/caddy/online-exam-admission.caddy \
                    etc/online-exam/duckdns.token etc/online-exam/backup-recipient.asc; do
            if [[ -e /$path ]]; then config+=("$path"); fi
        done
        tar -C / -czf "$backup_path/runtime-config.tar.gz" "${config[@]}" || return 1
        { date -u +'%FT%TZ' && sql 'SELECT VERSION()' && sha "$backup_path/online-exam.war"; } >"$backup_path/versions" || return 1
    fi
    (cd "$backup_path" && sha256sum "${manifest[@]}" > SHA256SUMS &&
        sha256sum -c --status SHA256SUMS && mv -T SHA256SUMS VERIFIED.sha256) || return 1
    printf 'backup_verified=%s\n' "$run"
}

validate_backup() {
    valid_id "$1" || fail 'Invalid backup ID.'
    rollback_path=$backups/$1
    [[ -d $rollback_path && ! -L $rollback_path && $(stat -c '%u:%a' "$rollback_path") == 0:700 &&
       -f $rollback_path/VERIFIED.sha256 && -f $rollback_path/schema ]] ||
        fail 'Backup has no verified manifest.'
    (cd "$rollback_path" && sha256sum -c --status VERIFIED.sha256) || fail 'Backup verification failed.'
    case $(cat "$rollback_path/schema") in
        V15|V16|V17) ;;
        *) fail 'Backup is outside the supported V15/V16/V17 schema range.' ;;
    esac
    schema_ok && release_schema_compatible "$rollback_path/online-exam.war" || fail 'Backup WAR is incompatible with the current schema or published policies.'
}

check_release() {
    local expected=$1 mode=${2:-readiness}
    [[ $(sha "$war") == "$expected" ]] || return 1
    timeout 22 python3 - "$war" "$expanded" "$public_host" "$mode" <<'PY'
import hashlib
import http.cookiejar
import pathlib
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zipfile

class Direct(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_):
        return None

def expect(opener, url, code, data=None):
    try:
        response = opener.open(url, data, timeout=5)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        if response.status != code:
            raise ValueError("HTTP status mismatch")
        return response.read(8 * 1024 * 1024)

try:
    archive, expanded, host, mode = sys.argv[1:]
    local = "http://127.0.0.1:8080/online-exam"
    public = f"https://{host}/online-exam"
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), Direct(),
                                         urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    with zipfile.ZipFile(archive) as release:
        assets = ["assets/css/app.css", "assets/js/webcam.js"]
        if "WEB-INF/classes/vn/edu/onlineexam/dao/AttemptAudioDao.class" in release.namelist():
            assets += ["assets/js/attempt-audio.js", "assets/js/attempt-navigator.js", "assets/js/exam-experience.js"]
        if "WEB-INF/classes/vn/edu/onlineexam/dao/ReviewDao.class" in release.namelist():
            assets += ["assets/js/attempt.js","assets/js/question-media.js"]
        for name in assets:
            expected = hashlib.sha256(release.read(name)).digest()
            for origin in (local, public):
                assert hashlib.sha256(expect(opener, f"{origin}/{name}?deploy={expected.hex()[:16]}", 200)).digest() == expected
        root = pathlib.Path(expanded)
        if root.exists():
            for item in release.infolist():
                if not item.is_dir():
                    path = root / item.filename
                    with path.open("rb") as file:
                        assert hashlib.file_digest(file, "sha256").digest() == hashlib.sha256(release.read(item)).digest()
    expect(opener, local + "/student/proctoring/heartbeat", 405)
    expect(opener, public + "/teacher/proctoring/dashboard", 302)
    login = expect(opener, public + "/login", 200)
    token = re.search(rb'name="csrf"\s+value="([a-f0-9-]{36})"', login)
    if token is None:
        raise ValueError("Login form is missing")
    if mode == "read-only":
        raise SystemExit(0)
    # A valid form submission to a fresh nonexistent account traverses the app JDBC path.
    form = urllib.parse.urlencode({"csrf": token[1].decode(), "email": f"deploy-{uuid.uuid4()}@example.invalid",
                                   "password": uuid.uuid4().hex}).encode()
    expect(opener, public + "/login", 401, form)
except Exception:
    raise SystemExit(1)
PY
}

ready_release() {
    local expected=$1 previous=$2 current deadline=$((SECONDS+90))
    while (( SECONDS < deadline )); do
        current=$(systemctl show "$tomcat" -p InvocationID --value) || return 1
        if [[ $current =~ ^[a-f0-9]{32}$ && $current != 00000000000000000000000000000000 && $current != "$previous" ]] &&
            systemctl is-active --quiet "$tomcat" && topology_ok && check_release "$expected"; then
            printf 'ready_invocation=%s verified_war_sha256=%s https_login=200 app_db_probe=401\n' "$current" "$expected"
            return 0
        fi
        sleep 4
    done
    return 1
}

replace_war() {
    local candidate=$1 expected=$2 parking=$3
    install -m 644 -- "$candidate" "$scratch/next.war" &&
        [[ $(sha "$scratch/next.war") == "$expected" ]] || return 1
    if [[ -e $expanded || -L $expanded ]]; then
        [[ -d $expanded && ! -L $expanded ]] && mv -T -- "$expanded" "$scratch/$parking" || return 1
    fi
    mv -Tf -- "$scratch/next.war" "$war"
}

finish_operation() {
    local rc=$?
    trap - EXIT
    trap '' HUP INT TERM PIPE
    local result=$outcome final_sha=unknown
    if [[ $restore == 1 ]]; then
        result=recovery-required
        if schema_ok && gate_call held "$run" && (assert_idle) &&
            [[ $(sha "$backup_path/online-exam.war") == "$original_sha" ]] &&
            release_schema_compatible "$backup_path/online-exam.war" &&
            systemctl stop "$tomcat" >/dev/null 2>&1 &&
            replace_war "$backup_path/online-exam.war" "$original_sha" failed-expanded &&
            systemctl start "$tomcat" >/dev/null 2>&1 && ready_release "$original_sha" "$previous_invocation" &&
            release_schema_compatible "$war"; then
            result=auto-rollback
        else
            printf 'RECOVERY REQUIRED. Admission remains closed. Recovery backup %s\n' "$run" >&2
        fi
        rc=1
    fi
    if [[ $gate_requested == 1 && $result != recovery-required ]]; then
        if ! gate_call release "$run"; then
            printf 'RECOVERY REQUIRED. Gate release must be checked for %s\n' "$run" >&2
            result=gate-release-failed
            rc=1
        fi
    fi
    if [[ -n $scratch && $result != recovery-required ]]; then
        rm -rf -- "$scratch" || rc=1
    fi
    if [[ -n ${stage_user:-} ]]; then
        runuser -u "$stage_user" -- rm -f -- "$candidate" "${candidate%/*}/migration.sql" &&
            runuser -u "$stage_user" -- rmdir -- "${candidate%/*}" ||
            printf 'Staging cleanup needs checking for %s\n' "$run" >&2
    fi
    if [[ -f $war && ! -L $war ]]; then final_sha=$(sha "$war") || final_sha=unknown; fi
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$(date -u +%FT%TZ)" "$action" "$run" "$schema" "${requested_sha:-none}" "$final_sha" "${backup_path##*/}" "$result" >>"$backups/history.tsv" || rc=1
    local summary
    printf -v summary 'operation=%s run=%s backup=%s result=%s' "$action" "$run" "${backup_path##*/}" "$result"
    printf '%s\n' "$summary"
    # The SSH reader may have gone away. Recovery and the audit log above
    # are complete independently of whether the operator receives the summary.
    printf '%s\n' "$summary" >&"$report_fd" 2>/dev/null || true
    if [[ -n ${failure_reason:-} ]]; then
        printf 'reason=%s\n' "$failure_reason" >&"$report_fd" 2>/dev/null || true
    fi
    exit "$rc"
}

begin_operation() {
    operation_lock
    run=$(new_id) && valid_id "$run" || fail 'Could not allocate a unique run ID.'
    scratch= backup_path= requested_sha= original_sha= previous_invocation=
    restore=0 gate_requested=0 outcome=failed
    exec {report_fd}>&1
    exec >"$backups/run-$run.log" 2>&1
    trap finish_operation EXIT
    trap 'exit 130' INT
    trap 'exit 143' TERM
    trap 'exit 129' HUP
    trap 'exit 141' PIPE
}

switch_release() {
    local before=V15 after=V16
    if [[ $action == deploy-v17 ]]; then before=V16; after=V17; fi
    local candidate=$1 migration=${3:-} migration_sha=${4:-} baseline_sha=${5:-}
    requested_sha=$2
    preflight "$(stat -c '%s' "$candidate")"
    switch_precheck
    scratch=$(mktemp -d "$catalina/.online-exam-swap.XXXXXXXX")
    # Copy the SSH-writable source into a root-private directory before verifying or deploying it.
    if [[ -n ${stage_user:-} ]]; then
        runuser -u "$stage_user" -- cat -- "$candidate" >"$scratch/verified.war"
    else
        install -m 600 -- "$candidate" "$scratch/verified.war"
    fi
    [[ $(sha "$scratch/verified.war") == "$requested_sha" ]] || fail 'Remote staged SHA-256 mismatch.'
    python3 -m zipfile -t "$scratch/verified.war" >/dev/null 2>&1 || fail 'Staged WAR ZIP verification failed.'
    original_sha=$(sha "$war")
    if [[ -n $migration ]]; then
        [[ $schema == "$before" && $original_sha == "$baseline_sha" ]] ||
            fail 'Migration requires the verified baseline WAR and schema.'
        war_requires_v16 "$scratch/verified.war" || fail 'Migration requires a V16 WAR.'
        if [[ $after == V17 ]]; then
            war_requires_v17 "$scratch/verified.war" || fail 'Expected V17 WAR.'
            [[ $migration_sha == edd83ce2348f435d32bc6f3b89d4c3e7895d255442f6a27182184a8913d227f5 ]] || fail 'Unexpected V17 migration.'
        fi
        if [[ $after == V16 ]]; then
            [[ $migration_sha == b9597583a7ebc882380787926bf603497b14d67dfeef81b130248ceec1554590 ]] || fail 'Unexpected V16 migration.'
        fi
        runuser -u "$stage_user" -- cat -- "$migration" >"$scratch/migration.sql"
        [[ $(sha "$scratch/migration.sql") == "$migration_sha" ]] || fail 'Migration SHA-256 mismatch.'
    else
        release_schema_compatible "$scratch/verified.war" || fail 'WAR is incompatible with the current schema or published policies.'
    fi
    previous_invocation=$(systemctl show "$tomcat" -p InvocationID --value)
    gate_requested=1
    gate_call acquire "$run" && gate_call held "$run" || fail 'Admission gate did not confirm closure and drain.'
    assert_idle
    write_backup || fail 'Backup failed. Tomcat is still running.'
    [[ $(sha "$backup_path/online-exam.war") == "$original_sha" && $(sha "$war") == "$original_sha" ]] ||
        fail 'Current WAR changed during backup.'
    schema_ok || fail 'Schema changed after backup.'
    gate_call held "$run" || fail 'Admission gate was lost.'
    assert_idle
    if [[ -n $migration ]]; then
        [[ $schema == "$before" ]] || fail 'Schema changed before migration.'
        outcome=recovery-required
        timeout 35 mysql "${mysql_options[@]}" --init-command='SET SESSION lock_wait_timeout=15' "$db" <"$scratch/migration.sql" ||
            fail 'Migration DDL did not complete. Verify schema before recovering admission.'
        schema_ok && [[ $schema == "$after" ]] || fail 'Applied schema failed verification.'
        release_schema_compatible "$war" || fail 'The baseline cannot safely serve the current published policies.'
        printf 'migration=%s verified=true\n' "$after"
        outcome=failed
        gate_call held "$run" || fail 'Admission gate was lost after migration.'
        assert_idle
    fi
    release_schema_compatible "$scratch/verified.war" || fail 'Candidate failed the post-backup schema check.'
    restore=1
    systemctl stop "$tomcat" >/dev/null 2>&1 || fail 'Tomcat stop failed.'
    replace_war "$scratch/verified.war" "$requested_sha" previous-expanded || fail 'WAR swap failed.'
    systemctl start "$tomcat" >/dev/null 2>&1 || fail 'Tomcat start failed.'
    ready_release "$requested_sha" "$previous_invocation" || fail 'New release failed readiness.'
    restore=0
    outcome=success
}

recover_gate() {
    local owner=$1 expected=$2 mode=$3 invocation
    begin_operation
    outcome=recovery-required
    requested_sha=$expected
    gate_available && gate_call held "$owner" || fail 'Current closed gate is not owned by the supplied run.'
    schema_ok || fail 'Could not confirm schema compatibility.'
    if [[ $mode == restore-backup ]]; then
        validate_backup "$owner"
        [[ $(sha "$rollback_path/online-exam.war") == "$expected" &&
           $(sha "$rollback_path/server.xml") == "$(sha "$server_xml")" ]] ||
            fail 'Recovery SHA or Tomcat config does not match the verified backup.'
        topology_ok configured || fail 'Unexpected Tomcat topology.'
        [[ $(stat -c '%d' "$catalina") == "$(stat -c '%d' "$webapps")" ]] || fail 'Recovery requires one filesystem.'
        disk_ok "$(stat -c '%s' "$rollback_path/online-exam.war")"
        backup_path=$rollback_path
        scratch=$(mktemp -d "$catalina/.online-exam-swap.XXXXXXXX")
        invocation=$(systemctl show "$tomcat" -p InvocationID --value)
        gate_call held "$owner" || fail 'Recovery gate ownership changed.'
        assert_idle
        systemctl stop "$tomcat" >/dev/null 2>&1 || fail 'Recovery Tomcat stop failed.'
        replace_war "$rollback_path/online-exam.war" "$expected" recovery-expanded || fail 'Recovery WAR swap failed.'
        systemctl start "$tomcat" >/dev/null 2>&1 || fail 'Recovery Tomcat start failed.'
        ready_release "$expected" "$invocation" || fail 'Recovery WAR failed readiness. Gate remains closed.'
    else
        systemctl is-active --quiet "$tomcat" && topology_ok && release_schema_compatible "$war" && check_release "$expected" ||
            fail 'Current WAR failed readiness. Gate remains closed.'
    fi
    gate_call release "$owner" || fail 'Gate release could not be verified.'
    outcome=success
    printf 'admission_reopened owner=%s\n' "$owner"
}

report_status() {
    local unit value
    for unit in "$tomcat" caddy mysql; do
        value=$(systemctl is-active "$unit") || true
        printf 'service=%s state=%s\n' "$unit" "$value"
    done
    if gate_available; then
        timeout 20 "$gate" status || true
    else
        printf 'admission_gate=BLOCKED\n'
    fi
    printf 'mysql_version='
    sql 'SELECT VERSION()' || fail 'Local socket login failed.'
    preflight "$(stat -c '%s' "$war")"
    if [[ -f $backups/history.tsv ]]; then tail -n 10 "$backups/history.tsv"; fi
}

main() {
    [[ $EUID == 0 ]] || fail 'Non-interactive sudo is required.'
    [[ $# -ge 2 ]] || fail 'Missing action or public hostname.'
    action=$1 public_host=$2
    shift 2
    [[ $public_host =~ ^[a-zA-Z0-9][a-zA-Z0-9.-]+$ ]] || fail 'Invalid public hostname.'
    case "$action" in
        status) report_status ;;
        logs)
            [[ $# == 1 ]] && number "$1" && (( 1<=10#$1 && 10#$1<=1440 )) || fail 'Invalid log time window.'
            # Count structured priority fields. Never print raw messages or HTTP request data.
            for unit in "$tomcat" caddy mysql; do
                for level in err warning; do
                    count=$(journalctl -q -u "$unit" -p "$level" --since "$1 minutes ago" -o json --no-pager | wc -l)
                    printf 'journal unit=%s priority_at_most=%s entries=%s minutes=%s\n' "$unit" "$level" "$count" "$1"
                done
            done ;;
        backup-plan|backup)
            size=$(stat -c '%s' "$war")
            preflight "$size"
            if [[ $action == backup ]]; then
                begin_operation
                preflight "$size"
                write_backup || fail 'Backup failed or is incomplete.'
                outcome=success
            else
                printf 'dry_run=backup plan_ready=true\n'
            fi ;;
        deploy-plan|deploy-check)
            [[ $# == 1 ]] && number "$1" || fail 'Invalid artifact size.'
            preflight "$1"
            switch_precheck
            printf 'preflight=%s ready=true\n' "$action" ;;
        deploy-v16-plan|deploy-v16-check|deploy-v17-plan|deploy-v17-check)
            [[ $# == 2 && $2 =~ ^[a-f0-9]{64}$ ]] && number "$1" || fail 'Invalid artifact size or baseline SHA-256.'
            preflight "$1"
            switch_precheck
            local baseline=V15
            if [[ $action == deploy-v17-* ]]; then baseline=V16; fi
            [[ $schema == "$baseline" && $(sha "$war") == "$2" ]] || fail 'Current deployment does not match the verified migration baseline.'
            printf 'preflight=%s ready=true baseline_sha256=%s\n' "$action" "$2" ;;
        deploy|deploy-v16|deploy-v17)
            local migration= migration_sha= baseline_sha=
            if [[ $action == deploy-v16 || $action == deploy-v17 ]]; then
                [[ $# == 5 && $4 =~ ^[a-f0-9]{64}$ && $5 =~ ^[a-f0-9]{64}$ ]] || fail 'Invalid migration or baseline SHA-256.'
                migration=/tmp/online-exam-upload-$1/migration.sql
                migration_sha=$4 baseline_sha=$5
            elif [[ $# != 3 ]]; then
                fail 'Invalid staged artifact.'
            fi
            [[ $1 =~ ^[a-f0-9]{32}$ && $2 =~ ^[a-f0-9]{64}$ ]] && number "$3" || fail 'Invalid staged artifact.'
            candidate=/tmp/online-exam-upload-$1/release.war
            [[ -f $candidate && ! -L $candidate && $(stat -c '%s' "$candidate") == "$3" ]] || fail 'Staged WAR is missing or incomplete.'
            [[ -z $migration || ( -f $migration && ! -L $migration && -s $migration ) ]] || fail 'Staged migration is missing.'
            stage_user=${SUDO_USER:-}
            [[ $stage_user =~ ^[a-z][a-z0-9_-]*$ && $stage_user != root ]] || fail 'WAR upload requires an unprivileged SSH user.'
            begin_operation
            switch_release "$candidate" "$2" "$migration" "$migration_sha" "$baseline_sha" ;;
        rollback-plan|rollback)
            [[ $# == 1 ]] || fail 'Specify a backup ID.'
            if [[ $action == rollback ]]; then begin_operation; fi
            validate_backup "$1"
            candidate=$rollback_path/online-exam.war
            if [[ $action == rollback ]]; then
                switch_release "$candidate" "$(sha "$candidate")"
            else
                preflight "$(stat -c '%s' "$candidate")"
                switch_precheck
                printf 'dry_run=rollback backup=%s target_sha256=%s\n' "$1" "$(sha "$candidate")"
            fi ;;
        gate-recover)
            [[ $# == 3 && $2 =~ ^[a-f0-9]{64}$ && ( $3 == reopen || $3 == restore-backup ) ]] &&
                valid_id "$1" || fail 'Invalid recovery owner, SHA or mode.'
            recover_gate "$1" "$2" "$3" ;;
        *) fail 'Unknown action.' ;;
    esac
}

if [[ ${BASH_SOURCE[0]:-$0} == "$0" ]]; then main "$@"; fi
