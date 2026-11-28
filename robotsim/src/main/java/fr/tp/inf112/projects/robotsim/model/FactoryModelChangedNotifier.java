package fr.tp.inf112.projects.robotsim.model;

import fr.tp.inf112.projects.canvas.controller.Observer;

/**
 * Notifies the observers when the factory changes (locally or through Kafka).
 */
public interface FactoryModelChangedNotifier {

	void notifyObservers();

	boolean addObserver(Observer observer);

	boolean removeObserver(Observer observer);
}
