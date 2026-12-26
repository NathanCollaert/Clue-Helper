package com.cluehelper.step;

import com.cluehelper.player.Remembered;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.eventbus.*;

/** Watches the game for what only the step in hand asks: a question to answer, a box to solve. */
@Singleton
public class StepWatcher
{
	private static final String ANSWER_ASKED = "answer asked";
	private static final String BOX_SOLVED = "box solved";
	/** The chat's input while the game asks a number. */
	private static final int NUMBER_ASKED = 7;
	private static final int PUZZLE_PIECES = 24;

	@Inject
	Client client;

	@Inject
	EventBus eventBus;

	@Inject
	Remembered remembered;

	public void start()
	{
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
	}

	public Set<String> seenNow()
	{
		return client.getVarcIntValue(VarClientID.MESLAYERMODE) == NUMBER_ASKED ? Set.of(ANSWER_ASKED) : Set.of();
	}

	/** The game sends a puzzle box's pieces when it opens and after each move. */
	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() == InventoryID.TRAIL_PUZZLEINV)
		{
			learnIsSolved(isInOrder(event.getItemContainer().getItems()));
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		Widget lights = client.getWidget(InterfaceID.LightPuzzle.LIGHTS);
		if (lights != null && lights.getDynamicChildren().length > 0)
		{
			learnIsSolved(Stream.of(lights.getDynamicChildren()).allMatch(light -> light.getItemId() == ItemID.TRAIL_LIGHT_LIT));
		}
	}

	/** The pieces of a picture have ids that go up from its first corner to its last, where the gap belongs. */
	static boolean isInOrder(Item[] pieces)
	{
		return pieces.length >= PUZZLE_PIECES && pieces[0].getId() > 0
			&& IntStream.range(1, PUZZLE_PIECES).allMatch(place -> pieces[place - 1].getId() < pieces[place].getId());
	}

	private void learnIsSolved(boolean solved)
	{
		remembered.learn(BOX_SOLVED, solved ? 1 : 0, Remembered.Life.FOR_A_STEP);
	}
}
