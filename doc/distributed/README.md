# Robotic Factory Simulator: distributed architecture

How the distributed version of the simulator is built and how its programs work together. To build and run it, see
the [README](../../README.md) at the root of the project. The Javadoc of the base project given at the start of the
course is in [doc/base](../base/index.html).

## Architecture

The project is a Maven multi-module build with three programs, which also use an Apache Kafka broker:

| Program | Module | Main class | Port | Role |
|---|---|---|---|---|
| Persistence server | `robotsim` | `fr.tp.inf112.projects.robotsim.persistence.PersistenceServer` | 8090 (socket) | Stores the factory models (Java serialization) in `robotsim/data/`. |
| Simulation service | `simulation-service` | `fr.tp.slr201.projects.robotsim.service.simulation.SimulationServiceApplication` | 8080 (HTTP) | Spring Boot REST service that reads models from the persistence server and simulates them. |
| Simulator | `robotsim` | `fr.tp.inf112.projects.robotsim.app.SimulatorApplication` | none | Swing user interface displaying the factory simulated by the simulation service. |
| Kafka broker | none | Apache Kafka (with ZooKeeper for Kafka 3) | 9092 | Receives the simulation events of the service, one topic per simulated factory, and delivers them to the simulator windows. |

```
pom.xml                       parent: Java 17, Spring Boot and library versions, plugin versions
libs/                         course libraries not published on Maven Central (canvas viewer, graph)
robotsim/                     factory model, Swing simulator and persistence server (plain Java)
  .env                        local overrides of the configuration
  config/                     java.util.logging configuration and Eclipse launch configurations
  src/main/resources/application.properties
simulation-service/           Spring Boot simulation microservice
  .env
  src/main/resources/application.properties
  src/test/java/              JUnit tests of the JSON serialization, of the REST methods and of the Kafka events
doc/base/                     Javadoc of the base project
doc/distributed/              this document
tools/run.sh                  builds and runs the programs, and the Kafka broker
tools/log-viewer.html         viewer for the XML log files of robotsim
```

The simulation service depends on the `robotsim` module for the factory model. Models are exchanged as Java
serialized objects with the persistence server, and as JSON text with the clients of the simulation service, both
in the answers of its REST methods and in the Kafka events.

## Configuration

Each module reads its configuration from `src/main/resources/application.properties`. Any property can be
overridden, from the lowest to the highest priority:

1. in the `.env` file of the module, using the environment variable name of the property;
2. by an environment variable: the property name in upper case, with dots and dashes replaced by underscores
   (`persistence.port` becomes `PERSISTENCE_PORT`);
3. by a system property for `robotsim` (`-Dpersistence.port=9000`), or a command line argument for the Spring Boot
   service (`--server.port=9000`).

The `.env` file is read from the working directory, so the programs must be started from their module directory
(`tools/run.sh`, the Maven commands and the Eclipse launch configurations all do it).

| Module | Property | `.env` / environment variable | Default | Meaning |
|---|---|---|---|---|
| `robotsim` | `persistence.host` | `PERSISTENCE_HOST` | `localhost` | Host of the persistence server. |
| `robotsim` | `persistence.port` | `PERSISTENCE_PORT` | `8090` | Port of the persistence server. |
| `robotsim` | `persistence.storage.directory` | `PERSISTENCE_STORAGE_DIRECTORY` | `data` | Directory of the stored factories. |
| `robotsim` | `simulation.host` | `SIMULATION_HOST` | `localhost` | Host of the simulation service. |
| `robotsim` | `simulation.port` | `SIMULATION_PORT` | `8080` | Port of the simulation service. |
| `robotsim` | `simulator.factory.id` | `SIMULATOR_FACTORY_ID` | `SimpleTestPuckFactory.factory` | Identifier under which the factory displayed at startup is simulated until the user saves it. |
| `robotsim` | `simulation.update.mode` | `SIMULATION_UPDATE_MODE` | `events` | `events` to consume the simulation events from Kafka (with a fallback to polling if the broker cannot be reached), `polling` to read the simulated factory from the REST methods every 100 ms. |
| `robotsim` | `kafka.bootstrap.servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka broker from which the simulation events are consumed. |
| `simulation-service` | `server.port` | `SERVER_PORT` | `8080` | HTTP port of the REST methods. |
| `simulation-service` | `persistence.host` | `PERSISTENCE_HOST` | `localhost` | Host of the persistence server. |
| `simulation-service` | `persistence.port` | `PERSISTENCE_PORT` | `8090` | Port of the persistence server. |
| `simulation-service` | `kafka.bootstrap.servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka broker to which the simulation events are published. |

When changing a port, change it on both sides: `SERVER_PORT` of the simulation service must match
`SIMULATION_PORT` of `robotsim`, and the `PERSISTENCE_PORT` and `KAFKA_BOOTSTRAP_SERVERS` values of both modules
must match.

On JDK 26 and later, `tools/run.sh` and the Maven tests pass `--enable-final-field-mutation=ALL-UNNAMED` to the
JVM, so that it does not warn when Jackson sets the final fields of the model while reading JSON text. Older JVMs
refuse this option, so it is only passed to those that know it.

