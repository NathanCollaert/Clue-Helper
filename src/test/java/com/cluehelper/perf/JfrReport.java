package com.cluehelper.perf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

/**
 * {@code gradlew jfrReport -Pjfr=<file> [-Pfrom=<s>] [-Pto=<s>]}: reads a flight recording of a dev client and prints the
 * plugin's share of each thread's execution samples and allocation, its hot spots, and the collector's work. A sample
 * is the plugin's when the outermost Clue Helper frame on its stack is a class of {@code src/main}; one whose outermost
 * frame is a dev class is the dev harness's; the perf run's wrappers are looked through. RuneLite's work on the
 * plugin's behalf (drawing what it outlines) counts as the plugin's, as it does for a player.
 */
public final class JfrReport
{
	private static final String PLUGIN_PACKAGE = "com.cluehelper.";
	/** The meter's and the clock's wrappers: the plugin's frame under them is the entry point. */
	private static final List<String> SEE_THROUGH = List.of("com.cluehelper.perf.", "com.cluehelper.route.RunnerClock");
	private static final int TOP = 15;
	private static final int THREADS = 8;
	private static final long SECONDS_PER_MINUTE = 60;
	private static final double MB = 1024 * 1024;

	private final Set<String> mainClasses;
	private final Set<String> devClasses;
	private final Instant from;
	private final Instant to;
	private final Instant start;
	private final Map<String, int[]> samplesByThread = new HashMap<>();
	private final Map<String, Map<Long, int[]>> minutesByThread = new HashMap<>();
	private final Map<String, Map<String, Integer>> entryPoints = new HashMap<>();
	private final Map<String, Map<String, Integer>> innermostPlugin = new HashMap<>();
	private final Map<String, Map<String, Integer>> topFrames = new HashMap<>();
	private final Map<String, Integer> devFrames = new HashMap<>();
	private final Map<String, int[]> nativeByThread = new HashMap<>();
	private final Map<String, Map<String, Integer>> nativeEntryPoints = new HashMap<>();
	private final Map<String, long[]> bytesByThread = new HashMap<>();
	private final Map<String, Long> allocationEntryPoints = new HashMap<>();
	private final Map<String, long[]> threadAllocated = new HashMap<>();
	private final List<String> conditions = new ArrayList<>();
	private final List<Long> heapAfterGc = new ArrayList<>();
	private final List<long[]> heapInFirstMinutes = new ArrayList<>();
	private long collections;
	private Duration paused = Duration.ZERO;
	private Duration longestPause = Duration.ZERO;
	private long committedMax;

	private JfrReport(Set<String> mainClasses, Set<String> devClasses, Instant start, Instant from, Instant to)
	{
		this.mainClasses = mainClasses;
		this.devClasses = devClasses;
		this.start = start;
		this.from = from;
		this.to = to;
	}

	public static void main(String[] args) throws IOException
	{
		Path recording = Paths.get(args[0]);
		Set<String> mainClasses = classesIn(Paths.get(args[1]));
		Set<String> devClasses = classesIn(Paths.get(args[2]));
		Instant[] span = span(recording);
		Instant from = args.length > 3 && !args[3].isEmpty() ? span[0].plusSeconds(Long.parseLong(args[3])) : span[0];
		Instant to = args.length > 4 && !args[4].isEmpty() ? span[0].plusSeconds(Long.parseLong(args[4])) : span[1];
		JfrReport report = new JfrReport(mainClasses, devClasses, span[0], from, to);
		try (RecordingFile file = new RecordingFile(recording))
		{
			while (file.hasMoreEvents())
			{
				report.read(file.readEvent());
			}
		}
		report.print(recording, span);
	}

	private void read(RecordedEvent event)
	{
		String type = event.getEventType().getName();
		if (isCondition(type))
		{
			conditions.add(describe(event));
			return;
		}
		if (event.getStartTime().isBefore(from) || event.getStartTime().isAfter(to))
		{
			return;
		}
		switch (type)
		{
			case "jdk.ExecutionSample":
				onSample(event);
				break;
			case "jdk.NativeMethodSample":
				onNativeSample(event);
				break;
			case "jdk.ObjectAllocationSample":
				onAllocation(event);
				break;
			case "jdk.ThreadAllocationStatistics":
				onThreadAllocated(event);
				break;
			case "jdk.GarbageCollection":
				onCollection(event);
				break;
			case "jdk.GCHeapSummary":
				onHeap(event);
				break;
			default:
				break;
		}
	}

