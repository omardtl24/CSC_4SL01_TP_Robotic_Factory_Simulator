# syntax=docker/dockerfile:1
# Simulation service (Spring Boot). Built from the repository root.

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY libs/ libs/
COPY robotsim/ robotsim/
COPY simulation-service/ simulation-service/
RUN --mount=type=cache,target=/root/.m2 \
	mvn -B -q -DskipTests -pl simulation-service -am package \
	&& cp simulation-service/target/simulation-service-*.jar /build/app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --create-home --home-dir /app robotsim
WORKDIR /app
COPY --from=build /build/app.jar app.jar
USER robotsim

ENV SERVER_PORT=8080 \
	PERSISTENCE_HOST=persistence \
	PERSISTENCE_PORT=8090 \
	KAFKA_BOOTSTRAP_SERVERS=kafka:29092
EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=5s --start-period=20s --retries=10 \
	CMD bash -c 'echo > /dev/tcp/localhost/8080' || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]
