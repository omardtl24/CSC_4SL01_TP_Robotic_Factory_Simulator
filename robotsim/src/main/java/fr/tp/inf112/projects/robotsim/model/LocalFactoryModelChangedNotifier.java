package fr.tp.inf112.projects.robotsim.model;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import fr.tp.inf112.projects.canvas.controller.Observer;

/**
 * Notifier for when the model and the viewer are in the same program.
 */
public class LocalFactoryModelChangedNotifier implements FactoryModelChangedNotifier {

	// robot threads notify while the viewer can add/remove
	private final CopyOnWriteArrayList<Observer> observers = new CopyOnWriteArrayList<>();

	public List<Observer> getObservers() {
		return observers;
	}

	@Override
	public void notifyObservers() {
		for (final Observer observer : observers) {
			observer.modelChanged();
		}
	}

	// don't add twice
	@Override
	public boolean addObserver(final Observer observer) {
		return observers.addIfAbsent(observer);
	}

	@Override
	public boolean removeObserver(final Observer observer) {
		return observers.remove(observer);
	}
}
