package com.cluehelper;

import com.cluehelper.guide.MenuLines;
import com.cluehelper.guide.SceneObjects;
import com.cluehelper.guide.StepGuide;
import com.cluehelper.player.PlayerModel;
import com.cluehelper.player.PlayerSnapshot;
import com.cluehelper.player.RuneModel;
import com.cluehelper.poh.HouseOwnership;
import com.cluehelper.poh.PohService;
import com.cluehelper.route.Ground;
import com.cluehelper.route.LoadedScene;
import com.cluehelper.route.RoutePlanner;
import com.cluehelper.route.SceneDoors;
import com.cluehelper.route.StageTarget;
import com.cluehelper.route.StepNeeds;
import com.cluehelper.route.WalkCosts;
import com.cluehelper.route.WalkData;
import com.cluehelper.route.WalkGates;
import com.cluehelper.step.Step;
import com.cluehelper.transport.AvailabilityEngine;
import com.cluehelper.transport.AvailabilityService;
import java.lang.management.ManagementFactory;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.ObjectID;
import net.runelite.client.eventbus.Subscribe;

/**
 * B65 probe, {@code ::ch-perf}: times each piece of client-thread work the PERF items name against the live scene,
 * then counts over the next {@value #WINDOW_TICKS} ticks how often the plugin did the costly things (new snapshots,
 * judgements, plans, start walks) and what the client and background threads spent.
 */
@Slf4j
final class PerfWatch
{
	static final String COMMAND = "ch-perf";
	private static final String TAG = "[CH-PERF]";
	private static final int WINDOW_TICKS = 100;
	private static final int RUNS = 20;
	private static final int COINS = 995;
	private static final com.sun.management.ThreadMXBean THREADS = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

	private final Client client;
	private final Map<Class<?>, Object> services;
	private int ticksLeft;
	private long startVersion;
	private int judged;
	private int plans;
	private int startWalks;
	private Object lastCarried;
	private Object lastTrigger;
	private Object lastStart;
	private long clientCpu0;
	private long clientAlloc0;
	private long backgroundCpu0;
	private long backgroundAlloc0;
	private long clientThreadId;

	PerfWatch(Client client, Map<Class<?>, Object> services)
	{
		this.client = client;
		this.services = services;
	}

	/** Client thread. */
	void start()
	{
		clientThreadId = Thread.currentThread().getId();
		timeEach();
		ticksLeft = WINDOW_TICKS;
		judged = 0;
		plans = 0;
		startWalks = 0;
		PlayerSnapshot snapshot = service(PlayerModel.class).getSnapshot();
		startVersion = snapshot == null ? 0 : snapshot.getVersion();
		lastCarried = service(AvailabilityService.class).getCarried();
		lastTrigger = field(service(RoutePlanner.class), "lastTrigger");
		lastStart = service(RoutePlanner.class).getStart();
		clientCpu0 = THREADS.getThreadCpuTime(clientThreadId);
		clientAlloc0 = THREADS.getThreadAllocatedBytes(clientThreadId);
		long background = backgroundThread();
		backgroundCpu0 = background < 0 ? 0 : THREADS.getThreadCpuTime(background);
		backgroundAlloc0 = background < 0 ? 0 : THREADS.getThreadAllocatedBytes(background);
		log.info("{} counting over {} ticks", TAG, WINDOW_TICKS);
	}

	@Subscribe(priority = -Float.MAX_VALUE)
	public void onGameTick(GameTick tick)
	{
		if (ticksLeft <= 0)
		{
			return;
		}
		Object carried = service(AvailabilityService.class).getCarried();
		judged += carried != lastCarried ? 1 : 0;
		lastCarried = carried;
		Object trigger = field(service(RoutePlanner.class), "lastTrigger");
		plans += trigger != lastTrigger && trigger != null ? 1 : 0;
		lastTrigger = trigger;
		Object start = service(RoutePlanner.class).getStart();
		startWalks += start != lastStart && start != null ? 1 : 0;
		lastStart = start;
		if (--ticksLeft == 0)
		{
			report();
		}
	}

	private void report()
	{
		PlayerSnapshot snapshot = service(PlayerModel.class).getSnapshot();
		long versions = snapshot == null ? 0 : snapshot.getVersion() - startVersion;
		long background = backgroundThread();
		log.info("{} per {} ticks: {} new snapshots, {} judgements, {} plans submitted, {} start walks", TAG, WINDOW_TICKS, versions,
			judged, plans, startWalks);
		log.info("{} client thread: cpu {} ms per tick, alloc {} KB per tick", TAG,
			ms((THREADS.getThreadCpuTime(clientThreadId) - clientCpu0) / WINDOW_TICKS),
			(THREADS.getThreadAllocatedBytes(clientThreadId) - clientAlloc0) / 1024 / WINDOW_TICKS);
		if (background >= 0)
		{
			log.info("{} background thread: cpu {} ms per tick, alloc {} KB per tick", TAG,
				ms((THREADS.getThreadCpuTime(background) - backgroundCpu0) / WINDOW_TICKS),
				(THREADS.getThreadAllocatedBytes(background) - backgroundAlloc0) / 1024 / WINDOW_TICKS);
		}
	}

