package fr.tp.inf112.projects.robotsim.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * Reads the config of a service.
 * Priority (low to high): application.properties, .env file, env variable, -D system property.
 * e.g. server.port -> SERVER_PORT in .env / env.
 */
public class ServiceConfig {

	public static final String PROPERTIES_RESOURCE = "/application.properties";

	public static final String ENV_FILE = ".env";

	private final Properties properties;

	private final Map<String, String> envFileVariables;

	private ServiceConfig(final Properties properties,
						  final Map<String, String> envFileVariables) {
		this.properties = properties;
		this.envFileVariables = envFileVariables;
	}

	// serviceClass is only used to find the right application.properties
	public static ServiceConfig load(final Class<?> serviceClass)
	throws IOException {
		final Properties properties = new Properties();

		try (final InputStream inStream = serviceClass.getResourceAsStream(PROPERTIES_RESOURCE)) {
			if (inStream != null) {
				properties.load(inStream);
			}
		}

		return new ServiceConfig(properties, readEnvFile(Path.of(ENV_FILE)));
	}

	// simple KEY=VALUE parser (skips comments, handles "export" and quotes)
	public static Map<String, String> readEnvFile(final Path envFile)
	throws IOException {
		final Map<String, String> variables = new HashMap<>();

		if (!Files.isRegularFile(envFile)) {
			return variables;
		}

		for (String line : Files.readAllLines(envFile, StandardCharsets.UTF_8)) {
			line = line.strip();

			if (line.isEmpty() || line.startsWith("#")) {
				continue;
			}

			if (line.startsWith("export ")) {
				line = line.substring("export ".length()).strip();
			}

			final int separatorIndex = line.indexOf('=');

			if (separatorIndex <= 0) {
				continue;
			}

			String value = line.substring(separatorIndex + 1).strip();

			if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"") || value.startsWith("'") && value.endsWith("'"))) {
				value = value.substring(1, value.length() - 1);
			}

			variables.put(line.substring(0, separatorIndex).strip(), value);
		}

		return variables;
	}

	// server.port -> SERVER_PORT
	public static String toEnvironmentName(final String key) {
		return key.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_');
	}

	public String getString(final String key) {
		final String envName = toEnvironmentName(key);
		String value = System.getProperty(key);

		if (value == null) {
			value = System.getenv(envName);
		}

		if (value == null) {
			value = envFileVariables.get(envName);
		}

		if (value == null) {
			value = properties.getProperty(key);
		}

		if (value == null) {
			throw new IllegalStateException("Missing configuration property '" + key + "' (or environment variable " + envName + ").");
		}

		return value.strip();
	}

	public int getInt(final String key) {
		final String value = getString(key);

		try {
			return Integer.parseInt(value);
		}
		catch (final NumberFormatException ex) {
			throw new IllegalStateException("Configuration property '" + key + "' must be an integer, not '" + value + "'.", ex);
		}
	}
}
