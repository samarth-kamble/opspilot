#!/bin/sh
set -eu

topic=${ALERT_LIFECYCLE_TOPIC:-opspilot.alert.lifecycle.v1}
partitions=${ALERT_LIFECYCLE_PARTITIONS:-3}
replicas=${ALERT_LIFECYCLE_REPLICAS:-1}
retention=${ALERT_LIFECYCLE_RETENTION_MS:-604800000}
dlt=${ALERT_LIFECYCLE_DLT_TOPIC:-$topic.dlt}
dlt_retention=${ALERT_LIFECYCLE_DLT_RETENTION_MS:-1209600000}
isr=${ALERT_LIFECYCLE_MIN_ISR:-1}
bootstrap=${KAFKA_ADMIN_BOOTSTRAP_SERVERS:-kafka:29092}

if [ "${1:-}" != --inside ]; then
    exec docker compose exec -T -e "KAFKA_ADMIN_BOOTSTRAP_SERVERS=$bootstrap" \
        -e "ALERT_LIFECYCLE_TOPIC=$topic" -e "ALERT_LIFECYCLE_PARTITIONS=$partitions" \
        -e "ALERT_LIFECYCLE_REPLICAS=$replicas" -e "ALERT_LIFECYCLE_RETENTION_MS=$retention" \
        -e "ALERT_LIFECYCLE_DLT_TOPIC=$dlt" -e "ALERT_LIFECYCLE_DLT_RETENTION_MS=$dlt_retention" \
        -e "ALERT_LIFECYCLE_MIN_ISR=$isr" kafka sh -s -- --inside < "$0"
fi

topics() {
    /opt/kafka/bin/kafka-topics.sh --bootstrap-server "$bootstrap" "$@"
}

[ "$topic" != "$dlt" ] || exit 2

provision() {
    topic=$1
    retention=$2
    case "$topic" in
        [!a-zA-Z0-9]*|*[!a-zA-Z0-9._-]*) exit 2 ;;
    esac
    for value in "$partitions" "$replicas" "$retention" "$isr"; do
        case "$value" in 0*|*[!0-9]*) exit 2 ;; esac
    done
    [ "$isr" -le "$replicas" ] || exit 2

    topics --create --if-not-exists --topic "$topic" --partitions "$partitions" \
        --replication-factor "$replicas" --config cleanup.policy=delete \
        --config "retention.ms=$retention" --config "min.insync.replicas=$isr"

    # Describe takes a regular expression.
    pattern=$(printf '%s' "$topic" | sed 's/[.]/[.]/g')
    description=$(topics --describe --topic "$pattern")
    printf '%s\n' "$description"
    for setting in "PartitionCount: $partitions" "ReplicationFactor: $replicas" \
        "cleanup.policy=delete" "retention.ms=$retention" "min.insync.replicas=$isr"; do
        printf '%s\n' "$description" | tr ',\t' '\n\n' | sed 's/^Configs: //' | grep -Fxq "$setting" || {
            echo "Expected $setting. Check topic configuration manually." >&2
            exit 1
        }
    done
}

provision "$topic" "$retention"
provision "$dlt" "$dlt_retention"
