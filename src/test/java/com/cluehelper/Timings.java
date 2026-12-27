package com.cluehelper;

import java.util.Locale;

/** The times of one thing done over and over, since they were last forgotten. */
class Timings
{
	private static final double NANOS_PER_MILLI = 1_000_000;

	private int count;
	private long nanos;
	private long slowestNanos;

	void time(Runnable task)
	{
		long before = System.nanoTime();
		task.run();
		long took = System.nanoTime() - before;
		count++;
		nanos += took;
		slowestNanos = Math.max(slowestNanos, took);
	}

	void forget()
	{
		count = 0;
		nanos = 0;
		slowestNanos = 0;
	}

	double meanMillis()
	{
		return count == 0 ? 0 : nanos / NANOS_PER_MILLI / count;
	}

	double slowestMillis()
	{
		return slowestNanos / NANOS_PER_MILLI;
	}

	String inWords(String what)
	{
		return count == 0 ? "no " + what + " yet"
			: String.format(Locale.ROOT, "%.3f ms mean, %.3f ms slowest, %d %s", meanMillis(), slowestMillis(), count, what);
	}
}
