package com.cluehelper.route;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.IntSupplier;
import lombok.extern.slf4j.Slf4j;

/**
 * Dev only: times every job of the plugin's planner runners in three parts, the wait for the plugin's one background
 * thread, the run on it (wall and CPU), and the wait for the client thread to take the result back. It swaps each
 * runner's two executors for timing ones, so nothing in main knows. Each route plan shown or made ahead is also written
 * as a row of {@code build/perf/plans-<start>.tsv}, numbered from the client's start, so the cold plans can be read.
 */
@Slf4j
public final class RunnerClock
{
	private static final String TAG = "[CH-RUNNERS]";
	private static final String PLAN_RUNNER = "plan";
	private static final com.sun.management.ThreadMXBean THREADS = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
	private static final double NANOS_PER_MS = 1e6;

	private final Map<String, Timings> runners = new LinkedHashMap<>();
	private final File planRows;
	private int plansSinceStart;

	public RunnerClock(File planRows)
	{
		this.planRows = planRows;
		writeRow("plan\ttick\tqueueMs\trunMs\tcpuMs\thandBackMs\tsearchMs\tlabels\tstep");
	}

	/** The runner a service keeps in {@code field}, where the field is not in this package. */
	public void time(String name, Object owner, String field)
	{
		time(name, (PlannerRunner) read(owner.getClass(), owner, field));
	}

	/** Swaps {@code runner}'s executors for timing ones; its jobs are counted under {@code name}. */
	public void time(String name, PlannerRunner runner)
	{
		Timings timings = runners.computeIfAbsent(name, n -> new Timings());
		Executor background = (Executor) read(PlannerRunner.class, runner, "background");
		Executor clientThread = (Executor) read(PlannerRunner.class, runner, "clientThread");
		replace(runner, "background", (Executor) job ->
		{
			long queued = System.nanoTime();
			background.execute(() -> timings.run(queued, job));
		});
		replace(runner, "clientThread", (Executor) task ->
		{
			long queued = System.nanoTime();
			clientThread.execute(() ->
			{
				timings.lastHandBack = System.nanoTime() - queued;
				timings.handBack.add(timings.lastHandBack);
				task.run();
			});
		});
	}

	/** The route planner's runner, its start-walk runner, and the planner's input listener for the per-plan rows. */
	public Runnable timeRoutes(RoutePlanner routes, ThreeStepScorer scorer, IntSupplier tick)
	{
		time(PLAN_RUNNER, routes, "runner");
		time("start walk", routes, "startRunner");
		time("three-step", scorer, "runner");
		return routes.addInputListener((plan, input) -> onPlan(plan, tick.getAsInt()));
	}

	/** Client thread, inside the plan's hand-back. */
	private void onPlan(Plan plan, int tick)
	{
		Timings timings = runners.get(PLAN_RUNNER);
		writeRow(String.format(Locale.ROOT, "%d\t%d\t%.1f\t%.1f\t%.1f\t%.1f\t%.1f\t%d\t%s", ++plansSinceStart, tick, timings.lastQueue / NANOS_PER_MS,
			timings.lastRun / NANOS_PER_MS, timings.lastCpu / NANOS_PER_MS, timings.lastHandBack / NANOS_PER_MS, plan.getSearchNanos() / NANOS_PER_MS,
			plan.getLabels(), plan.getStepKey()));
	}

	/** A copy of every runner's numbers since the last {@link #reset}, by runner name. */
	public synchronized Map<String, Summary> summaries()
	{
		Map<String, Summary> summaries = new LinkedHashMap<>();
		runners.forEach((name, timings) -> summaries.put(name, timings.summary()));
		return summaries;
	}

	public synchronized void reset()
	{
		runners.values().forEach(Timings::clear);
	}

	private synchronized void writeRow(String row)
	{
		try
		{
			Files.createDirectories(planRows.getParentFile().toPath());
			Files.write(planRows.toPath(), List.of(row), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			log.warn("{} can't write {}", TAG, planRows, e);
		}
	}

	/** The services keep their runners private; the clock is the only thing that reaches in. */
	private static Object read(Class<?> type, Object owner, String name)
	{
		try
		{
			Field field = type.getDeclaredField(name);
			field.setAccessible(true);
			return field.get(owner);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("no field " + name + " in " + type.getSimpleName(), e);
		}
	}

	private static void replace(PlannerRunner runner, String name, Executor executor)
	{
		try
		{
			Field field = PlannerRunner.class.getDeclaredField(name);
			field.setAccessible(true);
			field.set(runner, executor);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("can't time the runner's " + name, e);
		}
	}

	/** Times in nanoseconds; the lists are read and cleared under the clock's lock, written on the threads that time. */
	private final class Timings
	{
		final List<Long> queue = Collections.synchronizedList(new ArrayList<>());
		final List<Long> run = Collections.synchronizedList(new ArrayList<>());
		final List<Long> cpu = Collections.synchronizedList(new ArrayList<>());
		final List<Long> handBack = Collections.synchronizedList(new ArrayList<>());
		volatile long lastQueue;
		volatile long lastRun;
		volatile long lastCpu;
		volatile long lastHandBack;

		void run(long queued, Runnable job)
		{
			long started = System.nanoTime();
			long cpu0 = THREADS.getCurrentThreadCpuTime();
			try
			{
				job.run();
			}
			finally
			{
				lastQueue = started - queued;
				lastRun = System.nanoTime() - started;
				lastCpu = THREADS.getCurrentThreadCpuTime() - cpu0;
				queue.add(lastQueue);
				run.add(lastRun);
				cpu.add(lastCpu);
			}
		}

		Summary summary()
		{
			return new Summary(Percentiles.of(queue), Percentiles.of(run), Percentiles.of(cpu), Percentiles.of(handBack));
		}

		void clear()
		{
			queue.clear();
			run.clear();
			cpu.clear();
			handBack.clear();
		}
	}

	/** One runner's jobs: how long each waited for the thread, ran, used the CPU, and waited to be taken back. */
	@lombok.Value
	public static class Summary
	{
		Percentiles queue;
		Percentiles run;
		Percentiles cpu;
		Percentiles handBack;
	}

	/** Count, median, 95th and 99th percentile and worst of a list of nanosecond times, in ms. */
	@lombok.Value
	public static class Percentiles
	{
		int count;
		double median;
		double p95;
		double p99;
		double worst;
		double total;

		static Percentiles of(List<Long> nanos)
		{
			long[] sorted;
			synchronized (nanos)
			{
				sorted = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
			}
			if (sorted.length == 0)
			{
				return new Percentiles(0, 0, 0, 0, 0, 0);
			}
			return new Percentiles(sorted.length, at(sorted, 0.5), at(sorted, 0.95), at(sorted, 0.99), sorted[sorted.length - 1] / NANOS_PER_MS,
				Arrays.stream(sorted).sum() / NANOS_PER_MS);
		}

		private static double at(long[] sorted, double fraction)
		{
			return sorted[Math.min(sorted.length - 1, (int) Math.floor(fraction * sorted.length))] / NANOS_PER_MS;
		}

		@Override
		public String toString()
		{
			return String.format(Locale.ROOT, "n %d, median %.1f, p95 %.1f, p99 %.1f, worst %.1f ms", count, median, p95, p99, worst);
		}
	}
}
