package com.cluehelper.ui;

import com.cluehelper.link.ClueLink;
import com.cluehelper.link.StepChange;
import com.cluehelper.player.PlayerModel;
import com.cluehelper.player.PositionRules;
import com.cluehelper.route.RoutePlanner;
import com.cluehelper.route.RunnerClock;
import com.cluehelper.step.Step;
import com.google.inject.Injector;
import java.lang.reflect.Field;
import java.util.*;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.GameStateChanged;
import net.runelite.client.eventbus.Subscribe;

/**
 * Dev only: how long from a new step, or a landing, to the first frame whose path line starts at the player, in stages
 * stamped at the frame each became visible. A landing's scene load is the game's time; the rest is the plugin's. Each
 * span is logged and handed to the timeline as a {@code latency} line. The walk line can be searched again once the
 * landing's scene has loaded; a line that changes within {@value #CORRECTED_WINDOW_MS} ms of the first is reported as
 * corrected. A scene load with no tile jump (walking into the next part of the map) is reported as a scene load.
 */
@Slf4j
public final class LineLatency
{
	private static final String TAG = "[CH-LATENCY]";
	private static final int LINE_STARTS_WITHIN_TILES = 2;
	private static final long GIVE_UP_MS = 20_000;
	private static final long CORRECTED_WINDOW_MS = 10_000;
	/** A tile jump this soon after a scene load began is the same landing. */
	private static final long SAME_LANDING_MS = 5_000;
	private static final double NANOS_PER_MS = 1e6;

	private final Client client;
	private final RoutePlanner routes;
	private final PlayerModel player;
	private final WalkLine walkLine;
	private final GuideOverlay guideOverlay;
	private final Field box;
	private final Consumer<Map<String, Object>> timeline;
	private final List<Runnable> unregister = new ArrayList<>();
	private Span span;
	private boolean coldDone;
	private WorldPoint lastTile;

	public LineLatency(Client client, Injector plugin, Consumer<Map<String, Object>> timeline)
	{
		this.client = client;
		this.routes = plugin.getInstance(RoutePlanner.class);
		this.player = plugin.getInstance(PlayerModel.class);
		this.walkLine = plugin.getInstance(WalkLine.class);
		this.guideOverlay = plugin.getInstance(GuideOverlay.class);
		this.box = boxField();
		this.timeline = timeline;
		unregister.add(plugin.getInstance(ClueLink.class).addListener(this::onStepChange));
	}

	/** The walk line's two runners, beside the planner's. */
	public void timeWalkRunners(RunnerClock clock)
	{
		clock.time("walk line", walkLine, "runner");
		clock.time("landing walk", walkLine, "landingRunner");
	}

	public void stop()
	{
		unregister.forEach(Runnable::run);
		unregister.clear();
	}

	private void onStepChange(StepChange change, Step step)
	{
		if (change == StepChange.NEW && step != null)
		{
			begin("step " + step.getKey());
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOADING && span == null)
		{
			begin("scene load");
			span.loading = true;
		}
		else if (event.getGameState() == GameState.LOGGED_IN && span != null && span.loading && !span.stages.containsKey("scene"))
		{
			span.stamp("scene");
		}
	}

	/** Each frame, before it is drawn: what changed since the frame before is what this frame shows. */
	@Subscribe(priority = Float.MAX_VALUE)
	public void onBeforeRender(BeforeRender event)
	{
		WorldPoint tile = tile();
		if (PositionRules.teleported(lastTile, tile))
		{
			onTileJump();
		}
		lastTile = tile;
		if (span != null)
		{
			follow(span, tile);
		}
	}

	private void onTileJump()
	{
		if (span != null && span.loading && span.elapsedMs() < SAME_LANDING_MS)
		{
			span.what = "landing";
			span.stampOnce("tile");
			return;
		}
		begin("landing");
	}

