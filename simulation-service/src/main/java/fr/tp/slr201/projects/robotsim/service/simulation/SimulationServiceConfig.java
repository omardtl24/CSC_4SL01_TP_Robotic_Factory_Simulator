package fr.tp.slr201.projects.robotsim.service.simulation;

import java.util.HashMap;
import java.util.Map;

import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.serializer.JsonSerializer;

import com.fasterxml.jackson.databind.ObjectMapper;

import fr.tp.inf112.projects.canvas.model.CanvasPersistenceManager;
import fr.tp.inf112.projects.robotsim.json.FactoryObjectMapper;
import fr.tp.inf112.projects.robotsim.model.Factory;
import fr.tp.inf112.projects.robotsim.persistence.PersistenceClient;
import fr.tp.inf112.projects.robotsim.persistence.RemoteFactoryPersistenceManager;

@Configuration
public class SimulationServiceConfig {

	// don't block the simulation too long if Kafka is down
	private static final int KAFKA_TIMEOUT_MS = 5000;

	// same mapper as the clients
	@Bean
	@Primary
	public ObjectMapper objectMapper() {
		return FactoryObjectMapper.create();
	}

	@Bean
	public CanvasPersistenceManager persistenceManager(@Value("${persistence.host}") final String persistenceHost,
													   @Value("${persistence.port}") final int persistencePort) {
		return new RemoteFactoryPersistenceManager(null, new PersistenceClient(persistenceHost, persistencePort));
	}

	// done in code because the JsonSerializer needs our custom object mapper
	@Bean
	public ProducerFactory<String, Factory> producerFactory(@Value("${kafka.bootstrap.servers}") final String bootstrapServers) {
		final Map<String, Object> config = new HashMap<>();
		config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
		// send() blocks the robot threads when the broker is down
		config.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, KAFKA_TIMEOUT_MS);

		final JsonSerializer<Factory> factorySerializer = new JsonSerializer<>(objectMapper());

		return new DefaultKafkaProducerFactory<>(config, new StringSerializer(), factorySerializer);
	}

	@Bean
	@Primary
	public KafkaTemplate<String, Factory> kafkaTemplate(final ProducerFactory<String, Factory> producerFactory) {
		return new KafkaTemplate<>(producerFactory);
	}

	// used to create the topics
	@Bean
	public KafkaAdmin kafkaAdmin(@Value("${kafka.bootstrap.servers}") final String bootstrapServers) {
		final Map<String, Object> config = new HashMap<>();
		config.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
		config.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, KAFKA_TIMEOUT_MS);
		config.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, KAFKA_TIMEOUT_MS);

		final KafkaAdmin kafkaAdmin = new KafkaAdmin(config);
		kafkaAdmin.setOperationTimeout(KAFKA_TIMEOUT_MS / 1000);

		return kafkaAdmin;
	}
}
