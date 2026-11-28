package fr.tp.inf112.projects.robotsim.events;

import fr.tp.inf112.projects.canvas.model.Canvas;

/**
 * Topic names of the simulations, used by both the service and the simulator.
 */
public final class SimulationTopicsUtils {

	public static final String TOPIC_PREFIX = "simulation-";

	// Kafka limit
	private static final int MAX_TOPIC_NAME_LENGTH = 249;

	private SimulationTopicsUtils() {
	}

	public static String getTopicName(final Canvas factoryModel) {
		return getTopicName(factoryModel.getId());
	}

	// Kafka only allows letters, digits, '.', '_' and '-' so the rest becomes '_'
	public static String getTopicName(final String factoryId) {
		final String topicName = TOPIC_PREFIX + factoryId.replaceAll("[^a-zA-Z0-9._-]", "_");

		return topicName.length() > MAX_TOPIC_NAME_LENGTH ? topicName.substring(0, MAX_TOPIC_NAME_LENGTH) : topicName;
	}
}
