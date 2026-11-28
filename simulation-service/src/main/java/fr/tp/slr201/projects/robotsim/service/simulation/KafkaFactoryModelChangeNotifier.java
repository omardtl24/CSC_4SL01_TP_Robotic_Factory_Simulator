package fr.tp.slr201.projects.robotsim.service.simulation;

import java.util.concurrent.CompletableFuture;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.support.SendResult;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;

import fr.tp.inf112.projects.canvas.controller.Observer;
import fr.tp.inf112.projects.robotsim.events.SimulationTopicsUtils;
import fr.tp.inf112.projects.robotsim.model.Factory;
import fr.tp.inf112.projects.robotsim.model.FactoryModelChangedNotifier;

/**
 * Publishes the factory to its Kafka topic every time the model changes.
 */
public class KafkaFactoryModelChangeNotifier implements FactoryModelChangedNotifier {

	private static final Logger LOGGER = LoggerFactory.getLogger(KafkaFactoryModelChangeNotifier.class);

	private final Factory factoryModel;

	private final KafkaTemplate<String, Factory> simulationEventTemplate;

	private final String topicName;

	// creates the topic if needed (throws if Kafka is down)
	public KafkaFactoryModelChangeNotifier(final Factory factoryModel,
										   final KafkaTemplate<String, Factory> simulationEventTemplate,
										   final KafkaAdmin kafkaAdmin) {
		this.factoryModel = factoryModel;
		this.simulationEventTemplate = simulationEventTemplate;
		topicName = SimulationTopicsUtils.getTopicName(factoryModel);

		kafkaAdmin.createOrModifyTopics(TopicBuilder.name(topicName).partitions(1).replicas(1).build());
	}

	public String getTopicName() {
		return topicName;
	}

	@Override
	public void notifyObservers() {
		final Message<Factory> factoryMessage = MessageBuilder.withPayload(factoryModel)
			.setHeader(KafkaHeaders.TOPIC, topicName)
			.build();

		final CompletableFuture<SendResult<String, Factory>> sendResult;

		try {
			sendResult = simulationEventTemplate.send(factoryMessage);
		}
		catch (final RuntimeException ex) {
			// don't throw, the robots have to keep moving even without Kafka
			LOGGER.warn("Unable to publish a change of factory '{}' to topic '{}'.", factoryModel.getId(), topicName, ex);

			return;
		}

		sendResult.whenComplete((result, ex) -> {
			if (ex != null) {
				LOGGER.warn("Unable to publish a change of factory '{}' to topic '{}'.", factoryModel.getId(), topicName, ex);
			}
		});
	}

	/**
	 * Default function.
	 * @return {@code false}
	 */
	@Override
	public boolean addObserver(final Observer observer) {
		return false;
	}

	/**
	 * Default function.
	 * @return {@code false}
	 */
	@Override
	public boolean removeObserver(final Observer observer) {
		return false;
	}
}
