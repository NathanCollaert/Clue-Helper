package com.cluehelper;

import java.util.concurrent.*;
import javax.inject.Singleton;

/**
 * The plugin's own thread for loading its data, planning and searching walks. RuneLite's shared executor runs other
 * plugins' tasks too, and one that blocks it (a hiscores request timing out) held a plan back for twenty seconds. One
 * thread keeps every job in the order it was submitted. It is never shut down: a job queued as the plugin stops (a data
 * load, a search) still runs, so no future is left unfinished for the next start to wait on.
 */
@Singleton
public class BackgroundThread implements Executor
{
	private static final String NAME = "clue-helper";

	final ExecutorService thread = Executors.newSingleThreadExecutor(job ->
	{
		Thread daemon = new Thread(job, NAME);
		daemon.setDaemon(true);
		return daemon;
	});

	@Override
	public void execute(Runnable job)
	{
		thread.execute(job);
	}
}
