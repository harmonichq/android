#!/usr/bin/env bash
# Runs the records server's image with the limits it has at his home, pairs a made-up phone and a made-up Claude, and has each do its part.
#   harmonic-server/try-image.sh IMAGE
set -euo pipefail
image=$1
name=harmonic-records-try
at=http://127.0.0.1:18093
answer=$(mktemp)
trap 'rm -f "$answer"; docker rm -f "$name" >/dev/null 2>&1 || true; docker volume rm "$name" >/dev/null 2>&1 || true' EXIT

docker run -d --name "$name" --read-only --cap-drop ALL --security-opt no-new-privileges:true --tmpfs /tmp:exec,mode=1777,size=64m \
  --memory 512m --pids-limit 128 -v "$name:/data" -p 127.0.0.1:18093:8080 -e RECORDS_ADDRESS=https://records.example.com "$image" >/dev/null
for _ in $(seq 60); do
  health=$(docker inspect -f '{{.State.Health.Status}}' "$name")
  [ "$health" = healthy ] && break
  sleep 1
done
[ "$health" = healthy ] || { docker logs "$name"; echo "not healthy: $health"; exit 1; }

phone=$(docker exec "$name" records pair --text | cut -d' ' -f3)
claude=$(docker exec "$name" records claude | sed 's/.*Bearer \(.*\)"$/\1/')
docker exec "$name" records pair | grep -q 'Scan code' # a code is drawn, which ends the key before it
ask() { curl -sS -o "$answer" -w '%{http_code}' -H "Authorization: Bearer $1" -d "$3" "$at$2"; }

reading='{"format":1,"parts":{"cgm_readings/2026-05-25":["[\"2026-05-25 11:55:00\",123.0,\"EGV\"]"]}}'
[ "$(ask "$phone" /v1/parts "$reading")" = 401 ]
phone=$(docker exec "$name" records pair --text | cut -d' ' -f3)
[ "$(ask "$phone" /v1/parts "$reading")" = 200 ]
status='{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"status","arguments":{}}}'
[ "$(ask "$phone" /mcp "$status")" = 401 ]
[ "$(ask "$claude" /mcp "$status")" = 200 ]
grep -q 123.0 "$answer"

# What was kept outlives the container's process.
docker restart "$name" >/dev/null
for _ in $(seq 30); do curl -sf "$at/healthz" >/dev/null && break; sleep 1; done
[ "$(ask "$claude" /mcp "$status")" = 200 ]
grep -q 123.0 "$answer"
if docker logs "$name" 2>&1 | grep -qF -e "$phone" -e "$claude" -e 123.0; then echo "the log has a key or a record"; exit 1; fi
echo "The image runs, and each key does its own part"
