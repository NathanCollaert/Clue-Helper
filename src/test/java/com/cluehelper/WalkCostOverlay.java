package com.cluehelper;

import com.cluehelper.model.Area;
import com.cluehelper.model.Step;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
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
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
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
	private static final long NANOS_PER_MILLI = 1_000_000;
	private static final long NANOS_PER_MICRO = 1_000;

	@Inject
	private Client client;

	@Inject
	private ScheduledExecutorService executor;

	private List<Step> floodedFor = List.of();
	private OpenRows floodedWith;
	private long slowestJudgingMicros;
	private String rowsLine = "not judged yet";
	private volatile WalkCosts costs;
	private volatile String howItWasMade = "no clue in hand";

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
		int all = ((List<?>) MapLines.fieldOf(transports, "followedOnAWalk")).size();
		rowsLine = open + " open, " + (all - open) + " closed; judged in " + micros + " µs this tick, " + slowestJudgingMicros
			+ " µs at the slowest";
		if (steps.equals(floodedFor) && rows.equals(floodedWith))
		{
			return;
		}
		floodedFor = steps;
		floodedWith = rows;
		costs = null;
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
		executor.execute(() ->
		{
			long before = System.nanoTime();
			Optional<WalkCosts> made = walks.costsTo(area.get(), rows);
			long millis = (System.nanoTime() - before) / NANOS_PER_MILLI;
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

	String rowsLine()
	{
		return rowsLine;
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
		if (made == null || client.getLocalPlayer() == null)
		{
			return null;
		}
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
		return null;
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
	private static Area areaOf(Step step)
	{
		if (step.getArea() != null)
		{
			return step.getArea();
		}
		WorldPoint tile = step.getTile();
		return new Area(List.of(new Area.Rectangle(tile.getX(), tile.getY(), tile.getX(), tile.getY(), tile.getPlane())));
	}
}
