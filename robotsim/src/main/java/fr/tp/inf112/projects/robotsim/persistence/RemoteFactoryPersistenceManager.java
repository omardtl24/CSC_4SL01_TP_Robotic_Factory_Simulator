package fr.tp.inf112.projects.robotsim.persistence;

import java.io.IOException;

import fr.tp.inf112.projects.canvas.model.Canvas;
import fr.tp.inf112.projects.canvas.model.CanvasChooser;
import fr.tp.inf112.projects.canvas.model.impl.AbstractCanvasPersistenceManager;

/**
 * Saves and reads the factories on the PersistenceServer instead of local files.
 */
public class RemoteFactoryPersistenceManager extends AbstractCanvasPersistenceManager {

	private final PersistenceClient client;

	public RemoteFactoryPersistenceManager(final CanvasChooser canvasChooser,
										   final PersistenceClient client) {
		super(canvasChooser);

		this.client = client;
	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public Canvas read(final String canvasId)
	throws IOException {
		return (Canvas) client.send(canvasId);
	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void persist(final Canvas canvasModel)
	throws IOException {
		client.send(canvasModel);
	}

	/**
	 * Default function.
	 */
	@Override
	public boolean delete(final Canvas canvasModel)
	throws IOException {
		throw new UnsupportedOperationException("Deleting remote canvases is not supported.");
	}
}
