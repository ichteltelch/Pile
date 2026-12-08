package pile.aspect.bracket;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import pile.aspect.Dependency;
import pile.aspect.Depender;
import pile.aspect.HasAssociations;
import pile.aspect.HasAssociations.AssociationKey;
import pile.aspect.HasAssociations.SimpleAssociationKey;
import pile.aspect.HasInternalLock;
import pile.aspect.listen.ListenValue;
import pile.interop.debug.DebugEnabled;
import pile.specialized_bool.MutBool;
import pile.utils.SequentialQueue;

/**
 * A bracket that lets one or more {@link Depender}s depend on any number of
 * {@link Dependency Dependencies} that are enumerated from the value.
 * <p>
 * Each time the bracket is opened, the value is enumerated once, at that moment; the
 * resulting set belongs to that one value. The set is then compared, for each
 * {@link Depender}, with the set the bracket has installed there for the same holder of
 * the value: only the {@link Dependency Dependencies} that are new are added and only
 * those that are gone are removed. A {@link Dependency} that is enumerated from the old
 * and from the new value is not touched, so replacing the value by one that enumerates
 * the same {@link Dependency Dependencies} is no change for the {@link Depender}s.
 * <p>
 * Closing the bracket leaves the installed {@link Dependency Dependencies} in place; they
 * are what the next opening is compared with. Opening with a <code>null</code> value
 * removes them all.
 * <p>
 * One bracket object may be installed on several holders. Each holder has its own set; a
 * {@link Dependency} stays on a {@link Depender} for as long as the value of at least one
 * holder enumerates it. The sets are kept in the {@link HasAssociations associations} of
 * the {@link Depender} under a key private to this bracket, so two different brackets on
 * one {@link Depender} do not see each other's sets.
 * <p>
 * A holder on which the bracket has been opened is referenced strongly from each
 * {@link Depender}: being the source of its dependencies, it is kept alive by the
 * {@link Depender} like a dependency is, so its dependencies cannot be left behind by a
 * holder that was garbage collected.
 * <p>
 * The openings of one holder take effect in the order in which they happened. That order
 * is normally given by the bracket running while the holder is locked, or on a
 * {@link SequentialQueue} (see {@link #queued(SequentialQueue)}), which is the recommended
 * way to use this bracket; a set that arrives after a later one of the same holder is dropped.
 * @author bb
 *
 * @param <V>
 */
public final class MultiDependencyBracket<V> implements ValueOnlyBracket<V> {
	private final Depender[] ds;
	private final BiConsumer<? super V, ? super Consumer<? super Dependency>> enumerate;
	private final boolean inheritable;
	private final boolean recompute;

	/**
	 * What this bracket keeps on one {@link Depender}. All fields are guarded by the instance.
	 */
	private static final class OnDepender{
		/**
		 * The set that is installed for each holder. The holders are referenced strongly:
		 * a holder that feeds dependencies to the {@link Depender} is kept alive by it, like
		 * a dependency is.
		 */
		final IdentityHashMap<Object, Set<Dependency>> installed = new IdentityHashMap<>();
		/** The number of the newest opening that was accepted from each holder */
		final IdentityHashMap<Object, Long> newest = new IdentityHashMap<>();
		/** The sets that wait to be installed, by holder */
		final LinkedHashMap<Object, Set<Dependency>> pending = new LinkedHashMap<>();
		/** Whether a thread is installing right now */
		boolean installing;

		/** Whether a holder other than the given one has the given {@link Dependency} installed */
		boolean neededByAnother(Object holder, Dependency d) {
			for(Map.Entry<Object, Set<Dependency>> e: installed.entrySet())
				if(e.getKey()!=holder && e.getValue().contains(d))
					return true;
			return false;
		}
	}

	/**
	 * The key under which the {@link OnDepender} is stored in the associations of each
	 * {@link Depender}
	 */
	private final AssociationKey<OnDepender> key = new SimpleAssociationKey<>();
	/**
	 * Holds the {@link OnDepender}s of those {@link Depender}s that are no {@link HasAssociations}.
	 * Created when the first such {@link Depender} is met; access is guarded by {@link #openings}.
	 */
	private WeakHashMap<Depender, OnDepender> elsewhere;

	/** Numbers the openings, so that those of one holder can be told apart by age */
	private final AtomicLong openings = new AtomicLong();

