package com.cluehelper.perf;

import com.cluehelper.ClueHelperPlugin;
import com.cluehelper.link.ClueLink;
import com.cluehelper.route.RunnerClock;
import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.GameTick;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;

/**
 * Dev only, {@code ::ch-meter}: the plugin's own part of the client thread, measured at its entry points. Every
 * {@code @Subscribe} handler of the plugin is registered again through a wrapper at its own priority, and every overlay
 * is swapped for a {@link TimedOverlay}; each call's wall time and allocated bytes are kept per entry point, and summed
 * per game tick and per frame. Work on other threads (config changes from the Swing thread) is passed through untimed.
 *
 * <p>{@code ::ch-meter <scenario> [ticks]} starts a window at the next tick and reports it after {@value #SCENARIO_TICKS}
 * ticks or the count given; {@code ::ch-meter} alone reports the window open now. Reports go to the log and to
 * {@code build/perf/meter.txt}. The meter's own cost per call is measured on the first window and stated in each report.
 */
@Slf4j
public final class PluginMeter
{
	public static final String COMMAND = "ch-meter";
	private static final String TAG = "[CH-METER]";
	private static final int SCENARIO_TICKS = 500;
	private static final int OVERHEAD_CALLS = 200_000;
	private static final int TOP_ENTRIES = 25;
	private static final double TICK_MS = 600;
	private static final double FRAME_OVER_MS = 5;
	private static final double NANOS_PER_MS = 1e6;
	private static final String BACKGROUND_THREAD = "clue-helper";
	private static final com.sun.management.ThreadMXBean THREADS = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

	private final Client client;
	private final EventBus eventBus;
	private final OverlayManager overlayManager;
	private final PluginManager pluginManager;
	private final ClueHelperPlugin plugin;
	private final ClueLink clueLink;
	private final RunnerClock runners;
	private final File reports;
	private final Map<String, Entry> entries = new LinkedHashMap<>();
	private final List<EventBus.Subscriber> subscribers = new ArrayList<>();
	private final List<TimedOverlay> overlays = new ArrayList<>();
	private Window window;
	private String pendingName;
	private int pendingTicks;
	private int depth;
	private long overheadNanos = -1;

	public PluginMeter(Client client, EventBus eventBus, OverlayManager overlayManager, PluginManager pluginManager, ClueHelperPlugin plugin,
		ClueLink clueLink, RunnerClock runners, File reports)
	{
		this.client = client;
		this.eventBus = eventBus;
		this.overlayManager = overlayManager;
		this.pluginManager = pluginManager;
		this.plugin = plugin;
		this.clueLink = clueLink;
		this.runners = runners;
		this.reports = reports;
		pendingName = "since start";
	}

	/** Takes the plugin's place on the event bus and in the overlay manager. The plugin must be running. */
	public synchronized void install()
	{
		if (!subscribers.isEmpty())
		{
			return;
		}
		eventBus.unregister(plugin);
		for (Method method : ClueHelperPlugin.class.getMethods())
		{
			Subscribe subscribe = method.getAnnotation(Subscribe.class);
			if (subscribe != null)
			{
				subscribers.add(register(method, subscribe.priority()));
			}
		}
		for (Overlay overlay : pluginOverlays())
		{
			TimedOverlay timed = new TimedOverlay(overlay, entry(overlay.getClass().getSimpleName() + ".render"), this);
			overlayManager.remove(overlay);
			overlayManager.add(timed);
			overlays.add(timed);
		}
		log.info("{} timing {} handlers and {} overlays; JVM {} {}", TAG, subscribers.size(), overlays.size(), System.getProperty("java.vm.version"),
			ManagementFactory.getRuntimeMXBean().getInputArguments());
	}

	/** Gives the plugin its own subscribers and overlays back, if it still runs. */
	public synchronized void uninstall()
	{
		subscribers.forEach(eventBus::unregister);
		subscribers.clear();
		for (TimedOverlay timed : overlays)
		{
			overlayManager.remove(timed);
			if (pluginManager.isPluginActive(plugin))
			{
				overlayManager.add(timed.getOverlay());
			}
		}
		overlays.clear();
		if (pluginManager.isPluginActive(plugin))
		{
			eventBus.register(plugin);
		}
	}

	/** Turned off, the plugin's overlays and handlers leave with the wrappers; turned on, they are wrapped again. */
	@Subscribe
	public void onPluginChanged(PluginChanged event)
	{
		if (event.getPlugin() != plugin)
		{
			return;
		}
		if (event.isLoaded())
		{
			install();
		}
		else
		{
			synchronized (this)
			{
				subscribers.forEach(eventBus::unregister);
				subscribers.clear();
				overlays.forEach(overlayManager::remove);
				overlays.clear();
			}
		}
	}

