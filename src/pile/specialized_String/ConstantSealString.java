package pile.specialized_String;

import pile.aspect.listen.ListenValue;
import pile.aspect.listen.NopListenerManager;

/**
 * A {@link SealString} that is a constant: it is sealed with the value given to the
 * constructor and keeps that value for good. Like
 * {@link pile.impl.ConstantSealPile}, it keeps no listeners, because its value never
 * changes and a listener would never be called: its listener manager is the
 * {@link NopListenerManager}.
 */
public class ConstantSealString extends SealString {
	/**
	 * @param value the value that this constant holds
	 */
	public ConstantSealString(String value) {
		set(value);
		seal();
	}
	/**
	 * @return the {@link NopListenerManager}: no listener is ever kept
	 */
	@Override
	public ListenValue.ListenerManager _getListenerManager() {return NopListenerManager.INSTANCE;}

	@Override
	public ConstantSealString setName(String name) {
		avName=name;
		return this;
	}
}
