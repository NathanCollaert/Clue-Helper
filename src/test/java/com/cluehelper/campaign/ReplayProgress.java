package com.cluehelper.campaign;

/** A line every few steps of a long replay, which build.gradle lets through to the console. */
final class ReplayProgress
{
	private static final int EVERY = 25;

	private final String what;
	private final int total;
	private final long started = System.nanoTime();

	ReplayProgress(String what, int total)
	{
		this.what = what;
		this.total = total;
	}

	void done(int count)
	{
		if (count % EVERY == 0 || count == total)
		{
			System.out.println("[progress] " + what + " " + count + "/" + total + " (" + 100 * count / total + "%), "
				+ (System.nanoTime() - started) / 1_000_000_000 + "s");
		}
	}
}
