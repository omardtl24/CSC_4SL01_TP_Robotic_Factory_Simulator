package fr.tp.inf112.projects.robotsim.app;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.apache.kafka.common.KafkaException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import fr.tp.inf112.projects.canvas.controller.Observer;
import fr.tp.inf112.projects.canvas.model.Canvas;
import fr.tp.inf112.projects.canvas.model.CanvasPersistenceManager;
import fr.tp.inf112.projects.canvas.model.impl.AbstractCanvasPersistenceManager;
import fr.tp.inf112.projects.robotsim.json.FactoryObjectMapper;
import fr.tp.inf112.projects.robotsim.model.Factory;
import fr.tp.inf112.projects.robotsim.model.LocalFactoryModelChangedNotifier;

/**
 * Controller that runs the simulation on the simulation service.
 * The viewer gets the updates from Kafka, or polls the service if Kafka is not available.
 */
public class RemoteSimulatorController extends SimulatorController {

	private static final Logger LOGGER = Logger.getLogger(RemoteSimulatorController.class.getName());

	private static final long VIEWER_UPDATE_PERIOD_MS = 100;

	private static final int HTTP_OK = 200;

	private static final int HTTP_NOT_FOUND = 404;

	private final String simulationHost;

	private final int simulationPort;

	private final HttpClient httpClient;

	private final ObjectMapper objectMapper;

	// used when the factory was never saved (no id)
	private final String defaultFactoryId;

	// null = polling mode
	private final String kafkaBootstrapServers;

	private final LocalFactoryModelChangedNotifier notifier;

	private Thread viewerUpdateThread;

	private FactorySimulationEventConsumer eventConsumer;

	// id used on the service, can be different from the displayed one if the user saves during the simulation
	private String simulatedFactoryId;

	// default id under which the unsaved factory was simulated (and saved), deleted when the user saves it with a name
	private String defaultFactoryIdToDelete;

	// what the viewer uses to save: also deletes the copy saved under the default id
	private final CanvasPersistenceManager userPersistenceManager;

	public RemoteSimulatorController(final Factory factoryModel,
									 final CanvasPersistenceManager persistenceManager,
									 final String simulationHost,
									 final int simulationPort) {
		this(factoryModel, persistenceManager, simulationHost, simulationPort, null);
	}

	public RemoteSimulatorController(final Factory factoryModel,
									 final CanvasPersistenceManager persistenceManager,
									 final String simulationHost,
									 final int simulationPort,
									 final String defaultFactoryId) {
		this(factoryModel, persistenceManager, simulationHost, simulationPort, defaultFactoryId, null);
	}

	public RemoteSimulatorController(final Factory factoryModel,
									 final CanvasPersistenceManager persistenceManager,
									 final String simulationHost,
									 final int simulationPort,
									 final String defaultFactoryId,
									 final String kafkaBootstrapServers) {
		super(factoryModel, persistenceManager);

		this.defaultFactoryId = defaultFactoryId;
		this.kafkaBootstrapServers = kafkaBootstrapServers;
		this.simulationHost = simulationHost;
		this.simulationPort = simulationPort;
		httpClient = HttpClient.newHttpClient();
		objectMapper = FactoryObjectMapper.create();
		notifier = new LocalFactoryModelChangedNotifier();
		userPersistenceManager = persistenceManager == null ? null : new UserPersistenceManager(persistenceManager);

		if (factoryModel != null) {
			factoryModel.setNotifier(notifier);
		}
	}

	public LocalFactoryModelChangedNotifier getNotifier() {
		return notifier;
	}

	public synchronized boolean isReceivingSimulationEvents() {
		return eventConsumer != null;
	}

	@Override
	public boolean addObserver(final Observer observer) {
		return notifier.addObserver(observer);
	}

	@Override
	public boolean removeObserver(final Observer observer) {
		return notifier.removeObserver(observer);
	}

	@Override
	public synchronized void startAnimation() {
		final String displayedFactoryId = getFactoryId();
		final String factoryId = displayedFactoryId == null ? defaultFactoryId : displayedFactoryId;

		if (factoryId == null) {
			LOGGER.warning("The factory must have an ID to be simulated by the simulation service.");

			return;
		}

		if (viewerUpdateThread != null && viewerUpdateThread.isAlive()) {
			LOGGER.info("Factory '" + factoryId + "' is already simulated.");

			return;
		}

		try {
			if (!callSimulationMethod("start", factoryId) && !(persistFactory(factoryId) && callSimulationMethod("start", factoryId))) {
				LOGGER.warning("The simulation service could not start simulating factory '" + factoryId + "'.");

				return;
			}
		}
		catch (final IOException | URISyntaxException ex) {
			LOGGER.log(Level.SEVERE, "Unable to start the simulation of factory '" + factoryId + "'.", ex);

			return;
		}
		catch (final InterruptedException ex) {
			Thread.currentThread().interrupt();

			return;
		}

		LOGGER.info("Factory '" + factoryId + "' is simulated by the simulation service.");

		simulatedFactoryId = factoryId;

		if (displayedFactoryId == null) {
			defaultFactoryIdToDelete = factoryId;
		}

		eventConsumer = connectEventConsumer(factoryId);

		if (eventConsumer == null) {
			viewerUpdateThread = new Thread(() -> updateViewer(factoryId), "viewer-update-" + factoryId);
		}
		else {
			final FactorySimulationEventConsumer consumer = eventConsumer;
			viewerUpdateThread = new Thread(consumer::consumeMessages, "viewer-events-" + factoryId);
		}

		viewerUpdateThread.setDaemon(true);
		viewerUpdateThread.start();
	}

