package com.cluehelper;

import com.cluehelper.model.Area;
import com.cluehelper.model.Step;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.route.Route;
import com.cluehelper.travel.Course;
import com.cluehelper.travel.OpenRows;
import com.cluehelper.travel.Transports;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Stream;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Colours the tiles round the player by what the way to the first step of the clue in hand costs, on foot and by the
 * rows open to the player, a colour for every ten ticks. The flood runs off the client thread; a frame only reads its
 * finished costs.
 */
class WalkCostOverlay extends Overlay
{
	private static final int TILES_DRAWN_EACH_WAY = 16;
	private static final int HALF_TICKS_A_BAND = 20;
	private static final float HUE_STEP_A_BAND = 0.09f;
	private static final int ALPHA = 80;
	private static final Color COURSE = new Color(255, 255, 255, 170);
	private static final Color CROSSING = new Color(255, 0, 255, 200);
	private static final Color RIDE = new Color(0, 255, 255, 200);
	private static final long NANOS_PER_MILLI = 1_000_000;
	private static final long NANOS_PER_MICRO = 1_000;
	private static final long BYTES_PER_KB = 1_000;
	private static final int BYTES_OF_AN_ARRAYS_HEAD = 16;
	private static final int BYTES_OF_A_REFERENCE = 4;
	private static final int FLOODS_AFTER_THE_FIRST = 5;

	@Inject
	private Client client;

	@Inject
	private ScheduledExecutorService executor;

	private List<Step> floodedFor = List.of();
	private OpenRows floodedWith;
	private long slowestJudgingMicros;
	private String rowsLine = "not judged yet";
	private volatile WalkCosts costs;
	private volatile Optional<Course> course = Optional.empty();
	private volatile Optional<Course> route = Optional.empty();
	private WorldPoint tileLastTick;
	private int ticksSinceStoodStill;
	private volatile String howItWasMade = "no clue in hand";
	private volatile String floodTimes = "no flood yet";
	private boolean firstFloodMade;
	private volatile boolean drawn = true;
	private int framesThisTick;
	private long nanosDrawingThisTick;
	private long slowestFrameNanosThisTick;

	@Inject
	private WalkCostOverlay()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	/**
	 * Called every tick on the client thread with the steps of the clue in hand. Judges every row, and floods only when
	 * the steps are others than last time or a row's yes or no has changed.
	 */
	void show(List<Step> steps, Walks walks, Transports transports, PlayerState player)
	{
		long beforeJudging = System.nanoTime();
		OpenRows rows = transports.openRows(player);
		long micros = (System.nanoTime() - beforeJudging) / NANOS_PER_MICRO;
		slowestJudgingMicros = Math.max(slowestJudgingMicros, micros);
		int open = ((BitSet) MapLines.fieldOf(rows, "open")).cardinality();
		int all = ((List<?>) MapLines.fieldOf(rows, "rows")).size();
		rowsLine = open + " open, " + (all - open) + " closed; judged in " + micros + " µs this tick, " + slowestJudgingMicros
			+ " µs at the slowest";
		if (steps.equals(floodedFor) && rows.equals(floodedWith))
		{
			return;
		}
		floodedFor = steps;
		floodedWith = rows;
		costs = null;
		course = Optional.empty();
		Optional<Area> area = steps.stream()
			.filter(step -> step.getArea() != null || step.getTile() != null)
			.findFirst()
			.map(WalkCostOverlay::areaOf);
		if (area.isEmpty())
		{
			howItWasMade = "no step with a place in hand";
			return;
		}
		howItWasMade = "flooding";
		boolean isTheFirst = !firstFloodMade;
		firstFloodMade = true;
		WorldPoint elsewhere = player.getTile();
		executor.execute(() ->
		{
			long before = System.nanoTime();
			Optional<WalkCosts> made = walks.costsTo(area.get(), rows);
			long millis = (System.nanoTime() - before) / NANOS_PER_MILLI;
			if (isTheFirst && made.isPresent())
			{
				floodTimes = "the first in " + millis + " ms, then " + millisOfFloodsAfterIt(walks, area.get(), rows, elsewhere)
					+ "; the costs hold " + bytesOf(made.get()) / BYTES_PER_KB + " kB";
			}
			costs = made.orElse(null);
			howItWasMade = made.map(reached -> reached.getTilesReached() + " tiles reached in " + millis + " ms on "
				+ Thread.currentThread().getName()).orElse("the plugin has no map yet");
		});
	}

