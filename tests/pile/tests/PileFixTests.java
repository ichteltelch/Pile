package pile.tests;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.prefs.Preferences;

import pile.aspect.LastValueRememberer;
import pile.aspect.suppress.Suppressor;
import pile.impl.Hub;
import pile.impl.Piles;
import pile.interop.preferences.PrefInterop;
import pile.interop.preferences.PrefInterop.NullBehavior;
import pile.specialized_String.IndependentString;
import pile.specialized_String.combinations.LastValueRemembererString;
import pile.specialized_double.IndependentDouble;
import pile.specialized_double.PileDouble;
import pile.specialized_double.SealDouble;
import pile.specialized_int.IndependentInt;
import pile.specialized_int.PileInt;
import pile.specialized_int.SealInt;
import pile.utils.SequentialQueue;

/**
 * Regression checks for the bugs fixed in {@code possible-bugs.md} (Tier A/B/C). One assertion
 * per behaviour, runnable with {@code java -cp <out> pile.tests.PileFixTests}.
 */
public class PileFixTests {
	enum Color { RED, GREEN, BLUE }

	public static void main(String[] args) {
		Check.run("PB-38", PileFixTests::pb38_intAddDropsOperand);
		Check.run("PB-39", PileFixTests::pb39_doubleInverse);
		Check.run("PB-40", PileFixTests::pb40_doubleDivideRW);
		Check.run("PB-33", PileFixTests::pb33_sequentialQueueWorkerThread);
		Check.run("PB-31/32", PileFixTests::pb31_32_prefStoreNull);
		Check.run("\\0 escape", PileFixTests::prefNulEscape);
		Check.run("PB-42", PileFixTests::pb42_dependencyTurnedValidDuringAddDependency);
		Check.run("PB-43", PileFixTests::pb43_transformDuringRecomputation);
		Check.run("sealed constants", PileFixTests::sealedConstantsKeepNoListeners);
		System.exit(Check.summary("PileFixTests"));
	}

	/**
	 * Register a listener, and a weak one, that both refer to a fresh object.
	 * @return a weak reference to that object; nothing else of this method's refers to it
	 * once it has returned
	 */
	static java.lang.ref.WeakReference<Object> listenWithPayload(pile.aspect.listen.ListenValue v) {
		Object payload = new Object();
		v.addValueListener(e->payload.hashCode());
		v.addWeakValueListener(e->payload.hashCode());
		return new java.lang.ref.WeakReference<>(payload);
	}
	/** The listener manager that a value has allocated for itself, or null if it has none. */
	static Object ownListenerManager(Object value) throws Exception {
		for(Class<?> c = value.getClass(); c!=null; c = c.getSuperclass()) {
			try {
				java.lang.reflect.Field f = c.getDeclaredField("listeners");
				f.setAccessible(true);
				return f.get(value);
			}catch(NoSuchFieldException x) {
				// declared further up
			}
		}
		throw new IllegalStateException("no field for the listener manager");
	}
	static boolean collected(java.lang.ref.WeakReference<?> ref) throws InterruptedException {
		for(int k=0; k<20 && ref.get()!=null; ++k) {
			System.gc();
			Thread.sleep(50);
		}
		return ref.get()==null;
	}

