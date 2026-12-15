package com.cluehelper;

import com.cluehelper.model.Area;
import com.cluehelper.model.Step;
import com.cluehelper.travel.WalkCosts;
import com.cluehelper.travel.Walks;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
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
 * Colours the tiles round the player by what the walk to the first step of the clue in hand costs, a colour for every
 * ten ticks. The flood runs once for a clue, off the client thread; a frame only reads its finished costs.
 */
class WalkCostOverlay extends Overlay
{
	private static final int TILES_DRAWN_EACH_WAY = 16;
	private static final int HALF_TICKS_A_BAND = 20;
	private static final float HUE_STEP_A_BAND = 0.09f;
	private static final int ALPHA = 80;
	private static final long NANOS_PER_MILLI = 1_000_000;

	@Inject
	private Client client;

	@Inject
	private ScheduledExecutorService executor;

	private List<Step> floodedFor = List.of();
	private volatile WalkCosts costs;
	private volatile String howItWasMade = "no clue in hand";

	@Inject
	private WalkCostOverlay()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	/** Called every tick with the steps of the clue in hand: floods only when they are other steps than last time. */
	void show(List<Step> steps, Walks walks)
	{
		if (steps.equals(floodedFor))
		{
			return;
		}
		floodedFor = steps;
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
			Optional<WalkCosts> made = walks.costsTo(area.get());
			long millis = (System.nanoTime() - before) / NANOS_PER_MILLI;
			costs = made.orElse(null);
			howItWasMade = made.map(reached -> reached.getTilesReached() + " tiles reached in " + millis + " ms on "
				+ Thread.currentThread().getName()).orElse("the plugin has no map yet");
		});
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
