# `MultiDependencyBracket`

A [`ValueOnlyBracket`](_index.md) that makes one or more [`Depender`](../Depender.md)s depend on **any number** of [`Dependency`](../Dependency.md)s enumerated from the held value, and that changes only the difference when the value is replaced.

Source folder: `src`. File: `pile/aspect/bracket/MultiDependencyBracket.java`. Test: `tests`, `pile/tests/MultiDependencyBracketTest.java`.

It is the many-dependencies sibling of [`StrongDependencyBracket`](StrongDependencyBracket.md), which extracts exactly one dependency per value.

## What it's for

A value that is a collection (or any structure) of things, each of which carries a dependency, and a depender that must follow all of them: for example a list of parts and a result computed from every part's shape. The holder of the collection often counts as changed although its content is the same, or changes by one element. Removing every dependency and adding it again each time would tell the depender that everything changed. This bracket adds what is new, removes what is gone and leaves the rest alone, so a value that enumerates the same dependencies as its predecessor is no change at all for the depender.

## How it works

- **Enumeration.** The bracket is built from a `BiConsumer<? super V, ? super Consumer<? super Dependency>>`. On every opening it is called once with the value and a consumer, and hands the consumer each dependency. `null`s and repetitions are ignored. The resulting set belongs to that one value at that moment; the consumer refuses (with an `IllegalStateException`) to be used after the call has returned.
- **Difference.** For each depender the new set is compared with the set installed for the same holder. New dependencies are added, missing ones removed. Only the last of these steps may start a recomputation, as with `Depender.addDependency(Dependency...)`; the `recompute` flag given at construction decides whether the steps count as a change at all.
- **Closing does nothing.** The installed dependencies stay; they are what the next opening is compared with. Opening with a `null` value installs the empty set, which removes them all.
- **Where the sets are kept.** In the [associations](../HasAssociations.md) of the depender, under a key private to the bracket object. Two different brackets on one depender therefore keep separate sets. A depender that has no associations is served from a weak map inside the bracket.

## Several holders, one bracket

One bracket object may be installed on several holders. Each holder has its own set. A dependency stays on the depender for as long as the value of at least one holder enumerates it: it is added when the first holder brings it and removed when the last one lets go of it.

## Order and threads

- The openings of one holder take effect in the order in which they happened. A set that arrives after a later one of the same holder has been accepted is dropped.
- That order is normally given by the bracket running while the holder is locked or on a `SequentialQueue`. **Using it through `queued(...)` is the recommended way**: enumeration and installing then both run on the queue, in order, with nothing locked.
- Without a queue, the enumeration runs inside `open`, possibly while the holder is locked. It should then do no more than read the dependencies out of the value. Installing is deferred through `ListenValue.DEFER` when the holder holds its lock, like in `StrongDependencyBracket`.
- Only one thread installs on a given depender at a time. A thread that arrives meanwhile leaves its set to that thread and returns, so the dependency edges may not exist yet when `open` returns. The depender is called while nothing is locked.

## Caveats & gotchas

- **The depender keeps every holder alive** on which the bracket has been opened. A holder that feeds dependencies to a depender is another kind of dependency of it, and is referenced strongly from the depender's associations. A holder can therefore not be garbage collected while its dependencies are still installed and leave them behind.
- **A holder that is no longer used keeps its dependencies on the depender until it is told otherwise**, because closing removes nothing. Set the holder to `null` (or to a value that enumerates nothing) when the dependencies should go.
- The dependers are held by strong reference; the bracket pins them in memory like `StrongDependencyBracket` does.
- The enumeration is trusted to describe the value it is given. A value that is mutated after it was enumerated is not noticed; the holder has to open the bracket again.
- If adding or removing fails half way, the set recorded for the holder is already the new one.

## Never a no-op on open, never obsolete

`openIsNop` returns `false`, `closeIsNop` returns `true`, `canBecomeObsolete` returns `false`.
