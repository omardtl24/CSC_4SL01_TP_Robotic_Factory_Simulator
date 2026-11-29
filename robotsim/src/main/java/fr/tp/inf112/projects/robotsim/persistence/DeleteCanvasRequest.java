package fr.tp.inf112.projects.robotsim.persistence;

import java.io.Serializable;

/**
 * Asks the server to delete a saved file (answer is a Boolean, false if there was no such file).
 */
public class DeleteCanvasRequest implements Serializable {

	private static final long serialVersionUID = 6170215840573384517L;

	private final String canvasId;

	public DeleteCanvasRequest(final String canvasId) {
		this.canvasId = canvasId;
	}

	public String getCanvasId() {
		return canvasId;
	}
}