	private void timeEach()
	{
		WorldView view = client.getTopLevelWorldView();
		Player local = client.getLocalPlayer();
		WalkData data = service(RoutePlanner.class).getWalk();
		PlayerSnapshot snapshot = service(PlayerModel.class).getSnapshot();
		RuneModel runes = service(PlayerModel.class).getRuneModel();
		if (view == null || local == null || data == null || snapshot == null || runes == null)
		{
			log.info("{} not ready", TAG);
			return;
		}
		WorldPoint at = local.getWorldLocation();
		SceneObjects objects = service(SceneObjects.class);
		SceneDoors doors = service(SceneDoors.class);
		AvailabilityService availability = service(AvailabilityService.class);
		AvailabilityEngine engine = new AvailabilityEngine(runes, availability::itemName);
		long now = AvailabilityService.nowMinutes();
		log.info("{} at {}, instance {}, catalog {} rows, banked snapshot {}", TAG, at, view.isInstance(), availability.getCatalog().getTeleports().size(),
			availability.getBankedSnapshot() != null);

		time("PERF-6 SceneObjects.find(glowing pillar)", () -> call(objects, "find", Set.of(ObjectID.WILDERNESS_PORTAL_STONE_GLOWING)));
		time("PERF-6 SceneObjects.banksNear(3)", () -> call(objects, "banksNear", at, 3));
		time("PERF-6 SceneObjects.groundItemTiles(coins)", () -> call(objects, "groundItemTiles", COINS));
		time("PERF-3 LoadedScene.captureLoaded", () -> LoadedScene.captureLoaded(view));
		LoadedScene captured = LoadedScene.captureLoaded(view);
		time("PERF-3 SceneDoors.withDoorsOpen", () -> doors.withDoorsOpen(view, captured, view.isInstance() ? null : data.getTable()));
		LoadedScene opened = doors.withDoorsOpen(view, captured, view.isInstance() ? null : data.getTable());
		Ground ground = view.isInstance() ? Ground.sceneOnly(opened)
			: Ground.world(data.getMap(), opened, data.getTable(), service(RoutePlanner.class).openRows());
		time("PERF-2/4 WalkCosts.from", () -> WalkCosts.from(ground, at));
		WalkCosts walk = WalkCosts.from(ground, at);
		time("PERF-10 RoutePlanner.nearest", () -> callStatic(RoutePlanner.class, "nearest", data.getTable(), walk));
		time("PERF-3 new WalkGates", () -> new WalkGates(data.getTable(), snapshot, engine, now));
		time("PERF-1 judge carried", () -> engine.carried(availability.getCatalog().getTeleports(), snapshot, now));
		PlayerSnapshot banked = availability.getBankedSnapshot();
		if (banked != null)
		{
			time("PERF-1 judge banked", () -> engine.carried(availability.getCatalog().getTeleports(), banked, now));
		}
		time("PERF-8 StageTarget.owned", () -> StageTarget.owned(snapshot, banked));
		Step travel = service(RoutePlanner.class).travelStep();
		if (travel != null)
		{
			time("PERF-10 StepNeeds.of", () -> service(StepNeeds.class).of(travel));
		}
		time("PERF-11 PohService.findPieces", () -> call(service(PohService.class), "findPieces", view));
		time("PERF-11 HouseOwnership.strip", () -> callStatic(HouseOwnership.class, "strip", "<col=ffffff>Walk here</col>"));
		Object highlights = field(service(StepGuide.class), "highlights");
		Object target = call(highlights, "getMenuTarget");
		time("PERF-7 MenuLines.lineWidgets", () -> call(service(MenuLines.class), "lineWidgets", target));
	}

	private void time(String what, Supplier<Object> work)
	{
		long thread = Thread.currentThread().getId();
		work.get();
		long[] nanos = new long[RUNS];
		long bytes = 0;
		for (int i = 0; i < RUNS; i++)
		{
			long a0 = THREADS.getThreadAllocatedBytes(thread);
			long t0 = System.nanoTime();
			work.get();
			nanos[i] = System.nanoTime() - t0;
			bytes += THREADS.getThreadAllocatedBytes(thread) - a0;
		}
		Arrays.sort(nanos);
		log.info("{} {}: median {} ms, max {} ms, {} KB a call", TAG, what, ms(nanos[RUNS / 2]), ms(nanos[RUNS - 1]), bytes / 1024 / RUNS);
	}

	private static String ms(long nanos)
	{
		return String.format("%.3f", nanos / 1e6);
	}

	@SuppressWarnings("unchecked")
	private <T> T service(Class<T> type)
	{
		return (T) services.get(type);
	}

	private static long backgroundThread()
	{
		return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals("clue-helper")).mapToLong(Thread::getId)
			.findFirst().orElse(-1);
	}

	private static Object field(Object owner, String name)
	{
		try
		{
			Field field = owner.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return field.get(owner);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException(name, e);
		}
	}

	private static Object call(Object owner, String name, Object... args)
	{
		return invoke(owner.getClass(), owner, name, args);
	}

	private static Object callStatic(Class<?> type, String name, Object... args)
	{
		return invoke(type, null, name, args);
	}

	private static Object invoke(Class<?> type, Object owner, String name, Object... args)
	{
		for (Method method : type.getDeclaredMethods())
		{
			if (method.getName().equals(name) && method.getParameterCount() == args.length)
			{
				try
				{
					method.setAccessible(true);
					return method.invoke(owner, args);
				}
				catch (ReflectiveOperationException e)
				{
					throw new IllegalStateException(name, e);
				}
			}
		}
		throw new IllegalStateException("no method " + name);
	}
}
