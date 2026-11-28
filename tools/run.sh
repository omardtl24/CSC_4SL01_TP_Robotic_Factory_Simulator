#!/usr/bin/env bash
# Builds with Maven and runs the programs (each one from its module folder so it reads its .env).
#   tools/run.sh              Kafka + persistence + simulation service, then the simulator window
#   tools/run.sh kafka        only Kafka (+ ZooKeeper for Kafka 3)
#   tools/run.sh persistence  only the persistence server
#   tools/run.sh simulation   only the simulation service
#   tools/run.sh simulator    only the simulator window
#   -n N / --num-windows N    open N windows, each one with its own factory id
# Kafka: uses the broker already running on KAFKA_BOOTSTRAP_SERVERS, or starts the one in $KAFKA_HOME
# (logs in target/kafka/). Without both, the windows just poll the service. A broker started here is registered
# in ZooKeeper (Kafka 3) after removing any stale registration, and deregistered (stopped before ZooKeeper) on exit.
set -euo pipefail

usage() {
	echo "Usage: $0 [all|kafka|persistence|simulation|simulator] [--num-windows N]" >&2
	exit 2
}

MODE=all
NUM_WINDOWS=1

while [ $# -gt 0 ]; do
	case "$1" in
		all|kafka|persistence|simulation|simulator) MODE=$1 ;;
		-n|--num-windows)
			[ $# -ge 2 ] || usage
			NUM_WINDOWS=$2
			shift
			;;
		--num-windows=*) NUM_WINDOWS=${1#*=} ;;
		*) usage ;;
	esac
	shift
done

if ! [[ "$NUM_WINDOWS" =~ ^[1-9][0-9]*$ ]]; then
	echo "The number of windows must be a positive integer: $NUM_WINDOWS." >&2
	exit 2
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if [ "$MODE" != kafka ]; then
	mvn -q -DskipTests package
	mvn -q -pl robotsim dependency:build-classpath -Dmdep.outputFile=target/classpath.txt
	ROBOTSIM_CP="$ROOT/robotsim/target/classes:$(cat robotsim/target/classpath.txt)"
fi

# env variable, then the module .env, then the default
env_value() {
	local module=$1 name=$2 default=$3 value
	value=$(sed -n "s/^[[:space:]]*\(export[[:space:]]\+\)\?$name[[:space:]]*=[[:space:]]*//p" "$module/.env" 2>/dev/null | tail -1 | tr -d "\"'\r")
	echo "${!name:-${value:-$default}}"
}

is_listening() {
	(echo > "/dev/tcp/$1/$2") 2>/dev/null
}

# wait for the port to open (or exit if the process died)
wait_for() {
	local name=$1 pid=$2 host=$3 port=$4
	for _ in $(seq 600); do
		is_listening "$host" "$port" && return
		kill -0 "$pid" 2>/dev/null || { echo "The $name failed to start." >&2; exit 1; }
		sleep 0.1
	done
	echo "The $name is not listening on $host:$port." >&2
	exit 1
}

# JDK 26+ warns about Jackson setting final fields, older JVMs don't know the option
JAVA_VERSION=$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^[[:space:]]*java.specification.version = //p')
JVM_OPTIONS=()
if [ "${JAVA_VERSION%%.*}" -ge 26 ]; then
	JVM_OPTIONS+=(--enable-final-field-mutation=ALL-UNNAMED)
fi

# usage: run_robotsim <main class> [jvm options]
run_robotsim() {
	local main_class=$1
	shift
	cd "$ROOT/robotsim"
	exec java "${JVM_OPTIONS[@]}" "$@" -Djava.util.logging.config.file=config/logging.properties -cp "$ROBOTSIM_CP" "$main_class"
}

run_persistence() {
	run_robotsim fr.tp.inf112.projects.robotsim.persistence.PersistenceServer
}

run_simulator() {
	run_robotsim fr.tp.inf112.projects.robotsim.app.SimulatorApplication "$@"
}

run_simulation() {
	cd "$ROOT/simulation-service"
	exec java "${JVM_OPTIONS[@]}" -jar target/simulation-service-*.jar
}