## Tests

Tests of the `robotsim` module (plain JUnit, no server needed):

- `model.FactoryJsonSerializationTest` converts a factory model to JSON and back with `FactoryObjectMapper`, and
  checks that the model is unchanged, that the components still refer to their factory, that shared components
  (robot targets, room areas and doors...) are not duplicated, that derived and runtime attributes are not
  serialized, that classes outside of the model are rejected, that the round-trip model can still be simulated and
  that Java serialization (used by the persistence server) still works.
- `app.RemoteSimulatorControllerTest` drives the remote controller against `FakeSimulationService`, a small server
  with the same REST methods running on the HTTP server of the JDK. It checks that the factory is simulated by the
  service and not locally, that the viewer displays and is notified of the models read from the service, that
  stopping ends the simulation and the updates, that a factory without identifier is simulated under the default
  one and keeps the name given when saving it, and the error cases (unsaved factory, unknown factory, service not
  running, Kafka broker not running, in which case the controller polls the service).

Tests of the `simulation-service` module:

- `FactoryJsonSerializationTest` runs the same kind of round-trip checks with the object mapper of the Spring
  context, which also checks that Spring uses `FactoryObjectMapper`.
- `SimulationControllerTest` calls the REST methods with MockMvc, using an in-memory persistence manager instead
  of the persistence server, and parses the returned JSON as a client of the service would. No Kafka broker runs
  during this test, which also checks that the simulations still run without broker.
- `KafkaSimulationEventsTest` runs the service with an embedded Kafka broker (`spring-kafka-test`). It checks that
  the changes of a simulated factory, including the end of its simulation, are published to its topic, that the
  remote simulator controller of the simulator displays them, and that two viewers of the same simulation both
  receive all its events.

## How a simulation runs

The simulator window does not simulate anything: it uses `RemoteSimulatorController`, so the robots are moved by
the simulation service, and the window only displays copies of the simulated model that it receives from the
service. Each program holds its own copy of the factory and they only exchange copies over the network:

| Program | Copy of the factory | Role |
|---|---|---|
| Simulator window | The model currently displayed | Draws it and sends the start and stop requests. |
| Simulation service | The model being simulated | Moves the robots. |
| Persistence server | The saved files in `robotsim/data/` | Stores the factories and sends them back. |
| Kafka broker | The events of the topic of each factory | Stores the simulation events and delivers them to the windows. |

### Notifying the observers of a factory

A factory model does not notify its observers itself: it delegates to a `FactoryModelChangedNotifier`, called each
time the model changes (a robot moves, a door opens, the simulation starts or stops...). Two implementations
exist:

- `LocalFactoryModelChangedNotifier` holds the observers and calls them directly. A factory gets one when it is
  created, so a model simulated in the same program as its viewer works as before. The remote simulator controller
  also has one, to which the viewer registers, and gives it to each model it displays.
- `KafkaFactoryModelChangeNotifier`, in the simulation service, publishes the factory model itself, as JSON text,
  to the topic of the factory. The simulation service gives one to each factory it simulates.

The topic of a factory is `simulation-<identifier>`, where the characters not allowed in Kafka topic names (spaces
for instance) are replaced by `_`. `SimulationTopicsUtils` computes it for both the service and the simulator.

### Step by step

1. **Launch.** `SimulatorApplication` builds a factory and the window displays it. This factory has no identifier
   and is only known by the window.
2. **Save.** The window sends a copy of the factory (Java serialization) to the persistence server, which writes it
   to `robotsim/data/<name>`. The file name becomes the identifier of the factory.
3. **Start.** The window calls `GET /simulation/start/{id}`. The service reads the factory from the persistence
   server, keeps this copy, creates the Kafka topic of the factory if it does not exist yet, gives the factory a
   Kafka notifier, starts the threads of its robots and answers `true`. The window then connects a
   `FactorySimulationEventConsumer` to the topic and starts an update thread. The factory of the window itself
   never moves.
4. **While the simulation runs**, each change of the simulated factory is published to its topic. The update thread
   polls the Kafka consumer and passes the JSON text of each event to `setCanvas(String)` of the controller, which
   parses it into a new `Factory` object, displays it in place of the previous one and notifies the viewer. The
   viewer always draws the model of its controller, so it displays the latest copy of the simulated factory.
5. **Stop.** The window calls `GET /simulation/stop/{id}`: the service stops the robots, which publishes a last
   event marking the simulation as stopped, and forgets its copy. The window stops its consumer and marks the last
   copy it received as stopped, which updates the menus. The robots stay displayed where they were when the
   simulation was stopped.

```
Window ── GET /simulation/start/{id} ──► Simulation service ── read {id} ──► Persistence server
                                           │◄──────────── saved factory ──────────┘
                                           │ creates topic simulation-{id}, simulates its copy
Window ◄── consume simulation-{id} ── Kafka broker ◄── publish each change ──┤
Window ── GET /simulation/stop/{id} ───► │ stops (last event) and forgets its copy
```

### Consuming the events

The consumer of a window is assigned the partition of the topic instead of joining a consumer group:

- every window must receive all the events of the simulation it displays, while the members of a consumer group
  share the events of a topic;