	/** Every row closed to the player when the rows were last judged. */
	List<Transport> closedRows()
	{
		if (floodedWith == null)
		{
			return List.of();
		}
		List<?> rows = (List<?>) MapLines.fieldOf(floodedWith, "rows");
		BitSet open = (BitSet) MapLines.fieldOf(floodedWith, "open");
		List<Transport> closed = new ArrayList<>();
		for (int place = open.nextClearBit(0); place < rows.size(); place = open.nextClearBit(place + 1))
		{
			closed.add((Transport) rows.get(place));
		}
		return closed;
	}

	/** Draws the stretches of the route the plugin searched, on top of the course from the player's tile. */
	void showRoute(Optional<Route> searched)
	{
		route = searched.map(found -> new Course(found.getStretches()));
	}

	String rowsLine()
	{
		return rowsLine;
	}

	/**
	 * The area flooded five more times. `Walks` keeps only its last flood, so a flood to the player's own tile is made
	 * between two: its time is not counted. The last one leaves the area's costs kept, as the overlay expects.
	 */
	private static String millisOfFloodsAfterIt(Walks walks, Area area, OpenRows rows, WorldPoint elsewhere)
	{
		Area playersTile = new Area(List.of(new Area.Rectangle(
			elsewhere.getX(), elsewhere.getY(), elsewhere.getX(), elsewhere.getY(), elsewhere.getPlane())));
		List<String> millis = new ArrayList<>();
		for (int flood = 0; flood < FLOODS_AFTER_THE_FIRST; flood++)
		{
			walks.costsTo(playersTile, rows);
			long before = System.nanoTime();
			walks.costsTo(area, rows);
			millis.add(String.valueOf((System.nanoTime() - before) / NANOS_PER_MILLI));
		}
		return String.join(", ", millis) + " ms";
	}

	private static long bytesOf(WalkCosts costs)
	{
		short[][] costsOfRegionAndPlane = (short[][]) MapLines.fieldOf(costs, "costsOfRegionAndPlane");
		return BYTES_OF_AN_ARRAYS_HEAD + (long) costsOfRegionAndPlane.length * BYTES_OF_A_REFERENCE
			+ Stream.of(costsOfRegionAndPlane).filter(Objects::nonNull)
				.mapToLong(block -> BYTES_OF_AN_ARRAYS_HEAD + (long) block.length * Short.BYTES)
				.sum();
	}

	String floodTimesLine()
	{
		return floodTimes;
	}

	void draw(boolean isDrawn)
	{
		drawn = isDrawn;
	}

	/** Called every tick on the client thread: what the frames since the last tick spent in this overlay. */
	String framesLine()
	{
		String line = !drawn ? "overlay off"
			: framesThisTick == 0 ? "nothing drawn"
			: framesThisTick + " frames a tick, " + nanosDrawingThisTick / framesThisTick / NANOS_PER_MICRO + " µs each, "
				+ slowestFrameNanosThisTick / NANOS_PER_MICRO + " µs the slowest";
		framesThisTick = 0;
		nanosDrawingThisTick = 0;
		slowestFrameNanosThisTick = 0;
		return line + "; the client says " + client.getFPS() + " frames a second";
	}

	/** The cost from the player's tile to the first step of the clue in hand, in ticks. */
	String walkLine(WorldPoint playerTile)
	{
		WalkCosts made = costs;
		if (made == null)
		{
			return howItWasMade;
		}
		int halfTicks = made.from(playerTile.getX(), playerTile.getY(), playerTile.getPlane());
		return halfTicks == WalkCosts.NOT_REACHED ? "no way from here" : halfTicks / 2.0 + " ticks";
	}

