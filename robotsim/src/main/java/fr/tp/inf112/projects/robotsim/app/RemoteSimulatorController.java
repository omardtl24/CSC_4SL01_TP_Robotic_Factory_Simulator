package fr.tp.inf112.projects.robotsim.app;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.fasterxml.jackson.databind.ObjectMapper;

import fr.tp.inf112.projects.canvas.controller.Observer;
import fr.tp.inf112.projects.canvas.model.Canvas;
import fr.tp.inf112.projects.canvas.model.CanvasPersistenceManager;
import fr.tp.inf112.projects.robotsim.json.FactoryObjectMapper;
import fr.tp.inf112.projects.robotsim.model.Factory;

/**
 * Controller running the simulation of the factory on the simulation microservice instead of in this application.
 * The factory is identified by its ID, and is saved on the persistence server read by the service if it is not
 * stored there yet. A factory without ID (never saved by the user) is simulated under a default ID, but keeps no ID
 * in the viewer, so that saving it still asks the user for a name. Once saved, the displayed copies of the simulated
 * model take that name, while the simulation keeps running on the service under the ID it was started with.
 * While the simulation runs, the model simulated by the service is periodically read and displayed in place of the
 * local one.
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

	/**
	 * ID under which a factory without ID is simulated, or {@code null} if such a factory cannot be simulated.
	 */
	private final String defaultFactoryId;

	private Thread viewerUpdateThread;

	/**
	 * ID of the factory simulated by the service, which differs from the displayed one when a factory simulated
	 * under the default ID is saved by the user with another name.
	 */
	private String simulatedFactoryId;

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
		super(factoryModel, persistenceManager);

		this.defaultFactoryId = defaultFactoryId;
		this.simulationHost = simulationHost;
		this.simulationPort = simulationPort;
		httpClient = HttpClient.newHttpClient();
		objectMapper = FactoryObjectMapper.create();
	}

	/**
	 * Asks the simulation service to start simulating the factory, then updates the viewer with the simulated model
	 * until the simulation is stopped.
	 */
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
		viewerUpdateThread = new Thread(() -> updateViewer(factoryId), "viewer-update-" + factoryId);
		viewerUpdateThread.setDaemon(true);
		viewerUpdateThread.start();
	}

	/**
	 * Asks the simulation service to stop simulating the factory, and stops updating the viewer.
	 */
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

	/**
	 * Saves the displayed factory on the persistence server under the given ID, so that the simulation service can
	 * read it. Called when the service could not start the simulation, which happens when the factory has never been
	 * saved. A factory without ID is only given the ID while it is saved, so that the viewer still asks the user for
	 * a name when saving it.
	 * @return {@code true} if the factory was saved.
	 */
	private boolean persistFactory(final String factoryId)
	throws IOException {
		final CanvasPersistenceManager persistenceManager = getPersistenceManager();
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

	private void stopViewerUpdates() {
		if (viewerUpdateThread != null) {
			viewerUpdateThread.interrupt();

			try {
				viewerUpdateThread.join();
			}
			catch (final InterruptedException ex) {
				Thread.currentThread().interrupt();
			}

			viewerUpdateThread = null;
		}

		stopDisplayedModel();
	}

	/**
	 * The last model read from the service may still be marked as simulated: since it is only a copy that is not
	 * simulated here, stopping it just updates its state and notifies the viewer.
	 */
	private void stopDisplayedModel() {
		final Factory factory = (Factory) getCanvas();

		if (factory != null && factory.isSimulationStarted()) {
			factory.stopSimulation();
		}
	}

	/**
	 * Periodically reads the model simulated by the service and displays it, until the simulation is stopped.
	 */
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
			// Interrupted by stopAnimation().
		}
		catch (final IOException | URISyntaxException ex) {
			LOGGER.log(Level.SEVERE, "Unable to read factory '" + factoryId + "' from the simulation service.", ex);
			stopDisplayedModel();
		}
	}

	/**
	 * Displays a copy of the simulated model under the ID of the displayed one: no ID if the factory was never saved,
	 * or the name the user gave it when saving it during the simulation.
	 */
	private void displayRemoteFactory(final Factory remoteFactory) {
		final Canvas previousFactory = getCanvas();
		final String displayedFactoryId = previousFactory == null ? remoteFactory.getId() : previousFactory.getId();
		remoteFactory.setId(displayedFactoryId);

		setCanvas(remoteFactory);

		// The user may have saved the previous copy under a new name while it was being replaced.
		if (previousFactory != null && !Objects.equals(previousFactory.getId(), displayedFactoryId)) {
			remoteFactory.setId(previousFactory.getId());
		}
	}

	/**
	 * Replaces the displayed model, moving the observers (the viewer) of the previous model to the new one and
	 * notifying them so that the viewer refreshes its display.
	 */
	@Override
	public void setCanvas(final Canvas canvasModel) {
		final Factory previousFactory = (Factory) getCanvas();
		final List<Observer> observers = previousFactory == null ? List.of()
																  : new ArrayList<>(previousFactory.getObservers());

		super.setCanvas(canvasModel);

		final Factory factory = (Factory) getCanvas();

		if (factory != null) {
			for (final Observer observer : observers) {
				if (!factory.getObservers().contains(observer)) {
					factory.addObserver(observer);
				}
			}

			factory.notifyObservers();
		}
	}

	private String getFactoryId() {
		final Canvas canvas = getCanvas();

		return canvas == null ? null : canvas.getId();
	}

	/**
	 * Calls the start or stop REST method of the simulation service.
	 * @return The boolean answered by the service.
	 */
	private boolean callSimulationMethod(final String method,
										 final String factoryId)
	throws IOException, InterruptedException, URISyntaxException {
		final HttpResponse<String> response = sendRequest("/simulation/" + method + "/" + factoryId);

		if (response.statusCode() != HTTP_OK) {
			throw new IOException("The simulation service answered " + response.statusCode() + " to " + response.uri() + ".");
		}

		return Boolean.parseBoolean(response.body().strip());
	}

	/**
	 * @return The factory model simulated by the service, or {@code null} if it is not simulated.
	 */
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
		// This URI constructor encodes the characters of the factory ID that are not allowed in URLs.
		final URI uri = new URI("http", null, simulationHost, simulationPort, path, null, null);
		final HttpRequest request = HttpRequest.newBuilder().uri(uri).GET().build();

		return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
	}
}
