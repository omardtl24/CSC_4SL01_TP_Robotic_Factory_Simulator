package fr.tp.inf112.projects.robotsim.persistence;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.Socket;
import java.util.Arrays;
import java.util.logging.Level;
import java.util.logging.Logger;

import fr.tp.inf112.projects.robotsim.model.Factory;
import fr.tp.inf112.projects.robotsim.model.FactoryPersistenceManager;

/**
 * Handles one request of the persistence server.
 * String = read a factory, Factory = save it, DeleteCanvasRequest = delete it, ListCanvasesRequest = list the files.
 * On error an IOException is sent back.
 */
public class PersistenceRequestProcessor implements Runnable {

	private static final Logger LOGGER = Logger.getLogger(PersistenceRequestProcessor.class.getName());

	// only our classes, canvas viewer, JGraphT and the JDK
	private static final ObjectInputFilter REQUEST_FILTER = ObjectInputFilter.Config.createFilter(
		"fr.tp.inf112.projects.**;org.jgrapht.**;org.jheaps.**;java.base/*;!*"
	);

	private final Socket socket;

	private final FactoryPersistenceManager persistenceManager;

	public PersistenceRequestProcessor(final Socket socket,
									   final FactoryPersistenceManager persistenceManager) {
		this.socket = socket;
		this.persistenceManager = persistenceManager;
	}

	@Override
	public void run() {
		try (socket) {
			final ObjectInputStream objInStream = new ObjectInputStream(new BufferedInputStream(socket.getInputStream()));
			objInStream.setObjectInputFilter(REQUEST_FILTER);
			final Object request = objInStream.readObject();

			Object response;

			try {
				response = process(request);
			}
			catch (final IOException | RuntimeException ex) {
				LOGGER.log(Level.WARNING, "Failed to process request " + request + ".", ex);
				response = new IOException(ex.getMessage());
			}

			final ObjectOutputStream objOutStream = new ObjectOutputStream(new BufferedOutputStream(socket.getOutputStream()));
			objOutStream.writeObject(response);
			objOutStream.flush();
		}
		catch (final EOFException ex) {
			// client closed without sending anything (connection check)
			LOGGER.log(Level.FINE, "Client " + socket.getRemoteSocketAddress() + " disconnected without sending a request.");
		}
		catch (final IOException | ClassNotFoundException ex) {
			LOGGER.log(Level.SEVERE, "Communication with client " + socket.getRemoteSocketAddress() + " failed.", ex);
		}
	}

	private Object process(final Object request)
	throws IOException {
		if (request instanceof String) {
			final String canvasId = (String) request;
			LOGGER.info("Reading factory '" + canvasId + "'.");

			return persistenceManager.read(checkCanvasId(canvasId));
		}

		if (request instanceof Factory) {
			final Factory factory = (Factory) request;
			LOGGER.info("Persisting factory '" + factory.getId() + "'.");
			checkCanvasId(factory.getId());
			persistenceManager.persist(factory);

			return Boolean.TRUE;
		}

		if (request instanceof DeleteCanvasRequest) {
			final String canvasId = ((DeleteCanvasRequest) request).getCanvasId();
			LOGGER.info("Deleting factory '" + canvasId + "'.");

			return persistenceManager.delete(checkCanvasId(canvasId));
		}

		if (request instanceof ListCanvasesRequest) {
			return listCanvasIds(((ListCanvasesRequest) request).getFileExtension());
		}

		throw new IOException("Unsupported request type " + (request == null ? null : request.getClass().getName()) + ".");
	}

	// no paths allowed, only a file name
	private String checkCanvasId(final String canvasId)
	throws IOException {
		if (canvasId == null || canvasId.isBlank() || canvasId.equals(".") || canvasId.equals("..")
				|| canvasId.indexOf('/') >= 0 || canvasId.indexOf(File.separatorChar) >= 0) {
			throw new IOException("Invalid canvas identifier '" + canvasId + "'.");
		}

		return canvasId;
	}

	private String[] listCanvasIds(final String fileExtension) {
		final String suffix = "." + fileExtension;
		final File[] files = persistenceManager.getDirectory().toFile().listFiles(file -> file.isFile() && file.getName().endsWith(suffix));

		if (files == null) {
			return new String[0];
		}

		final String[] canvasIds = Arrays.stream(files).map(File::getName).sorted().toArray(String[]::new);
		LOGGER.info("Listing " + canvasIds.length + " factories.");

		return canvasIds;
	}
}
