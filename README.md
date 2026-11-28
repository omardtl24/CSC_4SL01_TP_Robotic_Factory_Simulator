# Robotic Factory Simulator

A simulator of robots moving in a factory, built during the CSC 4SL01 course. It is made of three programs: a
persistence server storing the factories, a simulation service moving the robots, and a simulator window
displaying them. The simulation service publishes each change of a simulated factory as an event to an Apache Kafka
broker, from which the simulator windows receive them. This page explains how to run them. How they work, their
configuration and the REST methods of the simulation service are described in
[doc/distributed](doc/distributed/README.md). The Javadoc of the base project is in [doc/base](doc/base/index.html).

## Documentation

| Where | What |
|---|---|
| [doc/distributed/README.md](doc/distributed/README.md) | Documentation of the distributed version: architecture of the three programs and the Kafka broker, configuration (`application.properties` and `.env` files, ports), tests, how a simulation runs between the window, the simulation service, the Kafka broker and the persistence server, event-driven and polling modes, REST methods of the simulation service, JSON format, logs. |
| [doc/base/index.html](doc/base/index.html) | Javadoc of the base project given at the start of the course. Open it in a web browser. |

## Two ways to run it

| Way | Needs | Best for |
|---|---|---|
| [Each program separately](#running-each-program-separately) | JDK, Maven, Kafka | Developing and debugging one program, in a terminal or in Eclipse. |
| [`tools/run.sh`](#running-with-toolsrunsh) | JDK, Maven, Bash, Kafka (optional) | Running everything on your machine with one command. |

Both use the same ports: 9092 for the Kafka broker, 8090 for the persistence server and 8080 for the simulation
service. Without Kafka broker, everything still works: the simulator windows then read the simulated factories from
the REST methods of the simulation service every 100 ms instead of receiving events.

## Running each program separately

### Requirements

- JDK 17 or later.
- Maven 3.9 or later (`mvn` on the `PATH`). In Eclipse, the M2E plugin embeds its own Maven.
- Apache Kafka, for the event-driven simulation: for instance
  [Kafka 3.9.1](https://archive.apache.org/dist/kafka/3.9.1/kafka_2.13-3.9.1.tgz) extracted in a directory of your
  choice (on Windows, in WSL). Kafka 4 also works, but it needs Java 17 or later and runs without ZooKeeper (see
  below).

The first build downloads the dependencies (Spring Boot, Jackson, JGraphT...) from Maven Central.

### Building

From the root directory:

```bash
mvn package              # compiles both modules, runs the tests and builds the jars
mvn package -DskipTests  # same, without the tests
mvn test                 # only runs the tests
mvn install -DskipTests  # builds and installs the modules, so that the simulation service finds robotsim
```

The tests of the Kafka events start their own embedded broker: no broker has to run for `mvn test`.

### Starting the programs

The programs must be started in this order: Kafka broker, persistence server, simulation service, simulator
window. Their addresses can be changed in the `.env` file of each module, as described in
[doc/distributed](doc/distributed/README.md#configuration).

**1. Kafka broker.** Download and extract Kafka, then run the commands below from its installation directory, each
long-running one in its own terminal.

With **Kafka 3** (as in the exercise statement), start ZooKeeper first, then the broker:

```bash
bin/zookeeper-server-start.sh config/zookeeper.properties   # terminal 1, listens on localhost:2181
bin/kafka-server-start.sh config/server.properties          # terminal 2, listens on localhost:9092
```

With **Kafka 4**, there is no ZooKeeper: the broker runs in KRaft mode, and its storage directory must be formatted
once before the first start:

```bash
bin/kafka-storage.sh format --standalone -t "$(bin/kafka-storage.sh random-uuid)" -c config/server.properties
bin/kafka-server-start.sh config/server.properties
```

The broker is ready when its log prints `[KafkaServer id=0] started` (Kafka 3) or `Kafka Server started`
(Kafka 4). What the programs expect from it:

- **Address.** Both the simulation service (which publishes) and the simulator windows (which consume) connect to
  `KAFKA_BOOTSTRAP_SERVERS`, `localhost:9092` by default. The value must be the same in `robotsim/.env` and
  `simulation-service/.env`. The default `config/server.properties` of Kafka listens on port 9092 and advertises
  `localhost`, so it works as is when all the programs run on the same machine. If the broker runs on another
  machine, set `listeners=PLAINTEXT://0.0.0.0:9092` and `advertised.listeners=PLAINTEXT://<host>:9092` in
  `config/server.properties`, where `<host>` is the name the programs use to reach it: the clients only connect
  to the advertised address after the first contact.
- **Topics.** Nothing has to be created by hand. When a simulation starts, the service creates the topic of the
  factory, `simulation-<factory identifier>` (one partition, replication factor 1, which suits a single broker),
  then publishes the whole factory model as JSON text on each change. The windows read the topic from its latest
  event, without consumer group.
- **Startup order.** Start the broker before the simulation service and the windows. A factory started while the
  broker cannot be reached is simulated without events, and a window that cannot reach the broker within 5 seconds
  polls the simulation service instead; restart the simulation once the broker runs.
- **Stopping.** Stop the broker before ZooKeeper (`Ctrl+C`, or `bin/kafka-server-stop.sh` then
  `bin/zookeeper-server-stop.sh`). The events are kept in `/tmp/kafka-logs` (and `/tmp/zookeeper`) between runs.
  If the broker no longer starts, for instance with an `InconsistentClusterIdException` after ZooKeeper was reset,
  stop it, delete these directories, and start again (with Kafka 4, format the storage again).
- **Watching the events.** From the installation directory of Kafka:

  ```bash
  bin/kafka-topics.sh --list --bootstrap-server localhost:9092
  bin/kafka-console-consumer.sh --topic simulation-SimpleTestPuckFactory.factory --bootstrap-server localhost:9092
  ```

**2 to 4. The programs, with Maven**, each in its own terminal from the root directory, after `mvn install
-DskipTests`:

```bash
# 2. Persistence server
mvn -q -pl robotsim compile exec:exec@persistence

# 3. Simulation service
cd simulation-service && java -jar target/simulation-service-1.0.0-SNAPSHOT.jar

# 4. Simulator window
mvn -q -pl robotsim compile exec:exec@simulator
```

The `exec:exec` executions run from the `robotsim` directory, with the logging configuration of
`robotsim/config/logging.properties`. To open another window that runs its own simulation, give it another startup
identifier: `SIMULATOR_FACTORY_ID=Other.factory mvn -q -pl robotsim exec:exec@simulator`.

**2 to 4. The programs, with Eclipse:**

1. Install M2E and Spring Tools, then import the project with *File > Import > Maven > Existing Maven Projects*,
   selecting the root directory. This creates the `robotsim-parent`, `robotsim` and `simulation-service` projects.
2. Run the persistence server and the simulator with the launch configurations of `robotsim/config/`
   (`PersistenceServer`, `SimulatorApplication`, or `ServerAndSimulator` for both).
3. Run the simulation service with *Run As > Spring Boot App* on `SimulationServiceApplication`.

## Running with `tools/run.sh`

### Requirements

The same as for [running each program separately](#requirements), plus Bash (Linux, macOS, WSL or Git Bash). To let
the script start the Kafka broker, set `KAFKA_HOME` to the installation directory of Kafka.

### Commands

The script builds the project with `mvn package -DskipTests`, then starts the programs, each one from its module
directory so that it reads its own `.env` file.

```bash
export KAFKA_HOME=~/kafka_2.13-3.9.1

tools/run.sh                            # the Kafka broker and the three programs
tools/run.sh --num-windows 3            # the same, with three simulator windows (-n 3 also works)
tools/run.sh kafka                      # only the Kafka broker (with ZooKeeper for Kafka 3)
tools/run.sh persistence                # only the persistence server
tools/run.sh simulation                 # only the simulation service
tools/run.sh simulator                  # only the simulator window
tools/run.sh simulator --num-windows 3  # only three simulator windows
```

Without argument, the script starts the Kafka broker, the persistence server and the simulation service in the
background, waits until they accept connections, then opens the simulator window. Closing the window stops them.

- If a broker already listens on the address of `KAFKA_BOOTSTRAP_SERVERS` (`localhost:9092`), for instance one
  started by hand as [described above](#starting-the-programs), the script uses it and does not stop it at the end.
- Otherwise, it starts ZooKeeper and the broker of `KAFKA_HOME` with their default `config/` files (for Kafka 4,
  only the broker, after formatting its storage if needed), writes their logs to `target/kafka/`, and stops them
  when the last window is closed.
- Without broker and without `KAFKA_HOME`, it prints a warning and runs the programs anyway: the windows then poll
  the simulation service. With `SIMULATION_UPDATE_MODE=polling` in `robotsim/.env`, it does not look for a broker.

With `--num-windows N`, the script opens N simulator windows. Each window simulates its startup factory under its
own identifier (`SimpleTestPuckFactory-1.factory`, `SimpleTestPuckFactory-2.factory`...), so the windows run
separate simulations at the same time. The servers are stopped when the last window is closed.

To keep the servers running between sessions, start each of them in its own terminal with `tools/run.sh kafka`,
`tools/run.sh persistence` and `tools/run.sh simulation`, then open windows with `tools/run.sh simulator`.

## Using the simulator

- *Start Animation* simulates the displayed factory on the simulation service. The factory shown at startup can be
  started right away. The console tells whether the window consumes the simulation events of the factory or, when
  the Kafka broker cannot be reached, polls the simulation service.
- *Save Canvas* stores the factory on the persistence server, under a name you choose.
- *Open Canvas* lists the factories stored on the persistence server.
- Stop the current simulation before opening another factory.

The logs of the persistence server and of the simulator are written to `robotsim/config/robotsim0.log`. Open
`tools/log-viewer.html` in a browser and drop a log file on it to read it.
