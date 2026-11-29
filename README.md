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
| [Docker Compose](#running-with-docker-compose) | Docker, an X server for the window | Running everything, Kafka included, without installing a JDK, Maven or Kafka. |

All of them use the same ports: 9092 for the Kafka broker, 8090 for the persistence server and 8080 for the simulation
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
- **Stopping: always the broker first, then ZooKeeper** (`Ctrl+C` in the terminal of the broker, wait for
  `[KafkaServer id=0] shut down completed`, then `Ctrl+C` in the terminal of ZooKeeper; or
  `bin/kafka-server-stop.sh` then `bin/zookeeper-server-stop.sh`). With Kafka 3, the broker registers itself in
  ZooKeeper under `/brokers/ids/0`, and only removes this registration when it shuts down cleanly while ZooKeeper
  still runs. A broker killed with ZooKeeper (closed terminal, `kill -9`, both stopped at once) leaves it behind:
  ZooKeeper keeps it in `/tmp/zookeeper`, and the next broker fails with a `NodeExistsException` ("Error while
  creating ephemeral at /brokers/ids/0, node already exists"). To fix it, start ZooKeeper alone and remove the stale
  registration before starting the broker (`tools/run.sh` does this by itself):

  ```bash
  bin/zookeeper-shell.sh localhost:2181 delete /brokers/ids/0
  bin/zookeeper-shell.sh localhost:2181 delete /controller
  ```

- **Data between runs.** The events are kept in `/tmp/kafka-logs` (and `/tmp/zookeeper`) between runs. If the broker
  no longer starts, for instance with an `InconsistentClusterIdException` after ZooKeeper was reset, stop it, delete
  both directories, and start again (with Kafka 4, format the storage again).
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

> **Note.** The `tools/run.sh` script was built with Claude (Anthropic's AI assistant) to make testing and
> experimenting with the simulator faster. It isn't required by the exercises: every program can still be started on
> its own, as [described above](#running-each-program-separately).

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

> **The broker the script starts is registered at startup and deregistered when the script stops.**
>
> - **Registering.** With Kafka 3, once ZooKeeper is up and before starting the broker, the script removes any
>   registration of the broker (`/brokers/ids/<broker.id>`, and `/controller` if it names this broker) left in
>   ZooKeeper by a broker that was not stopped cleanly. It prints `Stale broker from a previous run: removed the
>   registration of Kafka broker 0 from ZooKeeper.` when it does. The new broker then registers itself, so it no
>   longer fails with `NodeExistsException`.
> - **Deregistering.** ZooKeeper and the broker run in their own session, so `Ctrl+C` (or closing the last window,
>   `kill`, a closed terminal) reaches only the script. The script then stops the programs, stops the broker
>   gracefully (it deregisters itself while ZooKeeper still runs), removes the registration itself if the broker
>   had to be killed after 30 seconds, and stops ZooKeeper last. It prints `Kafka broker stopped and deregistered
>   from ZooKeeper.`
> - Wait for this message before starting the script again. Only `kill -9` on the script itself skips this cleanup:
>   the broker and ZooKeeper then keep running, and the next run uses that broker.
> - A broker that was not started by the script (already listening on `KAFKA_BOOTSTRAP_SERVERS`) is neither
>   registered nor deregistered by it.

With `--num-windows N`, the script opens N simulator windows. Each window simulates its startup factory under its
own identifier (`SimpleTestPuckFactory-1.factory`, `SimpleTestPuckFactory-2.factory`...), so the windows run
separate simulations at the same time. The servers are stopped when the last window is closed.

To keep the servers running between sessions, start each of them in its own terminal with `tools/run.sh kafka`,
`tools/run.sh persistence` and `tools/run.sh simulation`, then open windows with `tools/run.sh simulator`.

## Running with Docker Compose

Each component has its own Dockerfile in [docker/](docker/), which holds its configuration and its health check:
[kafka](docker/kafka/Dockerfile) (single broker in KRaft mode, no ZooKeeper), [persistence](docker/persistence/Dockerfile),
[simulation-service](docker/simulation-service/Dockerfile) and [simulator](docker/simulator/Dockerfile). The last
three are built from the repository root. [docker-compose.yml](docker-compose.yml) only adds the published ports,
the volumes and the start order.

### Requirements

- Docker with Docker Compose v2 (`docker compose`). Nothing else: the images build the code with Maven themselves.
- For the simulator window, an X server (see [The simulator window](#the-simulator-window)).

### Starting and stopping

Run the commands from the repository root.

| Command | What it does |
|---|---|
| `docker compose up --build -d` | Builds the images and starts Kafka, the persistence server and the simulation service in the background. |
| `docker compose --profile gui up --build -d simulator` | Opens a simulator window. Closing it stops its container. |
| `docker compose --profile gui up -d --scale simulator=3 simulator` | Opens 3 windows, each one running its own simulation. |
| `docker compose --profile gui run -d --rm simulator` | Opens one more window, with its own simulation. |
| `docker compose --profile gui run -d --rm -e SIMULATOR_FACTORY_ID=Shared.factory simulator` | Opens a window on a chosen factory id. Windows started with the same id show the same simulation. |
| `docker compose --profile gui run --rm -e SIMULATION_UPDATE_MODE=polling simulator` | Opens a window that polls the simulation service instead of consuming Kafka events. |
| `docker compose ps` | Shows the containers and whether they are healthy. |
| `docker compose logs -f simulation-service` | Follows the logs of one program (`kafka`, `persistence`, `simulation-service`, `simulator`). |
| `docker compose down` | Stops and removes the containers. The saved factories are kept. |
| `docker compose down -v` | Same, and also deletes the saved factories. |

Each window container gets its own factory id, `SimpleTestPuckFactory-<container hostname>.factory`, printed at the
start of its logs, unless `SIMULATOR_FACTORY_ID` is set. Each window saves its startup factory on the persistence
server under that id when its simulation is started. That copy is deleted when the user saves the factory under
another name.

The simulation service starts only once Kafka and the persistence server are healthy, and a window only once the
simulation service is healthy.

### Building one image

Without Compose, each image can be built on its own:

```bash
docker build -t robotsim-kafka docker/kafka
docker build -f docker/persistence/Dockerfile -t robotsim-persistence .
docker build -f docker/simulation-service/Dockerfile -t robotsim-simulation-service .
docker build -f docker/simulator/Dockerfile -t robotsim-simulator .
```

### Configuration

The defaults are set in the Dockerfiles (`ENV` lines), with the same variables as the `.env` files of the modules.
The `.env` files are not copied into the images.

| Container | Port on the host | Address inside the Compose network |
|---|---|---|
| `kafka` | 9092 | `kafka:29092` |
| `persistence` | 8090 | `persistence:8090` |
| `simulation-service` | 8080 | `simulation-service:8080` |

Because the ports are published on the host, the servers can run in Docker while a window runs from Eclipse or
with `tools/run.sh simulator`, with its default configuration. The saved factories are kept in the `factories`
volume.

### The simulator window

The window is a Swing application, so it needs the X server of the host. Compose passes `DISPLAY` (`:0` if it is not
set) and mounts `/tmp/.X11-unix`.

- **WSL 2 with WSLg** (Windows 11): works as is.
- **Linux**: allow local containers to use the display first with `xhost +local:`.
- **macOS, or Windows without WSLg**: start an X server (XQuartz, VcXsrv) that accepts network clients, then run
  the window with `DISPLAY=host.docker.internal:0 docker compose --profile gui up simulator`.

## Using the simulator

- *Start Animation* simulates the displayed factory on the simulation service. The factory shown at startup can be
  started right away. The console tells whether the window consumes the simulation events of the factory or, when
  the Kafka broker cannot be reached, polls the simulation service.
- *Save Canvas* stores the factory on the persistence server, under a name you choose.
- *Open Canvas* lists the factories stored on the persistence server.
- Stop the current simulation before opening another factory.

The logs of the persistence server and of the simulator are written to `robotsim/config/robotsim0.log`. Open
`tools/log-viewer.html` in a browser and drop a log file on it to read it.