	private void follow(Span span, WorldPoint tile)
	{
		span.stampOnChange("start", routes.getStart());
		span.stampOnChange("plan", routes.getPlan());
		span.stampOnChange("box", shownBox());
		List<WorldPoint> walk = walkLine.getWalk();
		if (!walk.isEmpty())
		{
			span.stampOnChange("walk", walk);
		}
		if (!span.stages.containsKey("line") && span.stages.containsKey("walk") && startsAt(walkLine.getAhead(), tile))
		{
			span.stamp("line");
			span.lineWalk = walk;
		}
		else if (span.stages.containsKey("line") && walk != span.lineWalk && !walk.isEmpty() && !span.stages.containsKey("corrected"))
		{
			span.stamp("corrected");
		}
		long elapsed = span.elapsedMs();
		boolean lineSettled = span.stages.containsKey("line") && elapsed - span.stages.get("line") / NANOS_PER_MS > CORRECTED_WINDOW_MS;
		if (lineSettled || span.stages.containsKey("corrected") || elapsed > GIVE_UP_MS)
		{
			finish(span);
		}
	}

	private void begin(String what)
	{
		if (span != null)
		{
			finish(span);
		}
		span = new Span(what, client.getTickCount(), !coldDone);
		coldDone = true;
		span.seen.put("start", routes.getStart());
		span.seen.put("plan", routes.getPlan());
		span.seen.put("box", shownBox());
		span.seen.put("walk", walkLine.getWalk());
	}

	private void finish(Span done)
	{
		span = null;
		Map<String, Object> line = new LinkedHashMap<>();
		line.put("span", done.what);
		line.put("startTick", done.tick);
		line.put("cold", done.cold);
		done.stages.forEach((stage, nanos) -> line.put(stage + "Ms", Math.round(nanos / NANOS_PER_MS)));
		Long scene = done.stages.get("scene");
		Long drawn = done.stages.get("line");
		if (drawn != null)
		{
			long plugin = drawn - (scene == null ? 0 : scene);
			line.put("gameMs", scene == null ? 0 : Math.round(scene / NANOS_PER_MS));
			line.put("pluginMs", Math.round(plugin / NANOS_PER_MS));
		}
		else
		{
			line.put("noLine", true);
		}
		timeline.accept(line);
		log.info("{} {}", TAG, line);
	}

	private WorldPoint tile()
	{
		Player local = client.getLocalPlayer();
		return local == null ? null : local.getWorldLocation();
	}

	private boolean startsAt(List<WorldPoint> ahead, WorldPoint at)
	{
		WorldPoint scene = player.sceneTile();
		WorldPoint from = scene != null ? scene : at;
		return !ahead.isEmpty() && from != null && PositionRules.near(ahead.get(0), from, LINE_STARTS_WITHIN_TILES);
	}

	private Object shownBox()
	{
		try
		{
			return box == null ? null : box.get(guideOverlay);
		}
		catch (IllegalAccessException e)
		{
			throw new IllegalStateException("can't read the guide box", e);
		}
	}

	private static Field boxField()
	{
		try
		{
			Field field = GuideOverlay.class.getDeclaredField("box");
			field.setAccessible(true);
			return field;
		}
		catch (NoSuchFieldException e)
		{
			log.warn("{} GuideOverlay has no field 'box': the box stage won't be stamped", TAG);
			return null;
		}
	}

	/** One step or landing, with each stage's time since it began, in nanoseconds. */
	private static final class Span
	{
		/** A scene load becomes a landing once the player's tile jumps. */
		String what;
		final int tick;
		final boolean cold;
		final long began = System.nanoTime();
		final Map<String, Long> stages = new LinkedHashMap<>();
		final Map<String, Object> seen = new HashMap<>();
		boolean loading;
		List<WorldPoint> lineWalk;

		Span(String what, int tick, boolean cold)
		{
			this.what = what;
			this.tick = tick;
			this.cold = cold;
		}

		void stamp(String stage)
		{
			stages.put(stage, System.nanoTime() - began);
		}

		void stampOnce(String stage)
		{
			stages.putIfAbsent(stage, System.nanoTime() - began);
		}

		/** The first time {@code now} is no longer what it was when the span began. */
		void stampOnChange(String stage, Object now)
		{
			if (!stages.containsKey(stage) && now != seen.get(stage))
			{
				stamp(stage);
			}
		}

		long elapsedMs()
		{
			return Math.round((System.nanoTime() - began) / NANOS_PER_MS);
		}
	}
}