# first bootstrap server
KAFKA_ADDRESS=$(env_value robotsim KAFKA_BOOTSTRAP_SERVERS localhost:9092)
KAFKA_ADDRESS=${KAFKA_ADDRESS%%,*}
KAFKA_HOST=${KAFKA_ADDRESS%:*}
KAFKA_PORT=${KAFKA_ADDRESS##*:}
KAFKA_LOG_DIR="$ROOT/target/kafka"

has_kafka_home() {
	[ -n "${KAFKA_HOME:-}" ] && [ -x "$KAFKA_HOME/bin/kafka-server-start.sh" ]
}

# Kafka 3 uses ZooKeeper, Kafka 4 is KRaft only
uses_zookeeper() {
	[ -x "$KAFKA_HOME/bin/zookeeper-server-start.sh" ] && [ -f "$KAFKA_HOME/config/zookeeper.properties" ]
}

# value of a key in a properties file of Kafka, or the default
kafka_property() {
	local file=$1 key=$2 default=$3 value
	value=$(sed -n "s/^[[:space:]]*${key//./\\.}[[:space:]]*=[[:space:]]*//p" "$KAFKA_HOME/config/$file" 2>/dev/null | tail -1 | tr -d '\r')
	echo "${value:-$default}"
}

# ZooKeeper and the broker run in their own session (setsid): Ctrl+C in the terminal reaches only this script,
# which then stops the broker first, so that it deregisters itself from ZooKeeper, and ZooKeeper last
run_zookeeper() {
	cd "$KAFKA_HOME"
	exec setsid bin/zookeeper-server-start.sh config/zookeeper.properties
}

run_kafka_broker() {
	cd "$KAFKA_HOME"
	if ! uses_zookeeper; then
		# KRaft needs the storage to be formatted once
		bin/kafka-storage.sh format --standalone --ignore-formatted -t "$(bin/kafka-storage.sh random-uuid)" -c config/server.properties
	fi
	exec setsid bin/kafka-server-start.sh config/server.properties
}

# Kafka 3: the broker registers itself in ZooKeeper as the ephemeral node /brokers/ids/<broker.id> (and /controller).
# A broker that was killed without shutting down (closed terminal, kill -9, crash) leaves them behind until its
# session expires, and a new broker with the same id then fails with NodeExistsException. The ZooKeeper started by
# this script has no other broker, so these nodes can only be stale ones: they are removed.
ZOOKEEPER_PORT=
BROKER_ID=
deregister_broker() {
	[ -n "$ZOOKEEPER_PORT" ] && [[ "$BROKER_ID" =~ ^[0-9]+$ ]] || return 0
	local nodes
	nodes=$(printf 'get /brokers/ids/%s\nget /controller\n' "$BROKER_ID" \
		| "$KAFKA_HOME/bin/zookeeper-shell.sh" "localhost:$ZOOKEEPER_PORT" 2>/dev/null) || return 0
	if grep -q '"endpoints"' <<< "$nodes"; then
		printf 'delete /brokers/ids/%s\n' "$BROKER_ID" \
			| "$KAFKA_HOME/bin/zookeeper-shell.sh" "localhost:$ZOOKEEPER_PORT" > /dev/null 2>&1 || true
		echo "$1: removed the registration of Kafka broker $BROKER_ID from ZooKeeper."
	fi
	if grep -q "\"brokerid\":$BROKER_ID[,}]" <<< "$nodes"; then
		printf 'delete /controller\n' \
			| "$KAFKA_HOME/bin/zookeeper-shell.sh" "localhost:$ZOOKEEPER_PORT" > /dev/null 2>&1 || true
	fi
}

# ZooKeeper (if needed) then the broker, in background
ZOOKEEPER_PID=
KAFKA_PID=
start_kafka() {
	mkdir -p "$KAFKA_LOG_DIR"

	if uses_zookeeper; then
		ZOOKEEPER_PORT=$(kafka_property zookeeper.properties clientPort 2181)
		BROKER_ID=$(kafka_property server.properties broker.id 0)
		( run_zookeeper ) > "$KAFKA_LOG_DIR/zookeeper.log" 2>&1 &
		ZOOKEEPER_PID=$!
		wait_for "ZooKeeper server (see $KAFKA_LOG_DIR/zookeeper.log)" "$ZOOKEEPER_PID" localhost "$ZOOKEEPER_PORT"
		deregister_broker "Stale broker from a previous run"
	fi

	( run_kafka_broker ) > "$KAFKA_LOG_DIR/kafka.log" 2>&1 &
	KAFKA_PID=$!
	wait_for "Kafka broker (see $KAFKA_LOG_DIR/kafka.log)" "$KAFKA_PID" "$KAFKA_HOST" "$KAFKA_PORT"
	echo "Kafka broker${BROKER_ID:+ $BROKER_ID} started on $KAFKA_HOST:$KAFKA_PORT, logging to $KAFKA_LOG_DIR/."
}

# SIGTERM (graceful shutdown) and wait max 30s, then SIGKILL
stop_process() {
	local pid=$1
	[ -n "$pid" ] && kill "$pid" 2>/dev/null || return 0
	for _ in $(seq 300); do
		kill -0 "$pid" 2>/dev/null || return 0
		sleep 0.1
	done
	kill -9 "$pid" 2>/dev/null || true
}

# broker before ZooKeeper: on SIGTERM the broker deregisters itself from ZooKeeper, which must still run
cleanup() {
	trap '' INT TERM HUP
	kill ${WINDOW_PIDS[@]+"${WINDOW_PIDS[@]}"} ${SIMULATION_PID:+"$SIMULATION_PID"} ${PERSISTENCE_PID:+"$PERSISTENCE_PID"} 2>/dev/null || true
	if [ -n "$KAFKA_PID" ]; then
		echo "Stopping the Kafka broker..."
		stop_process "$KAFKA_PID"
		# the broker did not shut down cleanly (killed after 30s): remove what it left in ZooKeeper
		deregister_broker "Kafka broker stopped"
		echo "Kafka broker stopped${ZOOKEEPER_PID:+ and deregistered from ZooKeeper}."
	fi
	stop_process "$ZOOKEEPER_PID"
}

# Ctrl+C, kill or closed terminal: exit, which runs cleanup
on_exit_signals() {
	trap cleanup EXIT
	trap 'exit 130' INT
	trap 'exit 143' TERM
	trap 'exit 129' HUP
}

# use the running broker or start the one in KAFKA_HOME
ensure_kafka() {
	if [ "$(env_value robotsim SIMULATION_UPDATE_MODE events)" = polling ]; then
		return
	fi

	if is_listening "$KAFKA_HOST" "$KAFKA_PORT"; then
		echo "Using the Kafka broker running on $KAFKA_HOST:$KAFKA_PORT."
	elif has_kafka_home; then
		start_kafka
	else
		echo "No Kafka broker on $KAFKA_HOST:$KAFKA_PORT and KAFKA_HOME is not set: the simulator windows will poll the" \
			 "simulation service instead of consuming simulation events." >&2
	fi
}

# with several windows: Factory.factory -> Factory-1.factory, Factory-2.factory...
run_windows() {
	if [ "$NUM_WINDOWS" -eq 1 ]; then
		( run_simulator )

		return
	fi

	local factory_id base extension
	factory_id=$(env_value robotsim SIMULATOR_FACTORY_ID SimpleTestPuckFactory.factory)
	base=${factory_id%.*}
	extension=${factory_id##*.}

	for i in $(seq "$NUM_WINDOWS"); do
		( run_simulator "-Dsimulator.factory.id=$base-$i.$extension" ) &
		WINDOW_PIDS+=($!)
	done

	wait "${WINDOW_PIDS[@]}"
}

WINDOW_PIDS=()
PERSISTENCE_PID=
SIMULATION_PID=

case "$MODE" in
	kafka)
		if is_listening "$KAFKA_HOST" "$KAFKA_PORT"; then
			echo "A Kafka broker is already running on $KAFKA_HOST:$KAFKA_PORT." >&2
			exit 1
		fi
		has_kafka_home || { echo "Set KAFKA_HOME to the installation directory of Kafka." >&2; exit 1; }
		on_exit_signals
		start_kafka
		wait "$KAFKA_PID"
		;;
	persistence) run_persistence ;;
	simulation) run_simulation ;;
	simulator) run_windows ;;
	all)
		on_exit_signals
		ensure_kafka

		( run_persistence ) &
		PERSISTENCE_PID=$!
		wait_for "persistence server" "$PERSISTENCE_PID" \
			"$(env_value robotsim PERSISTENCE_HOST localhost)" "$(env_value robotsim PERSISTENCE_PORT 8090)"

		( run_simulation ) &
		SIMULATION_PID=$!
		wait_for "simulation service" "$SIMULATION_PID" \
			"$(env_value robotsim SIMULATION_HOST localhost)" "$(env_value robotsim SIMULATION_PORT 8080)"

		run_windows
		;;
esac
