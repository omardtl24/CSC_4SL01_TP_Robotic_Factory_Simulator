# syntax=docker/dockerfile:1
# Persistence server (robotsim module). Built from the repository root.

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
RUN useradd --system --create-home --home-dir /app robotsim
WORKDIR /app
COPY --from=build /build/robotsim/target/lib/ lib/
COPY --from=build /build/robotsim/target/robotsim-*.jar lib/
COPY robotsim/config/logging.properties config/
# factories are stored in /app/data (mount a volume there to keep them)
RUN mkdir -p data && chown -R robotsim:robotsim /app
USER robotsim

ENV PERSISTENCE_PORT=8090 \
	PERSISTENCE_STORAGE_DIRECTORY=data
EXPOSE 8090
VOLUME /app/data

HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=5 \
	CMD bash -c 'echo > /dev/tcp/localhost/8090' || exit 1

ENTRYPOINT ["java", "-Djava.util.logging.config.file=config/logging.properties", "-cp", "lib/*", \
	"fr.tp.inf112.projects.robotsim.persistence.PersistenceServer"]
