package pile.tests;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import pile.aspect.Dependency;
import pile.aspect.bracket.MultiDependencyBracket;
import pile.aspect.bracket.ValueOnlyBracket;
import pile.impl.Independent;
import pile.impl.PileImpl;
import pile.impl.Piles;

/**
 * Checks for {@link MultiDependencyBracket}: a value that enumerates several dependencies,
 * a depender that follows exactly those, and replacement of the value without disturbance
 * of the dependencies that stay. Runnable with
 * {@code java -cp <out> pile.tests.MultiDependencyBracketTest}.
 */
public class MultiDependencyBracketTest {
	public static void main(String[] args) {
		Check.run("follows the enumerated dependencies", MultiDependencyBracketTest::follows);
		Check.run("two brackets on one depender", MultiDependencyBracketTest::twoBrackets);
		Check.run("one bracket on two holders", MultiDependencyBracketTest::oneBracketTwoHolders);
		Check.run("on a SequentialQueue", MultiDependencyBracketTest::queued);
		Check.run("consumer is bound to its enumeration", MultiDependencyBracketTest::consumerExpires);
		System.exit(Check.summary("MultiDependencyBracketTest"));
	}

	/** A depender that counts how often it is computed and sums the parts it is told about. */
	static final class Sum {
		final AtomicInteger runs = new AtomicInteger();
		volatile List<Independent<Integer>> parts = new ArrayList<>();
		final PileImpl<Integer> pile = Piles.<Integer>compute(()->{
			runs.incrementAndGet();
			int s=0;
			for(Independent<Integer> p: parts) {
				Integer v=p.get();
				if(v!=null)
					s+=v;
			}
			return s;
		}).name("sum").build();
		/** Bring the value up to date and tell how many computations that took since the last call */
		int counted;
		int settle() {
			int before=counted;
			try {
				pile.getValid();
			} catch (InterruptedException e) {
				throw new IllegalStateException(e);
			}
			return (counted=runs.get())-before;
		}
	}

	static Independent<Integer> part(String name, int v){
		return Piles.independent(v).name(name).build();
	}

	static void follows() {
		Check.section("follows the enumerated dependencies");
		Independent<Integer> a=part("a", 1), b=part("b", 2), c=part("c", 4);
		Sum sum=new Sum();
		Independent<List<Independent<Integer>>> holder=Piles.independent((List<Independent<Integer>>)null).name("holder").build();
		AtomicInteger enumerations=new AtomicInteger();
		BiConsumer<List<Independent<Integer>>, Consumer<? super Dependency>> en=(l, sink)->{
			enumerations.incrementAndGet();
			for(Independent<Integer> p: l)
				sink.accept(p);
		};
		ValueOnlyBracket<List<Independent<Integer>>> br=MultiDependencyBracket.create(false, en, true, sum.pile, null);
		holder._addValueBracket(true, br);
		sum.settle();

		sum.parts=Arrays.asList(a, b);
		holder.set(new ArrayList<>(sum.parts));
		Check.that("installing two dependencies computes again", sum.settle()>=1);
		Check.eq("sum of a and b", 3, sum.pile.get());

		a.set(10);
		Check.eq("a change of a is followed", 1, sum.settle());
		Check.eq("sum after a changed", 12, sum.pile.get());
		c.set(5);
		Check.eq("c is not followed yet", 0, sum.settle());

		// another value that enumerates the same dependencies: nothing is added, nothing removed
		int en0=enumerations.get();
		holder.set(Arrays.asList(b, a));
		Check.eq("the new value was enumerated once", 1, enumerations.get()-en0);
		Check.eq("an equal set of dependencies is no change", 0, sum.settle());
		Check.that("still valid", sum.pile.isValid());
		b.set(20);
		Check.eq("b is still followed", 1, sum.settle());
		Check.eq("sum after b changed", 30, sum.pile.get());

		// a goes, c comes, b stays
		sum.parts=Arrays.asList(b, c);
		holder.set(new ArrayList<>(sum.parts));
		Check.eq("a changed set is one change", 1, sum.settle());
		Check.eq("sum of b and c", 25, sum.pile.get());
		a.set(100);
		Check.eq("a is no longer followed", 0, sum.settle());
		c.set(6);
		Check.eq("c is followed now", 1, sum.settle());
		b.set(21);
		Check.eq("b was never dropped", 1, sum.settle());
		Check.eq("sum at the end", 27, sum.pile.get());

		// no value: nothing is followed
		sum.parts=new ArrayList<>();
		holder.set(null);
		sum.settle();
		b.set(22);
		c.set(7);
		Check.eq("without a value nothing is followed", 0, sum.settle());
	}

