#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
export JAVA_TOOL_OPTIONS=-Xmx64m
exec java -cp "${PORTAL_JAR:-target/portal.jar}" clojure.main -e \
  '(let [c (.openConnection (.toURL (java.net.URI. "http://127.0.0.1:8080/health/ready")))] (.setConnectTimeout c 2000) (.setReadTimeout c 6500) (System/exit (if (= 200 (.getResponseCode c)) 0 1)))'