	private static boolean isCondition(String type)
	{
		return type.equals("jdk.JVMInformation") || type.equals("jdk.GCConfiguration") || type.equals("jdk.CPUInformation")
			|| type.equals("jdk.GCHeapConfiguration");
	}

	private static String describe(RecordedEvent event)
	{
		switch (event.getEventType().getName())
		{
			case "jdk.JVMInformation":
				return "JVM " + event.getString("jvmVersion") + "; arguments " + event.getString("jvmArguments");
			case "jdk.GCConfiguration":
				return "collectors " + event.getString("youngCollector") + " / " + event.getString("oldCollector");
			case "jdk.CPUInformation":
				return "CPU " + event.getString("cpu").trim() + ", " + event.getInt("cores") + " cores, " + event.getInt("hwThreads") + " hardware threads";
			default:
				return "heap max " + event.getLong("maxSize") / (1 << 20) + " MB, initial " + event.getLong("initialSize") / (1 << 20) + " MB";
		}
	}

	private void onSample(RecordedEvent event)
	{
		String thread = threadName(event.getThread("sampledThread"));
		Owner owner = owner(event.getStackTrace());
		int[] counts = samplesByThread.computeIfAbsent(thread, t -> new int[3]);
		counts[0]++;
		long minute = Duration.between(start, event.getStartTime()).getSeconds() / SECONDS_PER_MINUTE;
		int[] perMinute = minutesByThread.computeIfAbsent(thread, t -> new TreeMap<>()).computeIfAbsent(minute, m -> new int[2]);
		perMinute[0]++;
		if (owner.isPlugin)
		{
			counts[1]++;
			perMinute[1]++;
			count(entryPoints, thread, owner.outermost);
			count(innermostPlugin, thread, owner.innermost);
			count(topFrames, thread, owner.top);
		}
		else if (owner.isDev)
		{
			counts[2]++;
			devFrames.merge(owner.outermost, 1, Integer::sum);
		}
	}

	/** A thread in native code (Java2D drawing text and shapes, the GL calls): the execution sampler never sees it. */
	private void onNativeSample(RecordedEvent event)
	{
		String thread = threadName(event.getThread("sampledThread"));
		Owner owner = owner(event.getStackTrace());
		int[] counts = nativeByThread.computeIfAbsent(thread, t -> new int[2]);
		counts[0]++;
		if (owner.isPlugin)
		{
			counts[1]++;
			count(nativeEntryPoints, thread, owner.outermost + " > " + owner.top);
		}
	}

	private void onAllocation(RecordedEvent event)
	{
		String thread = threadName(event.getThread("eventThread"));
		long weight = event.getLong("weight");
		Owner owner = owner(event.getStackTrace());
		long[] bytes = bytesByThread.computeIfAbsent(thread, t -> new long[2]);
		bytes[0] += weight;
		if (owner.isPlugin)
		{
			bytes[1] += weight;
			allocationEntryPoints.merge(thread + " | " + owner.outermost, weight, Long::sum);
		}
	}

	/** Exact bytes per thread, from the first and last periodic reading in the window. */
	private void onThreadAllocated(RecordedEvent event)
	{
		long[] firstAndLast = threadAllocated.computeIfAbsent(threadName(event.getThread("thread")), t -> new long[]{-1, 0});
		long allocated = event.getLong("allocated");
		if (firstAndLast[0] < 0)
		{
			firstAndLast[0] = allocated;
		}
		firstAndLast[1] = allocated;
	}

	private void onCollection(RecordedEvent event)
	{
		collections++;
		paused = paused.plus(event.getDuration("sumOfPauses"));
		Duration longest = event.getDuration("longestPause");
		longestPause = longest.compareTo(longestPause) > 0 ? longest : longestPause;
	}

	private void onHeap(RecordedEvent event)
	{
		long used = event.getLong("heapUsed");
		long committed = event.getValue("heapSpace.committedSize");
		committedMax = Math.max(committedMax, committed);
		if ("After GC".equals(event.getString("when")))
		{
			heapAfterGc.add(used);
		}
		long second = Duration.between(start, event.getStartTime()).getSeconds();
		if (second < 2 * SECONDS_PER_MINUTE)
		{
			heapInFirstMinutes.add(new long[]{second, used, "After GC".equals(event.getString("when")) ? 1 : 0});
		}
	}

