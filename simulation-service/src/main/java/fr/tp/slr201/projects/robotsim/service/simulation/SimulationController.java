package fr.tp.slr201.projects.robotsim.service.simulation;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import fr.tp.inf112.projects.canvas.model.CanvasPersistenceManager;
import fr.tp.inf112.projects.robotsim.model.Factory;

/**
 * REST controller of the simulation service. Everything is GET so it can be tested from a browser.
 */
@RestController
@RequestMapping("/simulation")
public class SimulationController {

	private static final Logger LOGGER = LoggerFactory.getLogger(SimulationController.class);

	private final CanvasPersistenceManager persistenceManager;

	private final KafkaTemplate<String, Factory> simulationEventTemplate;

	private final KafkaAdmin kafkaAdmin;

	private final Map<String, Factory> simulatedFactories = new ConcurrentHashMap<>();

	public SimulationController(final CanvasPersistenceManager persistenceManager,
								final KafkaTemplate<String, Factory> simulationEventTemplate,
								final KafkaAdmin kafkaAdmin) {
		this.persistenceManager = persistenceManager;
		this.simulationEventTemplate = simulationEventTemplate;
		this.kafkaAdmin = kafkaAdmin;
	}

	@GetMapping("/start/{factoryId}")
	public boolean startSimulation(@PathVariable final String factoryId) {
		final Factory simulatedFactory = simulatedFactories.get(factoryId);

		if (simulatedFactory != null) {
			LOGGER.info("Factory '{}' is already simulated.", factoryId);

			return true;
		}

		final Factory factory;

		try {
			factory = (Factory) persistenceManager.read(factoryId);
		}
		catch (final IOException | RuntimeException ex) {
			LOGGER.error("Unable to read factory '{}' from the persistence server.", factoryId, ex);

			return false;
		}

		if (factory == null) {
			LOGGER.warn("Factory '{}' was not found on the persistence server.", factoryId);

			return false;
		}

		// the clients use the id they asked for to find the topic
		factory.setId(factoryId);
		setEventNotifier(factory);

		simulatedFactories.put(factoryId, factory);
		LOGGER.info("Starting the simulation of factory '{}'.", factoryId);

		// startSimulation() blocks until the simulation stops
		final Thread simulationThread = new Thread(factory::startSimulation, "simulation-" + factoryId);
		simulationThread.start();

		// wait until it's really started, otherwise a stop coming right now would be lost
		while (!factory.isSimulationStarted() && simulationThread.isAlive()) {
			Thread.onSpinWait();
		}

		return true;
	}

	// if Kafka is down the simulation still runs, clients just have to poll
	private void setEventNotifier(final Factory factory) {
		try {
			final KafkaFactoryModelChangeNotifier notifier = new KafkaFactoryModelChangeNotifier(factory, simulationEventTemplate, kafkaAdmin);
			factory.setNotifier(notifier);
			LOGGER.info("The changes of factory '{}' are published to topic '{}'.", factory.getId(), notifier.getTopicName());
		}
		catch (final RuntimeException ex) {
			LOGGER.warn("Unable to create the Kafka topic of factory '{}': its simulation can only be read from the REST methods.",
						factory.getId(), ex);
			factory.setNotifier(null);
		}
	}

	@GetMapping("/{factoryId}")
	public ResponseEntity<Factory> getSimulatedFactory(@PathVariable final String factoryId) {
		final Factory factory = simulatedFactories.get(factoryId);

		if (factory == null) {
			LOGGER.warn("Factory '{}' is not simulated.", factoryId);

			return ResponseEntity.notFound().build();
		}

		LOGGER.debug("Sending factory '{}' (simulation started: {}).", factoryId, factory.isSimulationStarted());

		return ResponseEntity.ok(factory);
	}

	@GetMapping("/stop/{factoryId}")
	public boolean stopSimulation(@PathVariable final String factoryId) {
		final Factory factory = simulatedFactories.remove(factoryId);

		if (factory == null) {
			LOGGER.warn("Factory '{}' is not simulated.", factoryId);

			return false;
		}

		LOGGER.info("Stopping the simulation of factory '{}'.", factoryId);
		factory.stopSimulation();

		return true;
	}
}
