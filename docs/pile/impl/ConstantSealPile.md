# `pile.impl.ConstantSealPile` and the typed sealed constants

A [`SealPile`](SealPile.md) that is a constant: sealed with the value given to its constructor, for good, and keeping no listeners.

Source folder: `src`. Files: `pile/impl/ConstantSealPile.java`, `pile/specialized_bool/ConstantSealBool.java`, `pile/specialized_double/ConstantSealDouble.java`, `pile/specialized_int/ConstantSealInt.java`, `pile/specialized_String/ConstantSealString.java`.

Up: [impl index](_index.md) · [overview](../../overview.md). Made by [`Piles.sealedConstant`](Piles/_index.md) and its overloads; `Piles.SEALED_NULL` is one.

## What it is

`ConstantSealPile<E> extends SealPile<E>`. The constructor sets the value and seals the pile with the default interceptor, so `set` throws from then on and nothing can compute the value anew. It is still a full `SealPile`: it can be a dependency of other values, has a name, can be destroyed.

It differs from [`Constant`](Constant.md), which implements the aspects directly and extends nothing: a sealed constant is what code gets where the static type has to be a `SealPile` (or `SealBool`, `SealInt`, …), for instance the neutral element of an aggregation.

## No listeners

The value never changes, so a listener registered with it would never be called. A sealed constant therefore keeps none:

- `addValueListener`, `removeValueListener`, `removeWeakValueListener` and `fireValueChange` do nothing, and `hasValueListener` answers `false`. These are all the methods of `ListenValue.Managed`.
- `_getListenerManager()` returns the shared [`NopListenerManager`](../aspect/listen/NopListenerManager.md), for whoever asks for the manager directly. No `ListenerManager` is ever allocated for the value.
- `addWeakValueListener` goes through `addValueListener` and so registers nothing either; the wrapper it returns is not referred to by the constant.

Why this matters: a constant is typically shared and lives as long as the program (`Piles.SEALED_NULL`, the neutral elements, the `sealedNull()` that a placeholder object hands out as its head). A listener kept by it would live as long, and so would everything the listener refers to. Code that registers the same listener on every value of some structure does not have to know which of them are constants.

## The typed constants

| Class | Extends | Made by |
|---|---|---|
| `ConstantSealBool` | [`SealBool`](../specialized_bool/SealBool.md) | `Piles.sealedConstant(Boolean)` |
| `ConstantSealDouble` | `SealDouble` | `Piles.sealedConstant(Double)` |
| `ConstantSealInt` | `SealInt` | `Piles.sealedConstant(Integer)` |
| `ConstantSealString` | `SealString` | `Piles.sealedConstant(String)` |

They extend their specialization, not `ConstantSealPile`, because callers need them to be a `SealBool`, `SealInt` and so on. They get the same behaviour with one override: `_getListenerManager()` returns the `NopListenerManager`. Everything that `ListenValue.Managed` forwards to the manager then does nothing, and the methods of the base class that fire changes look at the value's own manager field first, which stays `null`.

## Gotchas

- **The factories' return types are the plain sealed types** (`SealPile<E>`, `SealBool`, …). Whether a value is a constant is not visible in its static type.
- **A constant can still be destroyed**, like any `SealPile`. A shared one must not be.
- The caveat of [`Piles.sealedConstant`](Piles/_index.md) is unchanged: a transaction opened on a sealed constant makes it invalid for the transaction's duration, unlike a true `Constant`.

Oracle: `tests/pile/tests/PileFixTests.java`, section "sealed constants keep no listeners".