	/**
	 * A sealed constant never changes, so it keeps no listeners: one that is registered with
	 * it is not held, and what it refers to can be collected although the constant lives on.
	 * An ordinary value does hold its listeners; that is the control. Apart from that a
	 * constant is a sealed value like any other, and other values can depend on it.
	 */
	static void sealedConstantsKeepNoListeners() throws Exception {
		Check.section("sealed constants keep no listeners");
		pile.impl.SealPile<String> nul = Piles.sealedNull();
		Check.that("sealedNull is the one shared constant", nul==Piles.SEALED_NULL);
		Check.eq("which holds null", null, nul.get());
		Check.that("and is valid", nul.isValid());

		pile.impl.SealPile<Object> o = Piles.sealedConstant((Object)"value");
		pile.specialized_bool.SealBool b = Piles.sealedConstant(Boolean.TRUE);
		SealDouble d = Piles.sealedConstant(Double.valueOf(2.5));
		SealInt i = Piles.sealedConstant(Integer.valueOf(7));
		pile.specialized_String.SealString s = Piles.sealedConstant("text");
		Check.eq("generic constant", "value", o.get());
		Check.eq("boolean constant", Boolean.TRUE, b.get());
		Check.eq("double constant", 2.5, d.get());
		Check.eq("int constant", 7, i.get());
		Check.eq("string constant", "text", s.get());

		pile.impl.SealPile<?>[] all = {nul, o, b, d, i, s};
		String[] names = {"null", "generic", "boolean", "double", "int", "string"};
		for(int k=0; k<all.length; ++k) {
			pile.impl.SealPile<?> p = all[k];
			Check.that(names[k]+": sealed", p.isSealed());
			pile.aspect.listen.ValueListener l = e->{};
			p.addValueListener(l);
			Check.that(names[k]+": a listener is not kept", !p.hasValueListener(l));
			Check.that(names[k]+": what a listener refers to is collected while the constant lives", collected(listenWithPayload(p)));
			p.removeValueListener(l);
			p.fireValueChange();
			Check.that(names[k]+": its listener manager is the one that does nothing", p._getListenerManager()==pile.aspect.listen.NopListenerManager.INSTANCE);
			Check.that(names[k]+": and none of its own was allocated", ownListenerManager(p)==null);
		}
		// the control: an ordinary value keeps its listener, and what it refers to, alive
		IndependentInt x = Piles.independent(5).build();
		pile.aspect.listen.ValueListener kept = e->{};
		x.addValueListener(kept);
		Check.that("control: an ordinary value keeps a listener", x.hasValueListener(kept));
		java.lang.ref.WeakReference<Object> onOrdinary = listenWithPayload(x);
		Check.that("control: and what it refers to stays alive", !collected(onOrdinary));

		// still usable as a dependency, and still sealed
		SealInt sum = PileInt.add(x, i);
		Check.eq("a value can depend on a constant: 5+7", 12, sum.get());
		x.set(10);
		Check.eq("and follows its other operand: 10+7", 17, sum.get());
		Check.throwsX("a constant cannot be set", IllegalStateException.class, ()->i.set(8));
	}