	// returns null in polling mode or if Kafka is down
	private FactorySimulationEventConsumer connectEventConsumer(final String factoryId) {
		if (kafkaBootstrapServers == null) {
			return null;
		}

		try {
			final FactorySimulationEventConsumer consumer = new FactorySimulationEventConsumer(this, kafkaBootstrapServers, factoryId);
			consumer.connect();
			LOGGER.info("Consuming the simulation events of topic '" + consumer.getTopicName() + "'.");

			return consumer;
		}
		catch (final KafkaException ex) {
			LOGGER.log(Level.WARNING, "Unable to consume the simulation events of factory '" + factoryId + "' from "
							+ kafkaBootstrapServers + ": polling the simulation service instead.", ex);

			return null;
		}
	}

	@Override
	public synchronized void stopAnimation() {
		final String factoryId = simulatedFactoryId == null ? getFactoryId() : simulatedFactoryId;

		if (factoryId == null) {
			return;
		}

		try {
			if (!callSimulationMethod("stop", factoryId)) {
				LOGGER.warning("Factory '" + factoryId + "' was not simulated by the simulation service.");
			}
		}
		catch (final IOException | URISyntaxException ex) {
			LOGGER.log(Level.SEVERE, "Unable to stop the simulation of factory '" + factoryId + "'.", ex);
		}
		catch (final InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		finally {
			stopViewerUpdates();
			simulatedFactoryId = null;
		}
	}

	// The service only simulates saved factories, so save it first.
	// The id is put back after, so the user is still asked for a name when saving.
	private boolean persistFactory(final String factoryId)
	throws IOException {
		// not the one of the viewer: this is not a save of the user
		final CanvasPersistenceManager persistenceManager = super.getPersistenceManager();
		final Canvas canvas = getCanvas();

		if (persistenceManager == null || canvas == null) {
			return false;
		}

		LOGGER.info("Saving factory '" + factoryId + "' on the persistence server before simulating it.");
		final String displayedFactoryId = canvas.getId();
		canvas.setId(factoryId);

		try {
			persistenceManager.persist(canvas);
		}
		finally {
			canvas.setId(displayedFactoryId);
		}

		return true;
	}

	// Save Canvas of the viewer goes through this one
	@Override
	public CanvasPersistenceManager getPersistenceManager() {
		return userPersistenceManager;
	}

	// Called after the user saved the factory. If it was simulated under the default id, that copy is deleted from the
	// persistence server, unless the user saved it under that same id.
	private void deleteDefaultFactoryCopy(final CanvasPersistenceManager persistenceManager,
										  final Canvas savedCanvas) {
		final String defaultFactoryId;

		synchronized (this) {
			defaultFactoryId = defaultFactoryIdToDelete;

			if (defaultFactoryId == null || defaultFactoryId.equals(savedCanvas.getId())) {
				return;
			}

			defaultFactoryIdToDelete = null;
		}

		// the managers only use the id: no need to change the id of the displayed factory
		final Factory defaultFactoryCopy = new Factory(1, 1, "", 1);
		defaultFactoryCopy.setId(defaultFactoryId);

		try {
			if (persistenceManager.delete(defaultFactoryCopy)) {
				LOGGER.info("Deleted the copy of the factory saved under the default id '" + defaultFactoryId + "'.");
			}
		}
		catch (final IOException | RuntimeException ex) {
			LOGGER.log(Level.WARNING, "Unable to delete the copy of the factory saved under the default id '" + defaultFactoryId + "'.", ex);
		}
	}

	// The persistence manager given to the viewer: same as the one of the controller, plus deleteDefaultFactoryCopy()
	private class UserPersistenceManager extends AbstractCanvasPersistenceManager {

		private final CanvasPersistenceManager persistenceManager;

		UserPersistenceManager(final CanvasPersistenceManager persistenceManager) {
			super(persistenceManager.getCanvasChooser());

			this.persistenceManager = persistenceManager;
		}

		@Override
		public Canvas read(final String canvasId)
		throws IOException {
			return persistenceManager.read(canvasId);
		}

		@Override
		public void persist(final Canvas canvasModel)
		throws IOException {
			persistenceManager.persist(canvasModel);
			deleteDefaultFactoryCopy(persistenceManager, canvasModel);
		}

		@Override
		public boolean delete(final Canvas canvasModel)
		throws IOException {
			return persistenceManager.delete(canvasModel);
		}
	}

	private void stopViewerUpdates() {
		if (viewerUpdateThread != null) {
			if (eventConsumer == null) {
				viewerUpdateThread.interrupt();
			}
			else {
				// no interrupt here, the consumer has to be woken up to close properly
				eventConsumer.stop();
			}

			try {
				viewerUpdateThread.join();
			}
			catch (final InterruptedException ex) {
				Thread.currentThread().interrupt();
			}

			viewerUpdateThread = null;
			eventConsumer = null;
		}

		stopDisplayedModel();
	}

	// the last copy we got may still be marked as running
	private void stopDisplayedModel() {
		final Factory factory = (Factory) getCanvas();

		if (factory != null && factory.isSimulationStarted()) {
			factory.stopSimulation();
		}
	}

	// polling mode
	private void updateViewer(final String factoryId) {
		try {
			do {
				final Factory remoteFactory = getRemoteFactory(factoryId);

				if (remoteFactory == null) {
					LOGGER.info("Factory '" + factoryId + "' is no longer simulated by the simulation service.");
					stopDisplayedModel();

					break;
				}

				displayRemoteFactory(remoteFactory);

				Thread.sleep(VIEWER_UPDATE_PERIOD_MS);
			}
			while (((Factory) getCanvas()).isSimulationStarted());
		}
		catch (final InterruptedException ex) {
			// stopAnimation() was called
		}
		catch (final IOException | URISyntaxException ex) {
			LOGGER.log(Level.SEVERE, "Unable to read factory '" + factoryId + "' from the simulation service.", ex);
			stopDisplayedModel();
		}
	}

	// Called by the Kafka consumer. Returns false when the simulation is over.
	public boolean setCanvas(final String factoryJson) {
		final Factory remoteFactory;

		try {
			remoteFactory = objectMapper.readValue(factoryJson, Factory.class);
		}
		catch (final JsonProcessingException ex) {
			LOGGER.log(Level.WARNING, "Ignoring a simulation event that is not a factory model.", ex);

			return true;
		}

		displayRemoteFactory(remoteFactory);

		return remoteFactory.isSimulationStarted();
	}

	// keep the id of the displayed factory (null if never saved)
	private void displayRemoteFactory(final Factory remoteFactory) {
		final Canvas previousFactory = getCanvas();
		final String displayedFactoryId = previousFactory == null ? remoteFactory.getId() : previousFactory.getId();
		remoteFactory.setId(displayedFactoryId);

		displayCanvas(remoteFactory);

		// the user may have saved with a new name in the meantime
		if (previousFactory != null && !Objects.equals(previousFactory.getId(), displayedFactoryId)) {
			remoteFactory.setId(previousFactory.getId());
		}
	}

	@Override
	public void setCanvas(final Canvas canvasModel) {
		// another factory is opened: the default one is no longer displayed, so it can no longer be saved by the user
		synchronized (this) {
			defaultFactoryIdToDelete = null;
		}

		displayCanvas(canvasModel);
	}

	// new copy of the simulated factory, or another factory opened by the user
	private void displayCanvas(final Canvas canvasModel) {
		super.setCanvas(canvasModel);

		final Factory factory = (Factory) getCanvas();

		if (factory != null) {
			factory.setNotifier(notifier);
			notifier.notifyObservers();
		}
	}

	private String getFactoryId() {
		final Canvas canvas = getCanvas();

		return canvas == null ? null : canvas.getId();
	}

	// /simulation/start or /simulation/stop
	private boolean callSimulationMethod(final String method,
										 final String factoryId)
	throws IOException, InterruptedException, URISyntaxException {
		final HttpResponse<String> response = sendRequest("/simulation/" + method + "/" + factoryId);

		if (response.statusCode() != HTTP_OK) {
			throw new IOException("The simulation service answered " + response.statusCode() + " to " + response.uri() + ".");
		}

		return Boolean.parseBoolean(response.body().strip());
	}

	// null if not simulated
	private Factory getRemoteFactory(final String factoryId)
	throws IOException, InterruptedException, URISyntaxException {
		final HttpResponse<String> response = sendRequest("/simulation/" + factoryId);

		if (response.statusCode() == HTTP_NOT_FOUND) {
			return null;
		}

		if (response.statusCode() != HTTP_OK) {
			throw new IOException("The simulation service answered " + response.statusCode() + " to " + response.uri() + ".");
		}

		return objectMapper.readValue(response.body(), Factory.class);
	}

	private HttpResponse<String> sendRequest(final String path)
	throws IOException, InterruptedException, URISyntaxException {
		// this constructor encodes the special chars of the id
		final URI uri = new URI("http", null, simulationHost, simulationPort, path, null, null);
		final HttpRequest request = HttpRequest.newBuilder().uri(uri).GET().build();

		return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
	}
}
