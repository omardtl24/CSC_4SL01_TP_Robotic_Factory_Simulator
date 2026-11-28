package fr.tp.slr201.projects.robotsim.service.simulation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.test.context.EmbeddedKafka;

import com.fasterxml.jackson.databind.ObjectMapper;

import fr.tp.inf112.projects.canvas.controller.Observer;
import fr.tp.inf112.projects.robotsim.app.RemoteSimulatorController;
import fr.tp.inf112.projects.robotsim.events.SimulationTopicsUtils;
import fr.tp.inf112.projects.robotsim.json.FactoryObjectMapper;
import fr.tp.inf112.projects.robotsim.model.Factory;
import fr.tp.inf112.projects.robotsim.model.Position;
import fr.tp.inf112.projects.robotsim.model.Robot;

// Kafka mode end to end, with an embedded broker
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
				properties = "kafka.bootstrap.servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(partitions = 1)
@Import(SimulationControllerTest.InMemoryPersistenceConfig.class)
class KafkaSimulationEventsTest {

	private static final long TIMEOUT_MS = 20_000;

	private final ObjectMapper objectMapper = FactoryObjectMapper.create();

	@LocalServerPort
	private int port;

	@Value("${spring.embedded.kafka.brokers}")
	private String brokers;

	@Autowired
	private TestRestTemplate restTemplate;

	private static void waitUntil(final String description,
								  final BooleanSupplier condition)
	throws InterruptedException {
		final long deadline = System.currentTimeMillis() + TIMEOUT_MS;

		while (!condition.getAsBoolean()) {
			if (System.currentTimeMillis() > deadline) {
				fail("Timed out after " + TIMEOUT_MS + " ms waiting until " + description + ".");
			}

			Thread.sleep(20);
		}
	}

	private static List<Position> robotPositions(final Factory factory) {
		return TestFactories.components(factory, Robot.class).stream()
							.map(robot -> new Position(robot.getxCoordinate(), robot.getyCoordinate()))
							.toList();
	}

	private String callSimulationMethod(final String method) {
		return restTemplate.getForObject("/simulation/" + method + "/{factoryId}", String.class, TestFactories.FACTORY_ID);
	}

	// reads from the beginning
	private KafkaConsumer<String, String> createTopicConsumer() {
		final Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, brokers);
		props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);

		final KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props);
		final TopicPartition partition = new TopicPartition(SimulationTopicsUtils.getTopicName(TestFactories.FACTORY_ID), 0);
		consumer.assign(List.of(partition));
		consumer.seekToBeginning(List.of(partition));

		return consumer;
	}

	private List<Factory> readEventsUntil(final KafkaConsumer<String, String> consumer,
										  final String description,
										  final Predicate<List<Factory>> condition)
	throws Exception {
		final List<Factory> factories = new ArrayList<>();
		final long deadline = System.currentTimeMillis() + TIMEOUT_MS;

		while (System.currentTimeMillis() < deadline) {
			for (final ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(100))) {
				factories.add(objectMapper.readValue(record.value(), Factory.class));

				if (condition.test(factories)) {
					return factories;
				}
			}
		}

		return fail("Timed out after " + TIMEOUT_MS + " ms waiting until " + description + ".");
	}

	@Test
	void changesOfTheSimulatedFactoryArePublishedToItsTopic()
	throws Exception {
		assertThat(callSimulationMethod("start")).isEqualTo("true");

		try (final KafkaConsumer<String, String> consumer = createTopicConsumer()) {
			try {
				final List<Factory> factories = readEventsUntil(consumer, "the robots have moved", events -> events.size() > 1
					&& !robotPositions(events.get(0)).equals(robotPositions(events.get(events.size() - 1))));

				assertThat(factories).allSatisfy(factory -> {
					assertThat(factory.getId()).isEqualTo(TestFactories.FACTORY_ID);
					assertThat(factory.isSimulationStarted()).isTrue();
				});
			}
			finally {
				assertThat(callSimulationMethod("stop")).isEqualTo("true");
			}

			// stop also sends an event
			readEventsUntil(consumer, "the end of the simulation is published",
							events -> !events.get(events.size() - 1).isSimulationStarted());
		}
	}

	@Test
	void remoteControllerDisplaysTheSimulationEvents()
	throws Exception {
		final Factory localFactory = TestFactories.createFactory();
		final List<Position> initialPositions = robotPositions(localFactory);
		final AtomicInteger notificationCount = new AtomicInteger();
		final Observer viewer = notificationCount::incrementAndGet;
		final RemoteSimulatorController controller = new RemoteSimulatorController(localFactory, null, "localhost", port,
																				   null, brokers);
		controller.addObserver(viewer);

		try {
			controller.startAnimation();

			assertThat(controller.isReceivingSimulationEvents()).isTrue();
			waitUntil("the robots of the simulation events have moved",
					  () -> !robotPositions((Factory) controller.getCanvas()).equals(initialPositions));
			assertThat(controller.isAnimationRunning()).isTrue();
			assertThat(notificationCount.get()).isPositive();
			// local factory shouldn't move
			assertThat(robotPositions(localFactory)).isEqualTo(initialPositions);
		}
		finally {
			controller.stopAnimation();
		}

		assertThat(controller.isAnimationRunning()).isFalse();
		assertThat(controller.isReceivingSimulationEvents()).isFalse();
		assertThat(restTemplate.getForEntity("/simulation/{factoryId}", String.class, TestFactories.FACTORY_ID).getStatusCode())
			.isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void everyViewerOfASimulationReceivesItsEvents()
	throws Exception {
		final RemoteSimulatorController firstController = new RemoteSimulatorController(TestFactories.createFactory(), null,
																						"localhost", port, null, brokers);
		final RemoteSimulatorController secondController = new RemoteSimulatorController(TestFactories.createFactory(), null,
																						 "localhost", port, null, brokers);
		final AtomicInteger firstNotificationCount = new AtomicInteger();
		final AtomicInteger secondNotificationCount = new AtomicInteger();
		firstController.addObserver(firstNotificationCount::incrementAndGet);
		secondController.addObserver(secondNotificationCount::incrementAndGet);

		try {
			firstController.startAnimation();
			secondController.startAnimation();

			waitUntil("both viewers have received events",
					  () -> firstNotificationCount.get() > 5 && secondNotificationCount.get() > 5);
		}
		finally {
			firstController.stopAnimation();
		}

		// stopping from the first window also ends the second one
		waitUntil("the second viewer has received the end of the simulation", () -> !secondController.isAnimationRunning());
		secondController.stopAnimation();
	}
}
