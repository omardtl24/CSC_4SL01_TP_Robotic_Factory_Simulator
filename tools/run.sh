#!/usr/bin/env bash
# Builds the modules with Maven, then runs the programs, each one from its module directory so that it reads its
# own .env file:
#   tools/run.sh              starts the persistence server and the simulation service in the background, then
#                             the simulator user interface; the servers are stopped when the simulator exits.
#   tools/run.sh persistence  only runs the persistence server (robotsim module).
#   tools/run.sh simulation   only runs the simulation service (simulation-service module).
#   tools/run.sh simulator    only runs the simulator user interface (robotsim module).
# Option, for the all and simulator modes:
#   --num-windows N, -n N     opens N simulator windows instead of one. Each window starts with its own factory
#                             identifier (SimpleTestPuckFactory-1.factory, SimpleTestPuckFactory-2.factory...), so
#                             the windows run concurrent simulations instead of sharing one. With all, the servers
#                             are stopped when the last window exits.
set -euo pipefail

usage() {
	echo "Usage: $0 [all|persistence|simulation|simulator] [--num-windows N]" >&2
	exit 2
}

MODE=all
NUM_WINDOWS=1

while [ $# -gt 0 ]; do
	case "$1" in
		all|persistence|simulation|simulator) MODE=$1 ;;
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

mvn -q -DskipTests package
mvn -q -pl robotsim dependency:build-classpath -Dmdep.outputFile=target/classpath.txt
ROBOTSIM_CP="$ROOT/robotsim/target/classes:$(cat robotsim/target/classpath.txt)"

# Reads a variable from the environment or from the .env file of a module, or prints the given default value.
env_value() {
	local module=$1 name=$2 default=$3 value
	value=$(sed -n "s/^[[:space:]]*\(export[[:space:]]\+\)\?$name[[:space:]]*=[[:space:]]*//p" "$module/.env" 2>/dev/null | tail -1 | tr -d "\"'\r")
	echo "${!name:-${value:-$default}}"
}

# Waits until a server accepts connections, or exits if its process died.
wait_for() {
	local name=$1 pid=$2 host=$3 port=$4
	for _ in $(seq 300); do
		(echo > "/dev/tcp/$host/$port") 2>/dev/null && return
		kill -0 "$pid" 2>/dev/null || { echo "The $name failed to start." >&2; exit 1; }
		sleep 0.1
	done
	echo "The $name is not listening on $host:$port." >&2
	exit 1
}

# Since JDK 26, the JVM warns when Jackson sets the final fields of the model while reading JSON text. The option
# avoiding the warning is only passed to JVMs that know it, since older ones refuse to start with it.
JAVA_VERSION=$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^[[:space:]]*java.specification.version = //p')
JVM_OPTIONS=()
if [ "${JAVA_VERSION%%.*}" -ge 26 ]; then
	JVM_OPTIONS+=(--enable-final-field-mutation=ALL-UNNAMED)
fi

# Runs a main class of the robotsim module: the first argument is the class, the other ones are JVM options.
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

# Opens the simulator windows and waits until all of them exit. With several windows, the factory identifier of
# each one is derived from the configured one by adding the window number before the extension.
WINDOW_PIDS=()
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

case "$MODE" in
	persistence) run_persistence ;;
	simulation) run_simulation ;;
	simulator) run_windows ;;
	all)
		( run_persistence ) &
		PERSISTENCE_PID=$!
		trap 'kill "$PERSISTENCE_PID" ${SIMULATION_PID:+"$SIMULATION_PID"} ${WINDOW_PIDS[@]+"${WINDOW_PIDS[@]}"} 2>/dev/null' EXIT
		wait_for "persistence server" "$PERSISTENCE_PID" \
			"$(env_value robotsim PERSISTENCE_HOST localhost)" "$(env_value robotsim PERSISTENCE_PORT 8090)"

		( run_simulation ) &
		SIMULATION_PID=$!
		wait_for "simulation service" "$SIMULATION_PID" \
			"$(env_value robotsim SIMULATION_HOST localhost)" "$(env_value robotsim SIMULATION_PORT 8080)"

		run_windows
		;;
esac