	/**
	 * @param inheritable See {@link #isInheritable()}
	 * @param enumerate Is given the value and a {@link Consumer}, and must hand that
	 * {@link Consumer} every {@link Dependency} that should be depended on because of this value.
	 * It is called while the bracket is being opened, possibly while the holder of the value
	 * is locked, so it should do no more than read the {@link Dependency Dependencies} out of
	 * the value. The {@link Consumer} is valid during that call only.
	 * <code>null</code>s and repetitions are ignored.
	 * @param recompute Whether adding and removing should count as a change for the {@link Depender}s
	 * @param d0 One of the {@link Depender}s. May be <code>null</code>.
	 * @param ds Possibly more {@link Depender}s
	 */
	MultiDependencyBracket(boolean inheritable,
			BiConsumer<? super V, ? super Consumer<? super Dependency>> enumerate,
			boolean recompute, Depender d0, Depender[] ds) {
		ArrayList<Depender> all = new ArrayList<>();
		if(d0!=null)
			all.add(d0);
		if(ds!=null)
			for(Depender d: ds)
				if(d!=null)
					all.add(d);
		this.ds = all.toArray(new Depender[all.size()]);
		this.enumerate = enumerate;
		this.inheritable = inheritable;
		this.recompute = recompute;
	}
	public static <V> ValueOnlyBracket<V> create(boolean inheritable,
			BiConsumer<? super V, ? super Consumer<? super Dependency>> enumerate,
			boolean recompute, Depender d0, Depender[] ds){
		ValueOnlyBracket<V> ret = new MultiDependencyBracket<>(inheritable, enumerate, recompute, d0, ds);
		if(DebugEnabled.DETECT_STUCK_BRACKETS)
			ret=ret.detectStuck();
		return ret;
	}

	@Override
	public boolean open(V value, Object owner) {
		Set<Dependency> target = enumerate(value);
		long seq = openings.incrementAndGet();
		// a holder that is not known stands for itself as "the bracket's own"
		Object holder = owner==null?this:owner;
		if(owner instanceof HasInternalLock && ((HasInternalLock) owner).holdsLock()) {
			ListenValue.DEFER.run(()->install(holder, target, seq));
		}else {
			install(holder, target, seq);
		}
		return true;
	}

	/**
	 * Collect the {@link Dependency Dependencies} of one value.
	 */
	private Set<Dependency> enumerate(V value){
		if(value==null)
			return Collections.emptySet();
		LinkedHashSet<Dependency> target = new LinkedHashSet<>();
		MutBool over = new MutBool();
		enumerate.accept(value, (Consumer<Dependency>) d->{
			if(over.val)
				throw new IllegalStateException("The consumer of a MultiDependencyBracket was used after the enumeration it was made for");
			if(d!=null)
				target.add(d);
		});
		over.val=true;
		return target;
	}

	/**
	 * Make the given set the one installed for the given holder, unless a set from a later
	 * opening of that holder has been accepted already.
	 */
	private void install(Object holder, Set<Dependency> target, long seq) {
		for(Depender d: ds) {
			OnDepender on = on(d);
			synchronized (on) {
				Long newest = on.newest.get(holder);
				if(newest!=null && seq<newest)
					continue;
				on.newest.put(holder, seq);
				on.pending.put(holder, target);
				// only one thread installs on a depender at a time; another one leaves its set to it
				if(on.installing)
					continue;
				on.installing=true;
			}
			drain(d, on);
		}
	}

	/**
	 * Install the waiting sets of one {@link Depender}, one after the other, until none is left.
	 * The {@link Depender} is called while nothing is locked.
	 */
	private void drain(Depender d, OnDepender on) {
		boolean finished=false;
		try {
			ArrayList<Dependency> add = new ArrayList<>();
			ArrayList<Dependency> remove = new ArrayList<>();
			while(true) {
				add.clear();
				remove.clear();
				synchronized (on) {
					Iterator<Map.Entry<Object, Set<Dependency>>> it = on.pending.entrySet().iterator();
					if(!it.hasNext()) {
						on.installing=false;
						finished=true;
						return;
					}
					Map.Entry<Object, Set<Dependency>> e = it.next();
					it.remove();
					Object holder = e.getKey();
					Set<Dependency> target = e.getValue();
					Set<Dependency> old = on.installed.get(holder);
					if(old==null)
						old=Collections.emptySet();
					for(Dependency n: target)
						if(!old.contains(n) && !on.neededByAnother(holder, n))
							add.add(n);
					for(Dependency o: old)
						if(!target.contains(o) && !on.neededByAnother(holder, o))
							remove.add(o);
					if(target.isEmpty())
						on.installed.remove(holder);
					else
						on.installed.put(holder, target);
				}
				int left=add.size()+remove.size();
				// only the last step may start a recomputation, as with Depender.addDependency(Dependency...)
				for(Dependency n: add)
					d.addDependency(n, recompute && --left==0, recompute);
				for(Dependency o: remove)
					d.removeDependency(o, recompute && --left==0, recompute);
			}
		}finally {
			if(!finished)
				synchronized (on) {
					on.installing=false;
				}
		}
	}

	private OnDepender on(Depender d){
		if(d instanceof HasAssociations)
			return ((HasAssociations) d).putAssociationIfAbsentAndGet(key, OnDepender::new);
		synchronized (openings) {
			if(elsewhere==null)
				elsewhere=new WeakHashMap<>();
			return elsewhere.computeIfAbsent(d, _d->new OnDepender());
		}
	}

	@Override
	public boolean close(V value, Object owner) {
		return false;
	}
	@Override
	public boolean isInheritable() {
		return inheritable;
	}
	@Override public boolean openIsNop() {return false;}
	@Override public boolean closeIsNop() {return true;}
	@Override public boolean canBecomeObsolete() {return false;}

}
