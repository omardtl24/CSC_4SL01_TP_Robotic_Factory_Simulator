package fr.tp.inf112.projects.robotsim.persistence;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Socket client of the PersistenceServer (one connection per request).
 */
public class PersistenceClient {

	private static final int CONNECTION_TIMEOUT_MS = 5000;

	private final String host;

	private final int port;

	public PersistenceClient(final String host,
							 final int port) {
		this.host = host;
		this.port = port;
	}

	public Object send(final Object request)
	throws IOException {
		try (final Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress(host, port), CONNECTION_TIMEOUT_MS);

			// output first, the ObjectInputStream constructor blocks until it gets the header
			final ObjectOutputStream objOutStream = new ObjectOutputStream(new BufferedOutputStream(socket.getOutputStream()));
			objOutStream.writeObject(request);
			objOutStream.flush();

			final ObjectInputStream objInStream = new ObjectInputStream(new BufferedInputStream(socket.getInputStream()));
			final Object response = objInStream.readObject();

			if (response instanceof Exception) {
				throw new IOException("The persistence server failed to process the request.", (Exception) response);
			}

			return response;
		}
		catch (final ClassNotFoundException ex) {
			throw new IOException(ex);
		}
	}
}
