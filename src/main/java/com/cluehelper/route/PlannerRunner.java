package com.cluehelper.route;

import com.cluehelper.BackgroundThread;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.*;
import javax.inject.*;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.callback.ClientThread;

/**
 * Runs planner jobs off the client thread and hands only the latest job's result back to it.
 * Each submit supersedes every earlier one: a superseded job is skipped if it hasn't started,
 * and its result is dropped if it has. Nothing is ever interrupted or slept on.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class PlannerRunner
{
	final Executor background;
	final Executor clientThread;
	final AtomicLong generation = new AtomicLong();
	volatile long finishedGeneration;

	@Inject
	public PlannerRunner(BackgroundThread executor, ClientThread clientThread)
	{
		this(executor, clientThread::invoke);
	}

	/**
	 * @param job reads snapshot data only, never the client
	 * @param onResult runs on the client thread, only if no newer job was submitted meanwhile
	 */
	public <T> void submit(Supplier<T> job, Consumer<T> onResult)
	{
		long id = generation.incrementAndGet();
		try
		{
			background.execute(() -> run(id, job, onResult));
		}
		catch (RejectedExecutionException e)
		{
			finishIfLatest(id);
			throw e;
		}
	}

	public synchronized void cancelAll()
	{
		finishedGeneration = generation.incrementAndGet();
	}

	public boolean isWorking()
	{
		return finishedGeneration != generation.get();
	}

	private <T> void run(long id, Supplier<T> job, Consumer<T> onResult)
	{
		if (isSuperseded(id))
		{
			return;
		}
		T result;
		try
		{
			result = job.get();
		}
		catch (RuntimeException e)
		{
			log.warn("planner job failed", e);
			finishIfLatest(id);
			return;
		}
		catch (Error e)
		{
			finishIfLatest(id);
			throw e;
		}
		if (isSuperseded(id))
		{
			return;
		}
		clientThread.execute(() ->
		{
			if (finishIfLatest(id))
			{
				onResult.accept(result);
			}
		});
	}

	private boolean isSuperseded(long id)
	{
		return id != generation.get();
	}

	private synchronized boolean finishIfLatest(long id)
	{
		if (isSuperseded(id))
		{
			return false;
		}
		finishedGeneration = id;
		return true;
	}
}
