#!/usr/bin/env bash
# Install on EC2 at /usr/local/sbin/online-exam-admission-gate, root:root 0700.
set -euo pipefail
export LC_ALL=C
db=online_exam_prod

query() {
    mysql --protocol=socket --batch --skip-column-names --connect-timeout=5 "$db" -e "$1"
}

check_definition() {
    [[ $(query "
        SELECT COUNT(*) FROM information_schema.triggers
        WHERE trigger_schema=DATABASE() AND event_object_schema=DATABASE()
          AND event_object_table='exam_attempts' AND event_manipulation='INSERT'
          AND action_timing='BEFORE' AND trigger_name='ops_exam_admission_before_insert'
          AND definer=CURRENT_USER()
          AND LOWER(REGEXP_REPLACE(action_statement,'[[:space:]]+',''))=
              CONCAT('begindeclareblockedtinyintdefault1;selectgate_ownerisnotnullintoblockedfromonline_exam_admission_ops.ops_exam_admission_gatewheresingleton=1forshare;ifblocked<>0thensignalsqlstate',
                     CHAR(39),'45000',CHAR(39),'setmysql_errno=30001,message_text=',CHAR(39),'online_exam_admission_closed',CHAR(39),';endif;end')
          AND (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='online_exam_admission_ops'
               AND table_name='ops_exam_admission_gate' AND engine='InnoDB')=1
          AND (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='online_exam_admission_ops'
               AND table_name='ops_exam_admission_gate' AND index_name='PRIMARY')=1
          AND (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='online_exam_admission_ops'
               AND table_name='ops_exam_admission_gate' AND index_name='PRIMARY' AND column_name='singleton')=1
          AND (SELECT COUNT(*) FROM online_exam_admission_ops.ops_exam_admission_gate WHERE singleton=1)=1") == 1 ]]
}

operation=${1:-}
owner=${2:-}
[[ $EUID == 0 ]] || exit 1
case "$operation" in
    check|open|status) [[ $# == 1 ]] || exit 2 ;;
    acquire|held|release)
        [[ $# == 2 && $owner =~ ^[0-9]{8}T[0-9]{6}Z-[a-f0-9]{32}$ ]] || exit 2 ;;
    *) exit 2 ;;
esac
check_definition || { echo 'Admission trigger or singleton is missing or unexpected.' >&2; exit 1; }
case "$operation" in
    check) echo 'admission_definition=verified' ;;
    open) [[ $(query 'SELECT gate_owner IS NULL FROM online_exam_admission_ops.ops_exam_admission_gate WHERE singleton=1') == 1 ]] ;;
    status)
        query "SELECT IF(gate_owner IS NULL,'admission=open',
            CONCAT('admission=closed owner=',gate_owner,' closed_utc=',closed_at))
            FROM online_exam_admission_ops.ops_exam_admission_gate WHERE singleton=1" ;;
    held) [[ $(query "SELECT gate_owner='$owner' FROM online_exam_admission_ops.ops_exam_admission_gate WHERE singleton=1") == 1 ]] ;;
    acquire)
        # UPDATE takes an exclusive lock after every shared lock held by an
        # admitted INSERT transaction is released. The commit closes admission.
        [[ $(query "SET SESSION innodb_lock_wait_timeout=12; SET autocommit=1;
          UPDATE online_exam_admission_ops.ops_exam_admission_gate SET gate_owner='$owner',closed_at=UTC_TIMESTAMP(3)
            WHERE singleton=1 AND gate_owner IS NULL;
          SELECT gate_owner='$owner' FROM online_exam_admission_ops.ops_exam_admission_gate WHERE singleton=1") == 1 ]] ;;
    release)
        [[ $(query "SET SESSION innodb_lock_wait_timeout=12; SET autocommit=1;
          UPDATE online_exam_admission_ops.ops_exam_admission_gate SET gate_owner=NULL,closed_at=NULL
            WHERE singleton=1 AND gate_owner='$owner';
          SELECT gate_owner IS NULL FROM online_exam_admission_ops.ops_exam_admission_gate WHERE singleton=1") == 1 ]] ;;
esac
