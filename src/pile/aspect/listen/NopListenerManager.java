package pile.aspect.listen;

/**
 * A {@link ListenValue.ListenerManager} that keeps no listeners and tells nobody anything.
 * There is one instance, {@link #INSTANCE}, for all values that never change: such a value
 * returns it from {@link ListenValue.Managed#_getListenerManager()}, and everything that
 * is forwarded to the manager then does nothing, without a manager of its own ever being
 * allocated for the value.
 */
public final class NopListenerManager extends ListenValue.ListenerManager {
	/** The one instance. */
	public static final NopListenerManager INSTANCE = new NopListenerManager();

	private NopListenerManager() {}

	/** Does nothing: the listener would never be called. */
	@Override
	public void addValueListener(ValueListener l) {}
	/** Does nothing: no listener is ever kept. */
	@Override
	public void removeValueListener(ValueListener l) {}
	/** Does nothing: no listener is ever kept. */
	@Override
	public void removeWeakValueListener(ValueListener wrapped) {}
	/** @return <code>false</code>: no listener is ever kept. */
	@Override
	public boolean hasValueListener(ValueListener listener) {return false;}
	/** Does nothing: there is nobody to tell. */
	@Override
	public void fireValueChange(ValueEvent e) {}
}
