# syntax=docker/dockerfile:1
# Simulator window (Swing, robotsim module). Built from the repository root. Needs an X server (see README).

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY libs/ libs/
COPY robotsim/ robotsim/
# the parent pom lists this module: its pom is enough, it is not built
COPY simulation-service/pom.xml simulation-service/
RUN --mount=type=cache,target=/root/.m2 \
	mvn -B -q -DskipTests -pl robotsim -am package \
		dependency:copy-dependencies -DincludeScope=compile -DoutputDirectory=target/lib

FROM eclipse-temurin:21-jre
# X11 libraries and fonts used by AWT/Swing
RUN apt-get update \
	&& apt-get install -y --no-install-recommends \
		libxext6 libxrender1 libxtst6 libxi6 libxrandr2 libfreetype6 fontconfig fonts-dejavu-core \
	&& rm -rf /var/lib/apt/lists/*
RUN useradd --system --create-home --home-dir /app robotsim
WORKDIR /app
COPY --from=build /build/robotsim/target/lib/ lib/
COPY --from=build /build/robotsim/target/robotsim-*.jar lib/
COPY robotsim/config/logging.properties config/
RUN chown -R robotsim:robotsim /app
USER robotsim

ENV PERSISTENCE_HOST=persistence \
	PERSISTENCE_PORT=8090 \
	SIMULATION_HOST=simulation-service \
	SIMULATION_PORT=8080 \
	SIMULATION_UPDATE_MODE=events \
	KAFKA_BOOTSTRAP_SERVERS=kafka:29092 \
	DISPLAY=:0

# Without SIMULATOR_FACTORY_ID, each window (container) gets its own factory id, built from the container hostname,
# so that several windows run separate simulations. Set SIMULATOR_FACTORY_ID to share one simulation between windows.
ENTRYPOINT export SIMULATOR_FACTORY_ID="${SIMULATOR_FACTORY_ID:-SimpleTestPuckFactory-$HOSTNAME.factory}" \
	&& echo "Factory id: $SIMULATOR_FACTORY_ID" \
	&& exec java -Djava.util.logging.config.file=config/logging.properties -cp 'lib/*' \
		fr.tp.inf112.projects.robotsim.app.SimulatorApplication