	/** Client thread. */
	public void command(String[] arguments)
	{
		if (arguments.length == 0)
		{
			if (window != null)
			{
				report(window);
			}
			pendingName = "after report";
			pendingTicks = 0;
			return;
		}
		pendingName = arguments[0];
		pendingTicks = arguments.length > 1 ? Integer.parseInt(arguments[1]) : SCENARIO_TICKS;
		log.info("{} '{}' starts at the next tick, for {} ticks", TAG, pendingName, pendingTicks);
	}

	@Subscribe(priority = Float.MAX_VALUE)
	public void onGameTick(GameTick tick)
	{
		if (overheadNanos < 0)
		{
			overheadNanos = measureOverhead();
		}
		if (window != null)
		{
			window.closeTick();
			if (window.limit > 0 && window.ticks.size >= window.limit)
			{
				report(window);
				pendingName = pendingName == null ? "after " + window.name : pendingName;
				window = null;
			}
		}
		if (pendingName != null)
		{
			window = new Window(pendingName, pendingTicks, client.getTickCount());
			pendingName = null;
			pendingTicks = 0;
		}
	}

	@Subscribe(priority = Float.MAX_VALUE)
	public void onBeforeRender(BeforeRender event)
	{
		if (window != null)
		{
			window.closeFrame();
		}
	}

	/** Runs {@code work}, kept under {@code entry} when on the client thread. */
	<T> T time(Entry entry, Supplier<T> work)
	{
		if (!client.isClientThread())
		{
			return work.get();
		}
		long thread = Thread.currentThread().getId();
		boolean outermost = depth++ == 0;
		long bytes0 = THREADS.getThreadAllocatedBytes(thread);
		long started = System.nanoTime();
		try
		{
			return work.get();
		}
		finally
		{
			long nanos = System.nanoTime() - started;
			long bytes = THREADS.getThreadAllocatedBytes(thread) - bytes0;
			depth--;
			if (window != null)
			{
				entry.add(nanos, bytes, client.getTickCount());
				if (outermost)
				{
					window.add(nanos, bytes);
				}
			}
		}
	}

	private EventBus.Subscriber register(Method method, float priority)
	{
		MethodHandle handler;
		try
		{
			handler = MethodHandles.publicLookup().unreflect(method).bindTo(plugin);
		}
		catch (IllegalAccessException e)
		{
			throw new IllegalStateException("can't call " + method.getName(), e);
		}
		Entry entry = entry(method.getName());
		@SuppressWarnings("unchecked")
		Class<Object> event = (Class<Object>) method.getParameterTypes()[0];
		Consumer<Object> timed = posted -> time(entry, () -> call(handler, posted));
		return eventBus.register(event, timed, priority);
	}

	private static Object call(MethodHandle handler, Object event)
	{
		try
		{
			handler.invoke(event);
			return null;
		}
		catch (RuntimeException | Error e)
		{
			throw e;
		}
		catch (Throwable e)
		{
			throw new IllegalStateException("handler failed", e);
		}
	}

	private Entry entry(String name)
	{
		return entries.computeIfAbsent(name, Entry::new);
	}

	/** The meter's cost per timed call: an empty call timed, against the same call untimed. */
	private long measureOverhead()
	{
		Entry empty = new Entry("empty");
		Window saved = window;
		window = new Window("overhead", 0, 0);
		Supplier<Object> nothing = () -> null;
		for (int warm = 0; warm < OVERHEAD_CALLS; warm++)
		{
			time(empty, nothing);
		}
		long started = System.nanoTime();
		for (int i = 0; i < OVERHEAD_CALLS; i++)
		{
			time(empty, nothing);
		}
		long timed = System.nanoTime() - started;
		window = saved;
		long overhead = timed / OVERHEAD_CALLS;
		log.info("{} the meter costs {} ns a call", TAG, overhead);
		return overhead;
	}

	private List<Overlay> pluginOverlays()
	{
		try
		{
			Method overlays = ClueHelperPlugin.class.getDeclaredMethod("overlays");
			overlays.setAccessible(true);
			return Arrays.asList((Overlay[]) overlays.invoke(plugin));
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("can't read the plugin's overlays", e);
		}
	}