- the broker delays the first assignment of a new group by a few seconds, during which nothing would be displayed.

The consumer starts reading at the end of the topic, since the topic keeps the events of the earlier simulations of
the same factory, which must not be displayed again.

### Polling mode

The REST method `GET /simulation/{id}` still returns the factory being simulated. With
`simulation.update.mode=polling`, or when the window cannot reach the Kafka broker within 5 seconds when the
simulation starts, the update thread calls it every 100 ms instead of consuming the events, and displays the copy it
returns in the same way. A 404 answer means that the service no longer simulates the factory. On the service side,
a factory whose topic cannot be created (broker not running) is simulated without Kafka notifier, so that it can
still be polled.

### Consequences

- **The factory is saved before its first simulation.** The service reads the factory from the persistence server
  when the simulation starts. If it is not stored there yet, the simulator saves it under its identifier and starts
  again. The factory displayed at startup has no identifier yet: it is simulated under `simulator.factory.id`, so
  it can be simulated right away.
- **Saving the startup factory asks for a name**, even while it is simulated. From then on the window displays the
  factory under that name, while the running simulation keeps its default identifier on the service until it is
  stopped. Starting again simulates the factory saved under the new name.
- **The copy saved under the default identifier is deleted** when the user saves the startup factory under another
  name, with a `DeleteCanvasRequest` sent to the persistence server. It is kept if the user never saves the factory,
  saves it under the default identifier itself, or opens another factory instead.
- **Starting again after a stop restarts from the saved file**, not from the positions where the robots were
  stopped, since the service forgets its copy when the simulation stops. To continue from the current positions,
  save the displayed factory before starting again.
- **Opening** a factory loads it from the persistence server and displays it with the identifier of its file;
  starting then simulates that file.
- **Several windows simulating the same identifier share one simulation**: the service answers that the factory is
  already simulated, and every window displays the same robots. `tools/run.sh --num-windows N` gives each window
  its own default identifier (`SimpleTestPuckFactory-1.factory`, `SimpleTestPuckFactory-2.factory`...), so that the
  windows run concurrent simulations.
- **If another window stops the simulation**, the last event marks it as stopped and every window displaying it
  stops updating. In polling mode, the windows receive a 404 answer instead.
- **If the service is restarted while simulating**, a window consuming the events receives no more events and keeps
  displaying the last state, until *Stop Animation*. A window polling the service receives a 404 answer, stops
  updating and marks the simulation as stopped.
- **The persistence server is only used to save, open and start factories.** It is not involved while a
  simulation runs.
- **The topics are not deleted** when a simulation stops: starting the same factory again reuses its topic.

## Using the simulation service

A factory must first be saved on the persistence server, for instance with *Save* in the simulator, which stores
it in `robotsim/data/`. Its file name is its identifier. The REST methods use GET so that they can be tried from a
web browser:

| URL | Result |
|---|---|
| `http://localhost:8080/simulation/start/{factoryId}` | Reads the factory from the persistence server and starts simulating it. Returns `true`, or `false` if it cannot be read. |
| `http://localhost:8080/simulation/{factoryId}` | The factory being simulated, as JSON. 404 if it is not simulated. |
| `http://localhost:8080/simulation/stop/{factoryId}` | Stops the simulation. Returns `false` if the factory was not simulated. |

For example, with a factory saved as `test.factory`:

```bash
curl http://localhost:8080/simulation/start/test.factory
curl http://localhost:8080/simulation/test.factory
curl http://localhost:8080/simulation/stop/test.factory
```

### JSON format

The JSON text is produced by `fr.tp.inf112.projects.robotsim.json.FactoryObjectMapper`, which must be used by
every client of the service to read it back:

- Polymorphic values are written as `[class name, value]` arrays, so that the right component and shape classes
  are recreated. Only the classes of the model, the canvas and graph libraries and the Java collections are
  accepted.
- Each component is written once, in the `components` of its factory, with an `@id`. Other references to it
  (robot targets, room areas and doors, path finder factory...) are written as this `@id`.
- Derived attributes (coordinates of components, styles...) and runtime attributes (observers, locks, path
  iterators...) are not serialized. `simulationStarted` and the `blocked` state of robots are, since a remote
  viewer displays them.

### Watching the events

The events of a topic can be displayed with the console consumer of Kafka, from its installation directory:

```bash
bin/kafka-topics.sh --list --bootstrap-server localhost:9092
bin/kafka-console-consumer.sh --topic simulation-test.factory --bootstrap-server localhost:9092
```

## Logs

- `robotsim` programs log to the console and to `robotsim/config/robotsim0.log` (XML format). The logs of the
  Kafka client are limited to warnings by `robotsim/config/logging.properties`. When the
  persistence server and the simulator run at the same time, the second one started writes to
  `robotsim0.log.1`. Open `tools/log-viewer.html` in a browser and drop a log file on it to browse it.
- The simulation service logs to the console. The log level of the project classes is set by
  `logging.level.fr.tp` in its `application.properties`.
- When `tools/run.sh` starts the Kafka broker, ZooKeeper and the broker log to `target/kafka/`.