	/**
	 * Called every tick: reads the course from the player's tile for the next frames, and gives the panel's "Course"
	 * line, each crossing and ride by name with the ticks up to it.
	 */
	String courseLine(WorldPoint playerTile)
	{
		WalkCosts made = costs;
		course = made == null ? Optional.empty() : made.courseFrom(playerTile);
		if (course.isEmpty())
		{
			return made == null ? howItWasMade : "no course from here";
		}
		List<String> named = new ArrayList<>();
		int halfTicksSoFar = 0;
		for (Course.Stretch stretch : course.get().getStretches())
		{
			WorldPoint first = stretch.getTiles().get(0);
			int costAtItsStart = made.from(first.getX(), first.getY(), first.getPlane());
			for (Course.Crossing crossing : stretch.getCrossings())
			{
				WorldPoint at = crossing.getTakenAt();
				int upToIt = halfTicksSoFar + costAtItsStart - made.from(at.getX(), at.getY(), at.getPlane());
				named.add(crossing.getRow().getName() + " at " + upToIt / 2.0);
			}
			if (stretch.getMove() != null)
			{
				named.add(stretch.getMove().getName() + " to " + stretch.getMove().getDestination() + " at " + halfTicksSoFar / 2.0);
			}
			halfTicksSoFar += stretch.getHalfTicks();
		}
		return (named.isEmpty() ? "on foot" : String.join(", ", named)) + "; " + halfTicksSoFar / 2.0 + " ticks in all";
	}

	/** Called every tick: the ticks since the player last stood on the same tile two ticks running, to set beside a cost. */
	String ticksSinceStoodStillLine(WorldPoint playerTile)
	{
		ticksSinceStoodStill = playerTile.equals(tileLastTick) ? 0 : ticksSinceStoodStill + 1;
		tileLastTick = playerTile;
		return String.valueOf(ticksSinceStoodStill);
	}

	String line(WorldPoint playerTile)
	{
		WalkCosts made = costs;
		if (made == null)
		{
			return howItWasMade;
		}
		int halfTicks = made.from(playerTile.getX(), playerTile.getY(), playerTile.getPlane());
		return (halfTicks == WalkCosts.NOT_REACHED ? "not reached" : halfTicks + " half ticks from here") + "; " + howItWasMade;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		WalkCosts made = costs;
		if (!drawn || made == null || client.getLocalPlayer() == null)
		{
			return null;
		}
		long before = System.nanoTime();
		WorldPoint player = client.getLocalPlayer().getWorldLocation();
		for (int east = -TILES_DRAWN_EACH_WAY; east <= TILES_DRAWN_EACH_WAY; east++)
		{
			for (int north = -TILES_DRAWN_EACH_WAY; north <= TILES_DRAWN_EACH_WAY; north++)
			{
				WorldPoint tile = player.dx(east).dy(north);
				int halfTicks = made.from(tile.getX(), tile.getY(), tile.getPlane());
				if (halfTicks != WalkCosts.NOT_REACHED)
				{
					fillTile(graphics, tile, colourOf(halfTicks));
				}
			}
		}
		course.ifPresent(read -> drawCourse(graphics, read));
		route.ifPresent(searched -> drawCourse(graphics, searched));
		long nanos = System.nanoTime() - before;
		framesThisTick++;
		nanosDrawingThisTick += nanos;
		slowestFrameNanosThisTick = Math.max(slowestFrameNanosThisTick, nanos);
		return null;
	}

	/** The course's tiles in white, the tile a crossing is taken at in magenta, the two ends of a ride in cyan. */
	private void drawCourse(Graphics2D graphics, Course drawn)
	{
		for (Course.Stretch stretch : drawn.getStretches())
		{
			Color colour = stretch.getMove() == null ? COURSE : RIDE;
			stretch.getTiles().forEach(tile -> fillTile(graphics, tile, colour));
			stretch.getCrossings().forEach(crossing -> fillTile(graphics, crossing.getTakenAt(), CROSSING));
		}
	}

	private static Color colourOf(int halfTicks)
	{
		Color band = Color.getHSBColor(halfTicks / HALF_TICKS_A_BAND * HUE_STEP_A_BAND, 1, 1);
		return new Color(band.getRed(), band.getGreen(), band.getBlue(), ALPHA);
	}

	private void fillTile(Graphics2D graphics, WorldPoint tile, Color colour)
	{
		LocalPoint inScene = LocalPoint.fromWorld(client.getTopLevelWorldView(), tile);
		Polygon outline = inScene == null ? null : Perspective.getCanvasTilePoly(client, inScene);
		if (outline != null)
		{
			graphics.setColor(colour);
			graphics.fill(outline);
		}
	}

	/** Where a step counts: its area, or its one tile as an area. */
	static Area areaOf(Step step)
	{
		if (step.getArea() != null)
		{
			return step.getArea();
		}
		WorldPoint tile = step.getTile();
		return new Area(List.of(new Area.Rectangle(tile.getX(), tile.getY(), tile.getX(), tile.getY(), tile.getPlane())));
	}
}
