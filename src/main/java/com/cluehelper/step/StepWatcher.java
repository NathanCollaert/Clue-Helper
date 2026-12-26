package com.cluehelper.step;

import com.cluehelper.model.*;
import com.cluehelper.player.*;
import java.util.*;
import java.util.stream.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.eventbus.*;

/** Watches the game for what only the step in hand asks: a question to answer, a box to solve, an enemy that comes. */
@Singleton
public class StepWatcher
{
	private static final String ANSWER_ASKED = "answer asked";
	private static final String ITEM_ON_THE_GROUND = "item on the ground";
	private static final String LAST_THING_THERE = "last thing there";
	private static final String BOX_SOLVED = "box solved";
	/** The chat's input while the game asks a number. */
	private static final int NUMBER_ASKED = 7;
	private static final int PUZZLE_PIECES = 24;
	private static final String URI = "Uri";
	private static final String SECOND_EMOTE_DONE = "second emote done";

	@Inject
	Client client;

	@Inject
	EventBus eventBus;

	@Inject
	Remembered remembered;

	@Inject
	ClueInHand clueInHand;

	@Inject
	SceneFinder sceneFinder;

	/** Those that came for this player and not for another one near. */
	final Set<NPC> forThePlayer = Collections.newSetFromMap(new WeakHashMap<>());

	public void start()
	{
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
	}

	/** Only those the step asks for: with every other one that turns to the player the route would be judged again. */
	public Set<String> seenNow()
	{
		List<SubStep> subSteps = subStepsNow().collect(Collectors.toList());
		Set<String> asked = subSteps.stream()
			.flatMap(subStep -> Stream.of(subStep.getOnlyWhen(), subStep.getDoneWhen()))
			.filter(Objects::nonNull)
			.map(Condition::getFact)
			.collect(Collectors.toSet());
		Set<String> seen = client.getTopLevelWorldView().npcs().stream()
			.filter(npc -> forThePlayer.contains(npc) && !npc.isDead())
			.map(npc -> String.valueOf(npc.getName()).toLowerCase())
			.filter(asked::contains)
			.collect(Collectors.toCollection(HashSet::new));
		if (client.getVarcIntValue(VarClientID.MESLAYERMODE) == NUMBER_ASKED)
		{
			seen.add(ANSWER_ASKED);
		}
		List<Target> targets = subSteps.stream().map(SubStep::getTarget).filter(Objects::nonNull).collect(Collectors.toList());
		if (targets.stream().anyMatch(target -> sceneFinder.itemOf(target).isPresent()))
		{
			seen.add(ITEM_ON_THE_GROUND);
		}
		// What was opened or built is another object than before: the one the last line has.
		if (targets.stream().reduce((earlier, later) -> later).flatMap(sceneFinder::objectOf).isPresent())
		{
			seen.add(LAST_THING_THERE);
		}
		return seen;
	}

	private Stream<SubStep> subStepsNow()
	{
		return clueInHand.steps().stream().flatMap(StepWatcher::subStepsOf);
	}

	private static Stream<SubStep> subStepsOf(Step step)
	{
		return Stream.concat(Stream.ofNullable(step.getParts()).flatMap(List::stream).map(Step.Part::getProgram), Stream.of(step).map(Step::getProgram))
			.filter(Objects::nonNull)
			.flatMap(List::stream);
	}

	/** An enemy turns at once to the player it came for, and to no other. */
	@Subscribe
	public void onInteractingChanged(InteractingChanged event)
	{
		if (event.getSource() instanceof NPC && event.getTarget() == client.getLocalPlayer())
		{
			forThePlayer.add((NPC) event.getSource());
		}
	}

	/** Uri fights nobody, and may not turn to his player: he also came for whoever he appears nearest to. */
	@Subscribe
	public void onNpcSpawned(NpcSpawned event)
	{
		NPC npc = event.getNpc();
		if (URI.equals(npc.getName()) && client.getTopLevelWorldView().players().stream()
			.noneMatch(player -> distance(npc, player) < distance(npc, client.getLocalPlayer())))
		{
			forThePlayer.add(npc);
			remembered.learn(SECOND_EMOTE_DONE, 0, Remembered.Life.FOR_A_STEP);
		}
	}

	/** Uri comes at the first of two emotes and waits for the second, which counts only while he is there. */
	@Subscribe
	public void onAnimationChanged(AnimationChanged event)
	{
		boolean isAskedFor = event.getActor() == client.getLocalPlayer() && subStepsNow()
			.map(SubStep::getTarget)
			.anyMatch(target -> target != null && target.getAnimations() != null && target.getAnimations().contains(event.getActor().getAnimation()));
		if (isAskedFor && seenNow().contains(URI.toLowerCase()))
		{
			remembered.learn(SECOND_EMOTE_DONE, 1, Remembered.Life.FOR_A_STEP);
		}
	}

	private static int distance(NPC npc, Player player)
	{
		return npc.getLocalLocation().distanceTo(player.getLocalLocation());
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
