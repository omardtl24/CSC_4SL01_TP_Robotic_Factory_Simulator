package fr.tp.inf112.projects.robotsim.app;

import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;

import fr.tp.inf112.projects.robotsim.events.SimulationTopicsUtils;

/**
 * Reads the simulation events (factory JSON) of a factory topic and gives them to the remote controller.
 * Uses assign() instead of a consumer group: every window needs all the events, and joining a group
 * takes a few seconds.
 */
public class FactorySimulationEventConsumer {

	private static final Logger LOGGER = Logger.getLogger(FactorySimulationEventConsumer.class.getName());

	private static final Duration POLL_TIMEOUT = Duration.ofMillis(100);

	// short so we go back to polling quickly if the broker is down
	private static final int BROKER_TIMEOUT_MS = 5000;

	private final RemoteSimulatorController controller;

	private final String topicName;

	private final KafkaConsumer<String, String> consumer;

	private volatile boolean consuming;

	public FactorySimulationEventConsumer(final RemoteSimulatorController controller,
										  final String bootstrapServers,
										  final String factoryId) {
		this.controller = controller;
		topicName = SimulationTopicsUtils.getTopicName(factoryId);

		final Properties props = getDefaultConsumerProperties(bootstrapServers);
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);

		consumer = new KafkaConsumer<>(props);
	}

	public static Properties getDefaultConsumerProperties(final String bootstrapServers) {
		final Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest");
		// no group, nothing to commit
		props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
		props.put(ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, BROKER_TIMEOUT_MS);
		props.put(ConsumerConfig.REQUEST_TIMEOUT_MS_CONFIG, BROKER_TIMEOUT_MS);

		return props;
	}

	public String getTopicName() {
		return topicName;
	}

	// The topic is created by the service before it answers /start, so it should exist here.
	// Throws KafkaException if the broker is down or the topic is missing.
	public void connect() {
		try {
			final List<PartitionInfo> partitions = consumer.partitionsFor(topicName);

			if (partitions == null || partitions.isEmpty()) {
				throw new KafkaException("Topic '" + topicName + "' does not exist.");
			}

			final List<TopicPartition> topicPartitions = partitions.stream()
				.map(partition -> new TopicPartition(partition.topic(), partition.partition()))
				.collect(Collectors.toList());
			consumer.assign(topicPartitions);
			consumer.seekToEnd(topicPartitions);
			consuming = true;
		}
		catch (final KafkaException ex) {
			consumer.close();

			throw ex;
		}
	}

	// runs until stop() or until the simulation is over
	public void consumeMessages() {
		try {
			while (consuming) {
				final ConsumerRecords<String, String> records = consumer.poll(POLL_TIMEOUT);

				for (final ConsumerRecord<String, String> record : records) {
					LOGGER.finest(() -> "Received JSON Factory text '" + record.value() + "'.");

					if (!controller.setCanvas(record.value())) {
						LOGGER.info("The simulation of topic '" + topicName + "' is no longer running.");
						consuming = false;

						break;
					}
				}
			}
		}
		catch (final WakeupException ex) {
			// stop() was called
		}
		finally {
			consumer.close();
		}
	}

	public void stop() {
		consuming = false;

		try {
			consumer.wakeup();
		}
		catch (final IllegalStateException ex) {
			// already closed
		}
	}
}
