package fr.tp.inf112.projects.robotsim.persistence;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

import fr.tp.inf112.projects.robotsim.config.ServiceConfig;
import fr.tp.inf112.projects.robotsim.model.FactoryPersistenceManager;

/**
 * Persistence server, one thread per client.
 * Port and folder come from the config (the first argument can override the port).
 */
public class PersistenceServer {

	private static final Logger LOGGER = Logger.getLogger(PersistenceServer.class.getName());

	public static void main(final String[] args) {
		final int port;
		final Path storageDirectory;

		try {
			final ServiceConfig config = ServiceConfig.load(PersistenceServer.class);
			port = args.length > 0 ? Integer.parseInt(args[0]) : config.getInt("persistence.port");
			storageDirectory = Files.createDirectories(Path.of(config.getString("persistence.storage.directory")));
		}
		catch (final IOException | RuntimeException ex) {
			LOGGER.log(Level.SEVERE, "Unable to configure the persistence server.", ex);

			return;
		}

		final FactoryPersistenceManager persistenceManager = new FactoryPersistenceManager(null, storageDirectory);

		try (final ServerSocket serverSocket = new ServerSocket(port)) {
			LOGGER.info("Persistence server listening on port " + port + ", storing factories in "
						+ storageDirectory.toAbsolutePath() + "...");

			while (true) {
				try {
					final Socket socket = serverSocket.accept();
					new Thread(new PersistenceRequestProcessor(socket, persistenceManager)).start();
				}
				catch (final IOException ex) {
					LOGGER.log(Level.WARNING, "Failed to accept a client connection.", ex);
				}
			}
		}
		catch (final IOException ex) {
			LOGGER.log(Level.SEVERE, "Unable to start the persistence server on port " + port + ".", ex);
		}
	}
}
