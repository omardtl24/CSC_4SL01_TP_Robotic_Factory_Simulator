# Kafka broker, single node in KRaft mode (no ZooKeeper). Same version as the kafka-clients used by robotsim.
# Two listeners: kafka:29092 for the other containers, localhost:9092 for the programs running on the host.

FROM apache/kafka:3.9.1

ENV KAFKA_NODE_ID=1 \
	KAFKA_PROCESS_ROLES=broker,controller \
	KAFKA_LISTENERS=INTERNAL://:29092,EXTERNAL://:9092,CONTROLLER://:9093 \
	KAFKA_ADVERTISED_LISTENERS=INTERNAL://kafka:29092,EXTERNAL://localhost:9092 \
	KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=INTERNAL:PLAINTEXT,EXTERNAL:PLAINTEXT,CONTROLLER:PLAINTEXT \
	KAFKA_INTER_BROKER_LISTENER_NAME=INTERNAL \
	KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER \
	KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093 \
	KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1 \
	KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1 \
	KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1 \
	KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0

EXPOSE 9092 29092

HEALTHCHECK --interval=10s --timeout=10s --start-period=15s --retries=10 \
	CMD /opt/kafka/bin/kafka-broker-api-versions.sh --bootstrap-server localhost:29092 > /dev/null 2>&1 || exit 1
