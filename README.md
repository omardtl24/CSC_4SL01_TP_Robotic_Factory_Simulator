# Robotic Factory Simulator

A simulator of robots moving in a factory, built during the CSC 4SL01 course. It is made of three programs: a
persistence server storing the factories, a simulation service moving the robots, and a simulator window
displaying them. This page explains how to run them. How they work, their configuration and the REST methods of
the simulation service are described in [doc/distributed](doc/distributed/README.md). The Javadoc of the base
project is in [doc/base](doc/base/index.html).

## Documentation

| Where | What |
|---|---|
| [doc/distributed/README.md](doc/distributed/README.md) | Documentation of the distributed version: architecture of the three programs, configuration (`application.properties` and `.env` files, ports), tests, how a simulation runs between the window, the simulation service and the persistence server, REST methods of the simulation service, JSON format, logs. |
| [doc/base/index.html](doc/base/index.html) | Javadoc of the base project given at the start of the course. Open it in a web browser. |

## Requirements

- JDK 17 or later.
- Maven 3.9 or later (`mvn` on the `PATH`). In Eclipse, the M2E plugin embeds its own Maven.
- Bash, for `tools/run.sh` (Linux, macOS, WSL or Git Bash).

The first build downloads the dependencies (Spring Boot, Jackson, JGraphT...) from Maven Central.

## Building

From the root directory:

```bash
mvn package              # compiles both modules, runs the tests and builds the jars
mvn package -DskipTests  # same, without the tests
mvn test                 # only runs the tests
```

## Running with `tools/run.sh`

The script builds the project with `mvn package -DskipTests`, then starts the programs, each one from its module
directory so that it reads its own `.env` file.

```bash
tools/run.sh                            # the three programs
tools/run.sh --num-windows 3            # the three programs, with three simulator windows (-n 3 also works)
tools/run.sh persistence                # only the persistence server
tools/run.sh simulation                 # only the simulation service
tools/run.sh simulator                  # only the simulator window
tools/run.sh simulator --num-windows 3  # only three simulator windows
```

Without argument, the script starts the persistence server and the simulation service in the background, waits
until they accept connections, then opens the simulator window. Closing the window stops the two servers.

With `--num-windows N`, the script opens N simulator windows. Each window simulates its startup factory under its
own identifier (`SimpleTestPuckFactory-1.factory`, `SimpleTestPuckFactory-2.factory`...), so the windows run
separate simulations at the same time. The servers are stopped when the last window is closed.

To keep the servers running between sessions, start each of them in its own terminal with
`tools/run.sh persistence` and `tools/run.sh simulation`, then open windows with `tools/run.sh simulator`.

## Running each program separately

The programs must be started in this order: persistence server, simulation service, simulator window. By default
the persistence server listens on port 8090 and the simulation service on port 8080. The ports can be changed in
the `.env` file of each module, as described in [doc/distributed](doc/distributed/README.md#configuration).

### With Maven

Build and install the modules once, so that the simulation service finds the `robotsim` module:

```bash
mvn install -DskipTests
```

Then, in three terminals from the root directory:

```bash
# 1. Persistence server
mvn -q -pl robotsim compile exec:exec@persistence

# 2. Simulation service
cd simulation-service && java -jar target/simulation-service-1.0.0-SNAPSHOT.jar

# 3. Simulator window
mvn -q -pl robotsim compile exec:exec@simulator
```

The `exec:exec` executions run from the `robotsim` directory, with the logging configuration of
`robotsim/config/logging.properties`. To open another window that runs its own simulation, give it another startup
identifier: `SIMULATOR_FACTORY_ID=Other.factory mvn -q -pl robotsim exec:exec@simulator`.

### With Eclipse

1. Install M2E and Spring Tools, then import the project with *File > Import > Maven > Existing Maven Projects*,
   selecting the root directory. This creates the `robotsim-parent`, `robotsim` and `simulation-service` projects.
2. Run the persistence server and the simulator with the launch configurations of `robotsim/config/`
   (`PersistenceServer`, `SimulatorApplication`, or `ServerAndSimulator` for both).
3. Run the simulation service with *Run As > Spring Boot App* on `SimulationServiceApplication`.

## Using the simulator

- *Start Animation* simulates the displayed factory on the simulation service. The factory shown at startup can be
  started right away.
- *Save Canvas* stores the factory on the persistence server, under a name you choose.
- *Open Canvas* lists the factories stored on the persistence server.
- Stop the current simulation before opening another factory.

The logs of the persistence server and of the simulator are written to `robotsim/config/robotsim0.log`. Open
`tools/log-viewer.html` in a browser and drop a log file on it to read it.
