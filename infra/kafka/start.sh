#!/usr/bin/env bash
# Kafka container command (design D6): start the broker, apply the ACL table as admin, then touch the ready marker
# the healthcheck waits for. The broker has no volume, so the ACLs are created on every start.
# No `set -e`: a failed `wait` on a signalled child must not end the script before the broker has stopped.
set -u
READY=/tmp/erp-kafka-ready
CONF=/tmp/admin.properties
BOOT=localhost:19092

# the container filesystem survives stop/start: drop the old marker or the healthcheck passes before the ACLs are back
rm -f "$READY"
umask 077
cat > "$CONF" <<PROPS
security.protocol=SASL_PLAINTEXT
sasl.mechanism=PLAIN
sasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username="admin" password="${KAFKA_ADMIN_PASSWORD}";
PROPS

/etc/kafka/docker/run &
pid=$!
trap 'kill -TERM "$pid" 2>/dev/null' TERM INT

stop_broker() { kill -TERM "$pid" 2>/dev/null; wait "$pid"; exit 1; }

until /opt/kafka/bin/kafka-broker-api-versions.sh --bootstrap-server "$BOOT" --command-config "$CONF" >/dev/null 2>&1; do
  kill -0 "$pid" 2>/dev/null || { wait "$pid"; exit $?; }
  sleep 1
done

acl() { /opt/kafka/bin/kafka-acls.sh --bootstrap-server "$BOOT" --command-config "$CONF" --add --force "$@" >/dev/null || stop_broker; }

# principal|group|write topics|read topics|declared topics (Create, Describe). Same table as the local-environment spec.
while IFS='|' read -r user group write read declared; do
  p=(--allow-principal "User:$user")
  w=(); for t in $write; do w+=(--topic "$t"); done
  r=(); for t in $read; do r+=(--topic "$t"); done
  d=(); for t in $declared; do d+=(--topic "$t"); done
  acl "${p[@]}" --producer "${w[@]}"
  acl "${p[@]}" --consumer "${r[@]}" --group "$group"
  acl "${p[@]}" --operation Create --operation Describe "${d[@]}"
done <<'TABLE'
fleet|fleet-service|fleet.vehicle-events|fleet.vehicle-commands|fleet.vehicle-commands fleet.vehicle-events
contract|contract-service|fleet.vehicle-commands contract.contract-events|fleet.vehicle-events billing.billing-events|fleet.vehicle-commands fleet.vehicle-events contract.contract-events billing.billing-events
billing|billing-service|billing.billing-events|contract.contract-events|contract.contract-events billing.billing-events
TABLE

touch "$READY"

# first wait returns early when a trapped signal arrives, the second collects the real exit code
wait "$pid"; rc=$?
if kill -0 "$pid" 2>/dev/null; then wait "$pid"; rc=$?; fi
exit "$rc"
