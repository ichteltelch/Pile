package pile.impl;

import pile.aspect.listen.ListenValue;
import pile.aspect.listen.NopListenerManager;
import pile.aspect.listen.ValueListener;

/**
 * A {@link SealPile} that is a constant: it is sealed with the value given to the
 * constructor and keeps that value for good.
 * <p>
 * Since its value never changes, a listener registered with it would never be called.
 * It therefore keeps no listeners: all the methods of {@link ListenValue.Managed} are
 * overridden to do nothing, so that a {@link ListenValue.ListenerManager} is never even
 * allocated. A constant is typically shared and lives as long as the program; whatever a
 * kept listener refers to would live as long.
 * <p>
 * The specializations have counterparts of their own, for instance
 * {@link pile.specialized_bool.ConstantSealBool}. Those extend their specialization and
 * not this class; they get the same behaviour by returning the {@link NopListenerManager}
 * as their listener manager. Use {@link Piles#sealedConstant(Object)} and its overloads to
 * make one.
 *
 * @param <E> the type of the value
 */
public class ConstantSealPile<E> extends SealPile<E> {
	/**
	 * @param value the value that this constant holds
	 */
	public ConstantSealPile(E value) {
		set(value);
		seal();
	}
	/**
	 * Does nothing: the value never changes, so the listener would never be called.
	 */
	@Override
	public void addValueListener(ValueListener l) {}
	/**
	 * Does nothing: no listener is ever kept.
	 */
	@Override
	public void removeValueListener(ValueListener l) {}
	/**
	 * Does nothing: no listener is ever kept.
	 */
	@Override
	public void removeWeakValueListener(ValueListener wrapped) {}
	/**
	 * @return <code>false</code>: no listener is ever kept.
	 */
	@Override
	public boolean hasValueListener(ValueListener l) {return false;}
	/**
	 * Does nothing: there is nobody to tell.
	 */
	@Override
	public void fireValueChange() {}
	/**
	 * @return the {@link NopListenerManager}, for whoever asks for the manager directly
	 */
	@Override
	public ListenValue.ListenerManager _getListenerManager() {return NopListenerManager.INSTANCE;}

	@Override
	public ConstantSealPile<E> setName(String name) {
		avName=name;
		return this;
	}
}