	static void twoBrackets() {
		Check.section("two brackets on one depender");
		Independent<Integer> a=part("a", 1), b=part("b", 2);
		Sum sum=new Sum();
		sum.parts=Arrays.asList(a, b);
		Independent<List<Independent<Integer>>> h1=Piles.independent((List<Independent<Integer>>)null).name("h1").build();
		Independent<List<Independent<Integer>>> h2=Piles.independent((List<Independent<Integer>>)null).name("h2").build();
		BiConsumer<List<Independent<Integer>>, Consumer<? super Dependency>> en=(l, sink)->l.forEach(sink);
		h1._addValueBracket(true, MultiDependencyBracket.create(false, en, true, sum.pile, null));
		h2._addValueBracket(true, MultiDependencyBracket.create(false, en, true, sum.pile, null));
		h1.set(Arrays.asList(a));
		h2.set(Arrays.asList(b));
		sum.settle();
		a.set(3);
		Check.eq("the first bracket's dependency is followed", 1, sum.settle());
		// the second bracket empties its own set and must leave the first one's alone
		h2.set(new ArrayList<>());
		sum.settle();
		b.set(5);
		Check.eq("the second bracket's dependency is gone", 0, sum.settle());
		a.set(4);
		Check.eq("the first bracket's dependency stayed", 1, sum.settle());
	}

	static void oneBracketTwoHolders() {
		Check.section("one bracket on two holders");
		Independent<Integer> a=part("a", 1), b=part("b", 2), c=part("c", 4);
		Sum sum=new Sum();
		sum.parts=Arrays.asList(a, b, c);
		Independent<List<Independent<Integer>>> h1=Piles.independent((List<Independent<Integer>>)null).name("h1").build();
		Independent<List<Independent<Integer>>> h2=Piles.independent((List<Independent<Integer>>)null).name("h2").build();
		BiConsumer<List<Independent<Integer>>, Consumer<? super Dependency>> en=(l, sink)->l.forEach(sink);
		ValueOnlyBracket<List<Independent<Integer>>> br=MultiDependencyBracket.create(false, en, true, sum.pile, null);
		h1._addValueBracket(true, br);
		h2._addValueBracket(true, br);
		h1.set(Arrays.asList(a, b));
		sum.settle();
		// b is wanted by both holders now; that is nothing new for the depender
		h2.set(Arrays.asList(b));
		Check.eq("a dependency another holder already brought is no change", 0, sum.settle());
		h2.set(Arrays.asList(b, c));
		Check.eq("c is new", 1, sum.settle());
		// the first holder lets go of a and b; b is still wanted by the second
		h1.set(null);
		sum.settle();
		a.set(10);
		Check.eq("a is gone", 0, sum.settle());
		b.set(20);
		Check.eq("b stayed because of the second holder", 1, sum.settle());
		h2.set(null);
		sum.settle();
		b.set(21);
		c.set(5);
		Check.eq("nothing is followed when both holders are empty", 0, sum.settle());
	}

	static void queued() throws InterruptedException {
		Check.section("on a SequentialQueue");
		Independent<Integer> a=part("a", 1), b=part("b", 2);
		Sum sum=new Sum();
		sum.parts=Arrays.asList(a, b);
		pile.utils.SequentialQueue q=new pile.utils.SequentialQueue("MultiDependencyBracketTest");
		Independent<List<Independent<Integer>>> holder=Piles.independent((List<Independent<Integer>>)null).name("holder").build();
		BiConsumer<List<Independent<Integer>>, Consumer<? super Dependency>> en=(l, sink)->l.forEach(sink);
		holder._addValueBracket(true, MultiDependencyBracket.create(false, en, true, sum.pile, null).queued(q));
		// many values in a row; the last one decides
		for(int i=0; i<200; ++i)
			holder.set((i&1)==0? Arrays.asList(a): Arrays.asList(b));
		holder.set(Arrays.asList(a));
		q.sync();
		sum.settle();
		b.set(7);
		Check.eq("b is not followed at the end", 0, sum.settle());
		a.set(8);
		Check.eq("a is followed at the end", 1, sum.settle());
		holder.set(Arrays.asList(a, b));
		q.sync();
		sum.settle();
		b.set(9);
		Check.eq("b is followed after it came back", 1, sum.settle());
	}

	static void consumerExpires() {
		Check.section("consumer is bound to its enumeration");
		Independent<Integer> a=part("a", 1);
		Sum sum=new Sum();
		List<Consumer<? super Dependency>> kept=new ArrayList<>();
		Independent<List<String>> holder=Piles.independent((List<String>)null).name("holder").build();
		BiConsumer<List<String>, Consumer<? super Dependency>> en=(s, sink)->kept.add(sink);
		holder._addValueBracket(true, MultiDependencyBracket.create(false, en, true, sum.pile, null));
		holder.set(Arrays.asList("x"));
		Check.eq("enumerated", 1, kept.size());
		Check.throwsX("a kept consumer refuses", IllegalStateException.class, ()->kept.get(0).accept(a));
	}
}
