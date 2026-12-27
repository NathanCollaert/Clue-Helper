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
import net.runelite.client.util.Text;

/** Watches the game for what only the step in hand asks: a question to answer, a box to solve, an enemy that comes. */
@Singleton
public class StepWatcher
{
	private static final String LIGHT_ENOUGH_TO_DIVE = "light enough to dive";
	private static final int TOO_HEAVY_TO_DIVE = 28;
	private static final String ANSWER_ASKED = "answer asked";
	private static final String ITEM_ON_THE_GROUND = "item on the ground";
	private static final String LAST_THING_THERE = "last thing there";
	private static final String BOX_SOLVED = "box solved";
	/** The chat's input while the game asks a number. */
	private static final int NUMBER_ASKED = 7;
	private static final int PUZZLE_PIECES = 24;
	private static final String URI = "Uri";
	private static final String SECOND_EMOTE_DONE = "second emote done";
	private static final String SEARCH = "Search";
	private static final String STASH_UNIT = "stash unit ";
	private static final String PUT_IN = "You deposit your items into the STASH unit.";
	private static final Set<String> SAID_OF_AN_EMPTY_UNIT = Set.of("You withdraw your items from the STASH unit.",
		"You need all of the required items in order to store them here.");
	/** The game's own list of the units, by their object. */
	private static final int STASH_UNITS = 1368;
	/** The start of the fact that a crypt of the Barrows has no tunnel. The object of its sarcophagus follows. */
	private static final String NO_TUNNEL = "no tunnel ";
	private static final String SAID_AT_THE_TUNNEL = "You've found a hidden tunnel";
	private static final String SAID_AT_NOTHING = "You don't find anything.";

	@Inject
	Client client;

	@Inject
	EventBus eventBus;

	@Inject
	Remembered remembered;

	@Inject
	ClueInHand clueInHand;

	@Inject
	FactWatcher factWatcher;

	@Inject
	SceneFinder sceneFinder;

	/** Those that came for this player and not for another one near. */
	final Set<NPC> forThePlayer = Collections.newSetFromMap(new WeakHashMap<>());

	/** The object searched last: what a STASH unit says names none. */
	int searchedLast;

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
		if (client.getWeight() < TOO_HEAVY_TO_DIVE)
		{
			seen.add(LIGHT_ENOUGH_TO_DIVE);
		}
		List<Target> targets = subSteps.stream().map(SubStep::getTarget).filter(Objects::nonNull).collect(Collectors.toList());
		if (targets.stream().anyMatch(target -> sceneFinder.itemOf(target).isPresent()))
		{
			seen.add(ITEM_ON_THE_GROUND);
		}
		// What was opened or built is another object than before: the one the last line has.
		if (targets.stream().filter(target -> target.getObjects() != null).reduce((earlier, later) -> later).flatMap(sceneFinder::objectOf).isPresent())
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
			clueInHand.setAfterwards(clueInHand.steps().stream().map(Step::getAfterwards).filter(Objects::nonNull).collect(Collectors.toList()));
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

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		if (event.getMenuOption().equals(SEARCH))
		{
			searchedLast = event.getId();
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		String said = Text.removeTags(event.getMessage());
		boolean isPutIn = said.equals(PUT_IN);
		if (searchedLast != 0 && (isPutIn || SAID_OF_AN_EMPTY_UNIT.contains(said)))
		{
			learn(STASH_UNIT + searchedLast, isPutIn);
		}
		String searched = NO_TUNNEL + searchedLast;
		boolean isTheTunnel = said.startsWith(SAID_AT_THE_TUNNEL);
		if ((isTheTunnel || said.equals(SAID_AT_NOTHING)) && crypts().anyMatch(searched::equals))
		{
			learnWhereTheTunnelIs(searched, isTheTunnel);
		}
	}

	/** Where the last crypt left has none either, the chest was looted while the plugin did not see it: only this one is ruled out then. */
	private void learnWhereTheTunnelIs(String searched, boolean isHere)
	{
		Map<String, Remembered.Value> known = remembered.values();
		boolean isNoneLeft = crypts().allMatch(crypt -> crypt.equals(searched) || known.containsKey(crypt) && known.get(crypt).getValue() == 1);
		if (isHere || isNoneLeft)
		{
			crypts().forEach(crypt -> learn(crypt, isHere));
		}
		learn(searched, !isHere);
	}

	/** Once the chest is looted the tunnel is in another crypt. */
	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() == InterfaceID.BARROWS_REWARD)
		{
			crypts().forEach(crypt -> learn(crypt, false));
		}
	}

	private Stream<String> crypts()
	{
		return factWatcher.getFacts().stream().map(Fact::getName).filter(name -> name.startsWith(NO_TUNNEL));
	}

	private void learn(String name, boolean isSo)
	{
		remembered.learn(name, isSo ? 1 : 0, Remembered.Life.UNTIL_SEEN_AGAIN);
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
		Widget listOfUnits = client.getWidget(InterfaceID.HideyHoles.UNIVERSE);
		if (listOfUnits != null && listOfUnits.getOnVarTransmitListener() != null)
		{
			learnFrom(listOfUnits.getOnVarTransmitListener());
		}
	}

	/** @param drawnWith the script that draws the list of units, and the three numbers in which the game sent it what is filled */
	private void learnFrom(Object[] drawnWith)
	{
		Map<String, Remembered.Value> known = remembered.values();
		for (int unit : client.getEnum(STASH_UNITS).getKeys())
		{
			client.runScript(ScriptID.WATSON_STASH_UNIT_CHECK, unit, drawnWith[1], drawnWith[2], drawnWith[3]);
			int filled = client.getIntStack()[1];
			Remembered.Value before = known.get(STASH_UNIT + unit);
			if (filled != (before == null ? 0 : before.getValue()))
			{
				learn(STASH_UNIT + unit, filled > 0);
			}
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
