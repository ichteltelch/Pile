# `pile.aspect.listen.NopListenerManager`

The `ListenValue.ListenerManager` that keeps no listeners and tells nobody anything; one shared instance for all values that never change.

Source folder: `src`. File: `pile/aspect/listen/NopListenerManager.java`.

Up: [listen index](_index.md) · [overview](../../../overview.md). Used by [`ConstantSealPile`](../../impl/ConstantSealPile.md) and the typed sealed constants.

## What it is

`NopListenerManager extends ListenValue.ListenerManager`, final, with a private constructor and the single instance `NopListenerManager.INSTANCE`. It overrides:

- `addValueListener`, `removeValueListener`, `removeWeakValueListener` — do nothing;
- `hasValueListener` — `false`;
- `fireValueChange(ValueEvent)` — does nothing (the parameterless `fireValueChange()` of the base class ends up there).

## How it is used

A value that implements [`ListenValue.Managed`](ListenValue.md) forwards its listener methods to whatever `_getListenerManager()` returns. A value that never changes returns `NopListenerManager.INSTANCE` there. It then keeps no listeners and needs no manager of its own, without overriding the forwarded methods one by one.

Because the instance is shared, it must stay without state: it never stores a listener, so nothing registered through one value can show up at another.