	/** Who a stack belongs to: the plugin, the dev harness, or neither. */
	private Owner owner(RecordedStackTrace stack)
	{
		Owner owner = new Owner();
		if (stack == null)
		{
			return owner;
		}
		List<RecordedFrame> frames = stack.getFrames();
		owner.top = frames.isEmpty() ? "?" : name(frames.get(0));
		for (RecordedFrame frame : frames)
		{
			String type = outerClass(frame.getMethod().getType().getName());
			if (!type.startsWith(PLUGIN_PACKAGE) || SEE_THROUGH.stream().anyMatch(type::startsWith) || isLambda(frame))
			{
				continue;
			}
			boolean main = mainClasses.contains(type);
			if (owner.innermost == null && main)
			{
				owner.innermost = name(frame);
			}
			owner.outermost = name(frame);
			owner.isPlugin = main;
			owner.isDev = !main && devClasses.contains(type);
		}
		return owner;
	}

	private void print(Path recording, Instant[] span)
	{
		System.out.printf("Recording %s, %s to %s (%d s); window %d s to %d s%n", recording.getFileName(), span[0], span[1],
			Duration.between(span[0], span[1]).getSeconds(), Duration.between(start, from).getSeconds(), Duration.between(start, to).getSeconds());
		conditions.stream().distinct().forEach(line -> System.out.println("  " + line));
		System.out.println();
		System.out.println("Execution samples by thread (plugin = outermost Clue Helper frame in src/main):");
		List<String> busiest = samplesByThread.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<String, int[]> e) -> e.getValue()[0]).reversed())
			.limit(THREADS).map(Map.Entry::getKey).collect(Collectors.toList());
		for (String thread : busiest)
		{
			int[] counts = samplesByThread.get(thread);
			System.out.printf("  %-28s %7d samples, plugin %6d (%.1f%%), dev harness %d%n", thread, counts[0], counts[1], percent(counts[1], counts[0]),
				counts[2]);
		}
		samplesByThread.keySet().stream().filter(t -> !busiest.contains(t) && samplesByThread.get(t)[1] > 0).forEach(thread ->
			System.out.printf("  %-28s %7d samples, plugin %6d%n", thread, samplesByThread.get(thread)[0], samplesByThread.get(thread)[1]));
		for (String thread : pluginThreads())
		{
			System.out.println();
			System.out.println("Thread '" + thread + "', plugin share per minute:");
			minutesByThread.get(thread).forEach((minute, counts) ->
				System.out.printf("  minute %3d: %5d of %6d samples, %.1f%%%n", minute, counts[1], counts[0], percent(counts[1], counts[0])));
			printTop("  entry points (outermost plugin frame):", entryPoints.get(thread));
			printTop("  innermost plugin frame:", innermostPlugin.get(thread));
			printTop("  top frame (where the time went, RuneLite and the JDK included):", topFrames.get(thread));
		}
		System.out.println();
		System.out.println("Native method samples by thread (every 20 ms, threads in native code only):");
		nativeByThread.entrySet().stream().filter(e -> e.getValue()[1] > 0).forEach(e -> System.out.printf("  %-28s %7d samples, plugin %6d (%.1f%%)%n",
			e.getKey(), e.getValue()[0], e.getValue()[1], percent(e.getValue()[1], e.getValue()[0])));
		nativeEntryPoints.forEach((thread, counts) -> printTop("  '" + thread + "' native, by entry point > native method:", counts));
		if (!devFrames.isEmpty())
		{
			printTop("Dev harness samples, by outermost dev frame (not counted as the plugin's):", devFrames);
		}
		printAllocation();
		printCollector();
		System.out.println();
		System.out.println("What this can't see: a sampler every 10-20 ms gives a share, never the worst single tick or frame (the perf run's"
			+ " ::ch-meter does); a thread waiting (I/O, locks) is not sampled; execution samples miss native code, so drawing text"
			+ " shows only under native samples; allocation samples are weighted estimates.");
	}

	private List<String> pluginThreads()
	{
		return samplesByThread.entrySet().stream().filter(e -> e.getValue()[1] > 0)
			.sorted(Comparator.comparingInt((Map.Entry<String, int[]> e) -> e.getValue()[1]).reversed()).map(Map.Entry::getKey).collect(Collectors.toList());
	}

	private void printAllocation()
	{
		System.out.println();
		System.out.println("Allocation, sampled (weight in MB), by thread:");
		bytesByThread.entrySet().stream().sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> e.getValue()[0]).reversed()).limit(THREADS)
			.forEach(e -> System.out.printf("  %-28s %9.0f MB, plugin %8.0f MB (%.1f%%)%n", e.getKey(), e.getValue()[0] / MB, e.getValue()[1] / MB,
				percent(e.getValue()[1], e.getValue()[0])));
		System.out.println("  by entry point:");
		allocationEntryPoints.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(TOP)
			.forEach(e -> System.out.printf("    %8.0f MB  %s%n", e.getValue() / MB, e.getKey()));
		System.out.println("Allocation, exact per thread over the window (ThreadAllocationStatistics):");
		threadAllocated.entrySet().stream().sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> e.getValue()[1] - e.getValue()[0]).reversed())
			.limit(THREADS).forEach(e -> System.out.printf("  %-28s %9.0f MB%n", e.getKey(), (e.getValue()[1] - e.getValue()[0]) / MB));
	}

	private void printCollector()
	{
		System.out.println();
		long[] after = heapAfterGc.stream().mapToLong(Long::longValue).sorted().toArray();
		System.out.printf("Collector: %d collections, %d ms paused, longest pause %d ms; heap committed at most %.0f MB%n", collections, paused.toMillis(),
			longestPause.toMillis(), committedMax / MB);
		if (after.length > 0)
		{
			System.out.printf("Heap used after a collection: least %.0f MB, median %.0f MB, most %.0f MB%n", after[0] / MB, after[after.length / 2] / MB,
				after[after.length - 1] / MB);
		}
		if (!heapInFirstMinutes.isEmpty())
		{
			System.out.printf("First two minutes of the recording: peak used %.0f MB; used after each collection:%n",
				heapInFirstMinutes.stream().mapToLong(h -> h[1]).max().orElse(0) / MB);
			System.out.println("  " + heapInFirstMinutes.stream().filter(h -> h[2] == 1).map(h -> String.format(Locale.ROOT, "%ds %.0f", h[0], h[1] / MB))
				.collect(Collectors.joining(", ")));
		}
	}

	private static void printTop(String title, Map<String, Integer> counts)
	{
		if (counts == null)
		{
			return;
		}
		int total = counts.values().stream().mapToInt(Integer::intValue).sum();
		System.out.println(title);
		counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(TOP)
			.forEach(e -> System.out.printf("    %6d %5.1f%%  %s%n", e.getValue(), percent(e.getValue(), total), e.getKey()));
	}

	private static void count(Map<String, Map<String, Integer>> byThread, String thread, String frame)
	{
		byThread.computeIfAbsent(thread, t -> new HashMap<>()).merge(frame, 1, Integer::sum);
	}

	private static double percent(long part, long whole)
	{
		return whole == 0 ? 0 : 100.0 * part / whole;
	}

	private static String threadName(RecordedThread thread)
	{
		return thread == null ? "?" : thread.getJavaName() != null ? thread.getJavaName() : thread.getOSName();
	}

	private static String name(RecordedFrame frame)
	{
		String type = frame.getMethod().getType().getName();
		return type.substring(type.lastIndexOf('.') + 1) + "." + frame.getMethod().getName();
	}

	/** A lambda's frame only forwards to the method it was made from, which is the frame named. */
	private static boolean isLambda(RecordedFrame frame)
	{
		return frame.getMethod().getType().getName().contains("$$Lambda");
	}

	private static String outerClass(String type)
	{
		int nested = type.indexOf('$');
		return nested < 0 ? type : type.substring(0, nested);
	}

	/** The first and last event time of the recording. */
	private static Instant[] span(Path recording) throws IOException
	{
		Instant first = Instant.MAX;
		Instant last = Instant.MIN;
		try (RecordingFile file = new RecordingFile(recording))
		{
			while (file.hasMoreEvents())
			{
				Instant at = file.readEvent().getStartTime();
				first = at.isBefore(first) ? at : first;
				last = at.isAfter(last) ? at : last;
			}
		}
		return new Instant[]{first, last};
	}

	/** Top-level class names under a compiled classes folder. */
	private static Set<String> classesIn(Path folder) throws IOException
	{
		try (Stream<Path> files = Files.walk(folder))
		{
			return files.filter(f -> f.toString().endsWith(".class"))
				.map(f -> outerClass(folder.relativize(f).toString().replace('\\', '.').replace('/', '.').replaceAll("\\.class$", "")))
				.collect(Collectors.toSet());
		}
	}

	/** Where a sample or an allocation belongs. */
	private static final class Owner
	{
		boolean isPlugin;
		boolean isDev;
		String outermost;
		String innermost;
		String top;
	}
}