	/**
	 * PB-43: a transform that arrives while a value is being recomputed cancels that
	 * recomputation, lets none start while the transform lasts, and has exactly one run after
	 * it; a value that was explicitly invalidated stays as it is. Three timings: the
	 * recomputation would finish while the value's transform transaction is open, the
	 * transform is over almost at once, and the recomputation would outlast the transform.
	 */
	static void pb43_transformDuringRecomputation() {
		Check.section("PB-43 transform during a recomputation");
		long[][] timings = {{600, 250}, {20, 250}, {600, 1500}};
		for(long[] timing: timings) {
			final long handlerMs = timing[0], recoMs = timing[1];
			String tag = "handler "+handlerMs+" ms, recomputation "+recoMs+" ms: ";
			pile.impl.PileImpl<String> root = Piles.<String>compute(()->"root").name("root").build();
			// the root only passes the transform on: a transaction of its own would be a change
			// of a dependency to x and y, and that is what lifts an explicit invalidation
			root._setTransformHandler((v, t)->pile.aspect.transform.TransformReaction.JUST_PROPAGATE_NO_TRANSACTION);
			final java.util.concurrent.atomic.AtomicInteger started = new java.util.concurrent.atomic.AtomicInteger(),
					interrupted = new java.util.concurrent.atomic.AtomicInteger(),
					delivered = new java.util.concurrent.atomic.AtomicInteger();
			final java.util.concurrent.atomic.AtomicBoolean transforming = new java.util.concurrent.atomic.AtomicBoolean(),
					startedWhileTransforming = new java.util.concurrent.atomic.AtomicBoolean();
			pile.impl.PileImpl<String> x = Piles.<String>compute((pile.aspect.recompute.Recomputation<String> reco)->{
				int run = started.incrementAndGet();
				if(transforming.get())
					startedWhileTransforming.set(true);
				try {
					Thread.sleep(recoMs);
				} catch (InterruptedException e) {
					interrupted.incrementAndGet();
					return;
				}
				if(reco.fulfill("x#"+run))
					delivered.incrementAndGet();
			}).delay(1).name("x").whenChanged(root);
			x._setTransformHandler((v, t)->{
				try { Thread.sleep(handlerMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
				return pile.aspect.transform.TransformReaction.justPropagateWithTransaction();
			});
			// explicitly invalidated: must not be recomputed by the transform
			final java.util.concurrent.atomic.AtomicInteger yStarted = new java.util.concurrent.atomic.AtomicInteger();
			pile.impl.PileImpl<String> y = Piles.<String>compute(()->{
				yStarted.incrementAndGet();
				return "y";
			}).name("y").whenChanged(root);
			y._setTransformHandler((v, t)->pile.aspect.transform.TransformReaction.JUST_PROPAGATE_NO_TRANSACTION);
			try {
				root.get();
				y.get();
				y.permaInvalidate();
				int yBefore = yStarted.get();
				Check.that(tag+"the explicitly invalidated value is invalid before the transform", !y.isValid());
				x.autoValidate();
				for(int i=0; i<100 && started.get()==0; ++i)
					Thread.sleep(10);
				Check.that(tag+"the recomputation is under way before the transform", started.get()==1 && !x.isValid());
				transforming.set(true);
				root.transform("T", null);
				transforming.set(false);
				for(int i=0; i<300 && !x.isValid(); ++i)
					Thread.sleep(10);
				Check.that(tag+"the value is valid after the transform", x.isValid());
				Check.eq(tag+"the recomputation under way was cancelled", 1, interrupted.get());
				Check.that(tag+"no recomputation was started during the transform", !startedWhileTransforming.get());
				Check.eq(tag+"exactly one recomputation ran after the transform", 2, started.get());
				Check.eq(tag+"and it delivered", 1, delivered.get());
				Check.eq(tag+"its value", "x#2", x.get());
				Check.that(tag+"nothing left pending", !x._isRecomputationPendingOrOngoing());
				Check.that(tag+"the explicitly invalidated value is still invalid", !y.isValid());
				Check.eq(tag+"and was not recomputed", yBefore, yStarted.get());
			} catch (InterruptedException e) {
				Check.that(tag+"not interrupted", false);
			}
		}
	}

	/**
	 * PB-42: a dependency that becomes valid between {@code addDependency}'s validity check and
	 * the registration as its depender is reported to the depender only through
	 * {@code __dependencyIsNowValid}; that report has to start the depender's pending
	 * recomputation, or nothing ever will. The window is forced single-threaded: the
	 * dependency's {@code isValidAsync} makes it valid (inside an outer, non-invalidating
	 * transaction) the first time it is asked and returns the old answer.
	 */
	static void pb42_dependencyTurnedValidDuringAddDependency() {
		Check.section("PB-42 dependency turned valid during addDependency");
		class TrickHub extends Hub {
			Suppressor releaseOnFirstQuery;
			TrickHub() { super(false); setName("D"); }
			@Override
			public boolean isValidAsync() {
				boolean r = super.isValidAsync();
				Suppressor s = releaseOnFirstQuery;
				if(s!=null) {
					releaseOnFirstQuery=null;
					s.release();
					setExplicitly("v2");
				}
				return r;
			}
		}
		TrickHub d = new TrickHub();
		d.get();
		Hub h = new Hub(false);
		h.setName("H");
		h.get();
		Suppressor outer = d.transaction(false);
		Suppressor inner = d.transaction(true);
		Check.that("D invalid inside the invalidating transaction", !d.isValid());
		d.releaseOnFirstQuery = inner;
		h.addDependency(d, true, true);
		Check.that("D valid by the time H registered with it", d.isValid());
		Check.that("H invalid with a pending recomputation", !h.isValid() && h._isRecomputationPendingOrOngoing());
		outer.release();
		Check.that("H recomputed when D's transaction closed", h.isValid());
		Check.that("nothing left pending on H", !h._isRecomputationPendingOrOngoing());
	}

	/** PB-38: PileInt.add(readDep, const) must be op+const, not the constant. */
	static void pb38_intAddDropsOperand() {
		Check.section("PB-38 PileInt.add read-only operand");
		IndependentInt x = Piles.independent(5).build();
		SealInt sum = PileInt.add(x, 3);
		Check.eq("5+3", 8, sum.get());
		x.set(10);
		Check.eq("tracks operand: 10+3", 13, sum.get());
		SealInt diff = PileInt.subtract(x, 4);
		Check.eq("10-4 (propagates through addRO)", 6, diff.get());
	}

	/** PB-39: PileDouble.inverse must be the reciprocal 1/v (was negation). */
	static void pb39_doubleInverse() {
		Check.section("PB-39 PileDouble.inverse reciprocal");
		IndependentDouble x = Piles.independent(4.0).build();
		SealDouble inv = PileDouble.inverse(x);
		Check.eqD("1/4", 0.25, inv.get());
		x.set(2.0);
		Check.eqD("tracks: 1/2", 0.5, inv.get());
		inv.set(0.1); // write-back: x = 1/0.1
		Check.eqD("RW write-back: x = 1/0.1", 10.0, x.get());
	}

	/** PB-40: PileDouble.divideRW must redirect writes to the operand. */
	static void pb40_doubleDivideRW() {
		Check.section("PB-40 PileDouble.divideRW write-back");
		IndependentDouble x = Piles.independent(8.0).build();
		SealDouble half = PileDouble.divideRW(x, 2.0);
		Check.eqD("8/2", 4.0, half.get());
		half.set(5.0); // write-back: x = 5*2
		Check.eqD("RW write-back: x = 5*2", 10.0, x.get());
	}

	/** PB-33: isQueueWorkerThread must compare the worker Thread, not the Future. */
	static void pb33_sequentialQueueWorkerThread() throws InterruptedException {
		Check.section("PB-33 SequentialQueue.isQueueWorkerThread");
		SequentialQueue q = new SequentialQueue("pile-test-queue");
		boolean[] onWorker = { false };
		CountDownLatch latch = new CountDownLatch(1);
		q.enqueue(() -> { onWorker[0] = q.isQueueWorkerThread(); latch.countDown(); });
		Check.that("task ran within 5s", latch.await(5, TimeUnit.SECONDS));
		Check.that("true inside the worker", onWorker[0]);
		Check.that("false on the main thread", !q.isQueueWorkerThread());
	}

	/** PB-31/32: STORE_NULL stores null as "" (enum/string) and escapes all-'\0' strings. */
	static void pb31_32_prefStoreNull() throws Exception {
		Check.section("PB-31/32 PrefInterop STORE_NULL round-trip");
		Preferences node = Preferences.userRoot().node("pile_test_" + System.nanoTime());
		try {
			LastValueRemembererString rs =
					PrefInterop.rememberString(node, "k", "def", NullBehavior.STORE_NULL);
			rs.storeLastValue(null);
			Check.eq("string null -> null", null, rs.recallLastValue());
			rs.storeLastValue("");
			Check.eq("string \"\" -> \"\" (verbatim, distinct from null)", "", rs.recallLastValue());
			rs.storeLastValue(" ");
			Check.eq("string \" \" (single space, verbatim)", " ", rs.recallLastValue());
			rs.storeLastValue("  leading");
			Check.eq("string \"  leading\" (verbatim)", "  leading", rs.recallLastValue());
			rs.storeLastValue("hello");
			Check.eq("string normal", "hello", rs.recallLastValue());

			Function<String, Color> resolver = Color::valueOf;
			LastValueRememberer<Color> re =
					PrefInterop.rememberEnum(node, "e", Color.RED, resolver, NullBehavior.STORE_NULL);
			re.storeLastValue(null);
			Check.eq("enum null -> null", null, re.recallLastValue());
			re.storeLastValue(Color.GREEN);
			Check.eq("enum normal", Color.GREEN, re.recallLastValue());
		} finally {
			node.removeNode();
		}
	}

	/** Preferences forbid U+0000: any '\0' (or backslash) in a stored string is escaped on store and recovered on recall. */
	static void prefNulEscape() throws Exception {
		Check.section("\\0 escape for Preferences-backed strings");
		Preferences node = Preferences.userRoot().node("pile_test_" + System.nanoTime());
		try {
			// rememberString, non-STORE_NULL mode: '\0' and backslash values round-trip (and don't throw)
			LastValueRemembererString ig = PrefInterop.rememberString(node, "ig", "def", NullBehavior.IGNORE);
			ig.storeLastValue("a\0b");
			Check.eq("IGNORE: a\\0b round-trips", "a\0b", ig.recallLastValue());
			ig.storeLastValue("c:\\path\\x");
			Check.eq("IGNORE: backslashes round-trip", "c:\\path\\x", ig.recallLastValue());
			ig.storeLastValue("plain");
			Check.eq("IGNORE: plain verbatim", "plain", ig.recallLastValue());

			// rememberString, STORE_NULL: '\0' values round-trip; null stays null; a real "" is not null
			LastValueRemembererString sn = PrefInterop.rememberString(node, "sn", "def", NullBehavior.STORE_NULL);
			sn.storeLastValue("x\0y");
			Check.eq("STORE_NULL: x\\0y round-trips", "x\0y", sn.recallLastValue());
			sn.storeLastValue(null);
			Check.eq("STORE_NULL: null stays null", null, sn.recallLastValue());
			sn.storeLastValue("");
			Check.eq("STORE_NULL: real \"\" is not null", "", sn.recallLastValue());

			// live stringPreference: setting a '\0' value must not throw and must persist through prefs
			IndependentString sp = PrefInterop.stringPreference(node, "sp", "def", NullBehavior.IGNORE);
			sp.set("p\0q");
			Check.eq("stringPreference: in-memory value", "p\0q", sp.get());
			IndependentString sp2 = PrefInterop.stringPreference(node, "sp", "def", NullBehavior.IGNORE);
			Check.eq("stringPreference: persisted + round-tripped via prefs", "p\0q", sp2.get());

			// invalid escape sequences (e.g. a hand-edited preferences store) are left verbatim, not corrupted
			node.put("raw1", "a\\xb"); // backslash-x: not a valid escape
			Check.eq("invalid escape \\x kept verbatim", "a\\xb",
					PrefInterop.rememberString(node, "raw1", "def", NullBehavior.IGNORE).recallLastValue());
			node.put("raw2", "ends\\"); // trailing backslash
			Check.eq("trailing backslash kept", "ends\\",
					PrefInterop.rememberString(node, "raw2", "def", NullBehavior.IGNORE).recallLastValue());
		} finally {
			node.removeNode();
		}
	}
}
