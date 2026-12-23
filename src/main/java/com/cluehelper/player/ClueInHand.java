package com.cluehelper.player;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Step;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Function;
import java.util.stream.*;
import javax.inject.*;
import lombok.Getter;
import net.runelite.api.events.GameTick;
import net.runelite.client.eventbus.*;
import net.runelite.client.plugins.cluescrolls.ClueScrollService;
import net.runelite.client.plugins.cluescrolls.clues.*;

/** Knows the steps of the clue in hand: the clue the Clue Scroll plugin holds, which is the one read last. */
@Singleton
public class ClueInHand
{
	private static final String STEPS_FILE = "steps";
	// The Clue Scroll plugin posts no event. It changes its clue in its own listeners, the tick's among them, so a
	// listener that runs after those sees every change in the tick it happens.
	private static final float AFTER_THE_CLUE_SCROLL_PLUGIN = -1;

	@Inject
	ClueScrollService clueScrollService;

	@Inject
	BakedFile bakedFile;

	@Inject
	ScheduledExecutorService executor;

	@Inject
	EventBus eventBus;

	@Inject
	Remembered remembered;

	volatile Map<String, Step> stepByKey = Map.of();
	ClueScroll clue;
	List<Step> steps = List.of();

	/** A clue was read that the baked steps do not hold: the plugin's gap. */
	@Getter
	boolean stepUnknown;

	public void start()
	{
		executor.execute(() -> stepByKey = bakedFile.load(STEPS_FILE, Step.class).stream()
			.collect(Collectors.toMap(Step::getKey, Function.identity())));
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		clue = null;
		steps = List.of();
		stepUnknown = false;
	}

	/**
	 * One step for most clues, the parts still to do of a three-step, and none when no clue was read or the Clue
	 * Scroll plugin is off.
	 */
	public List<Step> steps()
	{
		return steps;
	}

	@Subscribe(priority = AFTER_THE_CLUE_SCROLL_PLUGIN)
	public void onGameTick(GameTick event)
	{
		ClueScroll clueNow = clueScrollService.getClue();
		boolean partsCanHaveChanged = clueNow instanceof ThreeStepCrypticClue;
		if (stepByKey.isEmpty() || clueNow == clue && !partsCanHaveChanged)
		{
			return;
		}
		if (clueNow != clue)
		{
			remembered.forgetTheStep();
		}
		clue = clueNow;
		List<ClueScroll> stillToDo = stillToDo(clueNow);
		steps = stillToDo.stream().flatMap(this::stepOf).collect(Collectors.toList());
		stepUnknown = steps.isEmpty() && !stillToDo.isEmpty();
	}

	private static List<ClueScroll> stillToDo(ClueScroll clue)
	{
		if (clue == null)
		{
			return List.of();
		}
		if (clue instanceof ThreeStepCrypticClue)
		{
			return ((ThreeStepCrypticClue) clue).getClueSteps().stream()
				.filter(part -> !part.getValue())
				.map(Map.Entry::getKey)
				.collect(Collectors.toList());
		}
		return List.of(clue);
	}

	private Stream<Step> stepOf(ClueScroll clue)
	{
		return ClueKeys.keyOf(clue, stepByKey::containsKey).map(stepByKey::get).stream();
	}
}