	private void report(Window done)
	{
		List<String> lines = done.report();
		lines.forEach(line -> log.info("{} {}", TAG, line));
		try
		{
			Files.createDirectories(reports.getParentFile().toPath());
			lines.add("");
			Files.write(reports.toPath(), lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			log.warn("{} can't write {}", TAG, reports, e);
		}
	}

	private static long backgroundThread()
	{
		return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals(BACKGROUND_THREAD)).mapToLong(Thread::getId)
			.findFirst().orElse(-1);
	}

	private static long[] collections()
	{
		long count = 0;
		long millis = 0;
		for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans())
		{
			count += Math.max(0, collector.getCollectionCount());
			millis += Math.max(0, collector.getCollectionTime());
		}
		return new long[]{count, millis};
	}

	private static String ms(double nanos)
	{
		return String.format(Locale.ROOT, "%.3f", nanos / NANOS_PER_MS);
	}

	/** One handler or overlay: its calls, total and worst time, and bytes, in the open window. */
	static final class Entry
	{
		final String name;
		long calls;
		long nanos;
		long bytes;
		long worstNanos;
		int worstTick;

		Entry(String name)
		{
			this.name = name;
		}

		void add(long callNanos, long callBytes, int tick)
		{
			calls++;
			nanos += callNanos;
			bytes += callBytes;
			if (callNanos > worstNanos)
			{
				worstNanos = callNanos;
				worstTick = tick;
			}
		}

		void clear()
		{
			calls = 0;
			nanos = 0;
			bytes = 0;
			worstNanos = 0;
			worstTick = 0;
		}
	}

	/** A growable list of longs, so a frame's sum is kept without boxing. */
	private static final class Samples
	{
		long[] values = new long[1 << 15];
		int size;
		int worstAt;

		void add(long value)
		{
			if (size == values.length)
			{
				values = Arrays.copyOf(values, size * 2);
			}
			if (value > values[worstAt] || size == 0)
			{
				worstAt = size;
			}
			values[size++] = value;
		}

		long[] sorted()
		{
			long[] sorted = Arrays.copyOf(values, size);
			Arrays.sort(sorted);
			return sorted;
		}

		long countOver(double nanos)
		{
			return Arrays.stream(values, 0, size).filter(v -> v > nanos).count();
		}

		static long at(long[] sorted, double fraction)
		{
			return sorted.length == 0 ? 0 : sorted[Math.min(sorted.length - 1, (int) Math.floor(fraction * sorted.length))];
		}
	}

	/** The ticks and frames since a scenario began, with the threads' and collectors' counters at its start. */
	private final class Window
	{
		final String name;
		final int limit;
		final int startTick;
		final long startNanos = System.nanoTime();
		final Samples ticks = new Samples();
		final Samples frames = new Samples();
		final long clientThread = Thread.currentThread().getId();
		final long background = backgroundThread();
		final long clientCpu0 = THREADS.getThreadCpuTime(clientThread);
		final long clientBytes0 = THREADS.getThreadAllocatedBytes(clientThread);
		final long backgroundCpu0 = background < 0 ? 0 : THREADS.getThreadCpuTime(background);
		final long backgroundBytes0 = background < 0 ? 0 : THREADS.getThreadAllocatedBytes(background);
		final long[] collections0 = collections();
		long tickNanos;
		long frameNanos;
		long pluginBytes;
		int clueTicks;

		Window(String name, int limit, int startTick)
		{
			this.name = name;
			this.limit = limit;
			this.startTick = startTick;
			entries.values().forEach(Entry::clear);
			runners.reset();
		}

		void add(long nanos, long bytes)
		{
			tickNanos += nanos;
			frameNanos += nanos;
			pluginBytes += bytes;
		}

		void closeTick()
		{
			ticks.add(tickNanos);
			tickNanos = 0;
			clueTicks += clueLink.hasStep() ? 1 : 0;
		}

		void closeFrame()
		{
			frames.add(frameNanos);
			frameNanos = 0;
		}

		List<String> report()
		{
			int tickCount = Math.max(1, ticks.size);
			double seconds = (System.nanoTime() - startNanos) / 1e9;
			long[] tickSorted = ticks.sorted();
			long[] frameSorted = frames.sorted();
			List<String> lines = new ArrayList<>();
			lines.add(String.format(Locale.ROOT, "'%s' from tick %d: %d ticks, %d frames (%.1f fps), a clue held %d of the ticks; canvas %dx%d, GPU %s",
				name, startTick, ticks.size, frames.size, frames.size / seconds, clueTicks, client.getCanvasWidth(), client.getCanvasHeight(),
				pluginManager.getPlugins().stream().anyMatch(p -> p.getName().equals("GPU") && pluginManager.isPluginActive(p)) ? "on" : "off"));
			lines.add(String.format(Locale.ROOT, "plugin per tick: median %s, p99 %s, worst %s ms at tick %d; mean %.2f%% of a 600 ms tick",
				ms(Samples.at(tickSorted, 0.5)), ms(Samples.at(tickSorted, 0.99)), ms(ticks.size == 0 ? 0 : ticks.values[ticks.worstAt]),
				startTick + ticks.worstAt + 1, 100.0 * Arrays.stream(tickSorted).sum() / tickCount / NANOS_PER_MS / TICK_MS));
			lines.add(String.format(Locale.ROOT, "plugin per frame: median %s, p99 %s, worst %s ms; %d frames over %.0f ms",
				ms(Samples.at(frameSorted, 0.5)), ms(Samples.at(frameSorted, 0.99)), ms(frames.size == 0 ? 0 : frames.values[frames.worstAt]),
				frames.countOver(FRAME_OVER_MS * NANOS_PER_MS), FRAME_OVER_MS));
			long calls = entries.values().stream().mapToLong(e -> e.calls).sum();
			lines.add(String.format(Locale.ROOT, "meter's own cost: %d ns a call, %d calls a tick, so about %s ms a tick of the figures above",
				overheadNanos, calls / tickCount, ms((double) overheadNanos * calls / tickCount)));
			entries.values().stream().max(Comparator.comparingLong(e -> e.worstNanos)).ifPresent(worst ->
				lines.add(String.format(Locale.ROOT, "worst single call: %s, %s ms at tick %d", worst.name, ms(worst.worstNanos), worst.worstTick)));
			addThreads(lines, tickCount, seconds);
			runners.summaries().entrySet().stream().filter(e -> e.getValue().getRun().getCount() > 0).forEach(e -> lines.add(String.format(Locale.ROOT,
				"runner '%s': %.1f jobs per 100 ticks; queue %s; run %s; cpu %s; hand-back %s", e.getKey(), 100.0 * e.getValue().getRun().getCount() / tickCount,
				e.getValue().getQueue(), e.getValue().getRun(), e.getValue().getCpu(), e.getValue().getHandBack())));
			lines.add(String.format(Locale.ROOT, "%-34s %8s %10s %9s %9s %9s", "entry point", "calls", "total ms", "mean µs", "worst ms", "KB a call"));
			entries.values().stream().filter(e -> e.calls > 0).sorted(Comparator.comparingLong((Entry e) -> e.nanos).reversed()).limit(TOP_ENTRIES)
				.forEach(e -> lines.add(String.format(Locale.ROOT, "%-34s %8d %10.1f %9.1f %9.3f %9.2f", e.name, e.calls, e.nanos / NANOS_PER_MS,
					e.nanos / 1e3 / e.calls, e.worstNanos / NANOS_PER_MS, e.bytes / 1024.0 / e.calls)));
			return lines;
		}

		private void addThreads(List<String> lines, int tickCount, double seconds)
		{
			long[] collections = collections();
			MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
			long clientBytes = THREADS.getThreadAllocatedBytes(clientThread) - clientBytes0;
			long backgroundBytes = background < 0 ? 0 : THREADS.getThreadAllocatedBytes(background) - backgroundBytes0;
			lines.add(String.format(Locale.ROOT, "allocated by the plugin: %.1f KB a tick on the client thread, %.1f KB a tick on its own; %.1f MB a minute in all",
				pluginBytes / 1024.0 / tickCount, backgroundBytes / 1024.0 / tickCount, (pluginBytes + backgroundBytes) / 1048576.0 / seconds * 60));
			lines.add(String.format(Locale.ROOT, "whole client thread (game and every plugin): cpu %s ms a tick, %.1f KB a tick",
				ms((double) (THREADS.getThreadCpuTime(clientThread) - clientCpu0) / tickCount), clientBytes / 1024.0 / tickCount));
			lines.add(String.format(Locale.ROOT, "plugin's own thread: cpu %s ms a tick",
				background < 0 ? "-" : ms((double) (THREADS.getThreadCpuTime(background) - backgroundCpu0) / tickCount)));
			lines.add(String.format(Locale.ROOT, "collections %d, %d ms paused; heap %d of %d MB committed, max %d MB", collections[0] - collections0[0],
				collections[1] - collections0[1], heap.getUsed() >> 20, heap.getCommitted() >> 20, heap.getMax() >> 20));
		}
	}
}
