package fr.tp.inf112.projects.robotsim.persistence;

import java.io.Serializable;

/**
 * Asks the server for the list of saved files (answer is a String[]).
 */
public class ListCanvasesRequest implements Serializable {

	private static final long serialVersionUID = -3264016935742110594L;

	private final String fileExtension;

	public ListCanvasesRequest(final String fileExtension) {
		this.fileExtension = fileExtension;
	}

	public String getFileExtension() {
		return fileExtension;
	}
}
