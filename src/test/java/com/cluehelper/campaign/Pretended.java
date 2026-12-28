package com.cluehelper.campaign;

import com.cluehelper.model.*;
import com.cluehelper.player.PlayerState;
import java.util.*;
import java.util.stream.*;
import lombok.*;

/**
 * What only a real clue brings, taken as brought for a mocked step: the key a monster drops, the challenge scroll a
 * person hands over, the enemy a dig calls up. The rest of the step can be played then.
 */
@RequiredArgsConstructor
class Pretended
{
	private static final String URI = "uri";
	private static final Set<String> BROUGHT_BY_EMOTES = Set.of(URI, "second emote done");

	private final Step step;
	private final Set<Condition> now = new LinkedHashSet<>();
	/** With what is gone again, so that nothing comes twice. */
	private final Set<Condition> ever = new HashSet<>();

	@Value
	static class Change
	{
		/** For the button. */
		String words;
		List<Condition> toCome;
		/** Null for nothing that goes. */
		Condition toGo;

		boolean isBroughtByAnEmote()
		{
			return toCome.stream().map(Condition::getFact).filter(Objects::nonNull).anyMatch(BROUGHT_BY_EMOTES::contains);
		}
	}

	/** What comes after an act the game did not answer. Nothing at the last one, and where the player does it as with a real clue, such as a walk. */
	Optional<Change> next(SubStep act)
	{
		if (!isTheLast(act) && isWhileItIsThere(act) && now.contains(act.getOnlyWhen()))
		{
			return Optional.of(new Change("Pretend it is done", List.of(), act.getOnlyWhen()));
		}
		List<Condition> whatEndsIt = act.getDoneWhen() == null ? List.of() : toBring(act.getDoneWhen());
		boolean isDoneByThePlayer = act.getDoneWhen() != null && whatEndsIt.isEmpty();
		List<Condition> enemies = enemiesBefore(act);
		if (!isDoneByThePlayer && !enemies.isEmpty() && Collections.disjoint(ever, enemies))
		{
			return Optional.of(new Change("Pretend an enemy comes", enemies.subList(0, 1), null));
		}
		return whatEndsIt.isEmpty() ? Optional.empty() : Optional.of(new Change("Pretend it is done", whatEndsIt, null));
	}

	/** He never comes for a mock clue, so there is no talk to play. */
	boolean isOnlyTheTalkToUriLeft(SubStep act)
	{
		return isTheLast(act) && ever.stream().anyMatch(brought -> URI.equals(brought.getFact()));
	}

	private boolean isTheLast(SubStep act)
	{
		return step.getProgram().indexOf(act) == step.getProgram().size() - 1;
	}

	void make(Change change)
	{
		now.remove(change.getToGo());
		now.addAll(change.getToCome());
		ever.addAll(change.getToCome());
	}

	PlayerState addedTo(PlayerState player)
	{
		Map<Integer, Integer> carried = new HashMap<>(player.getCarried());
		Set<String> seen = new HashSet<>(player.getSeenNow());
		for (Condition brought : now)
		{
			if (brought.getFact() != null)
			{
				seen.add(brought.getFact());
			}
			else
			{
				carried.merge(brought.getHas().getItems().get(0), brought.getHas().getCount(), Integer::sum);
			}
		}
		return player.toBuilder().carried(carried).seenNow(seen).build();
	}

	/** Such as the kill of an enemy, which is asked for until the enemy is gone. */
	private static boolean isWhileItIsThere(SubStep act)
	{
		return act.getDoneWhen() == null && act.getOnlyWhen() != null && act.getOnlyWhen().getFact() != null;
	}

	/** An enemy is asked before the other acts for as long as it is there. */
	private List<Condition> enemiesBefore(SubStep act)
	{
		return Campaign.actsOf(step)
			.takeWhile(before -> !before.equals(act))
			.filter(Pretended::isWhileItIsThere)
			.map(SubStep::getOnlyWhen)
			.collect(Collectors.toList());
	}

	/** The leaves that make a condition hold, of an "any" its first way that never came. Empty where one is the player's own to do. */
	private List<Condition> toBring(Condition asked)
	{
		if (asked.getAny() != null)
		{
			return asked.getAny().stream()
				.map(this::toBring)
				.filter(way -> !way.isEmpty() && !ever.containsAll(way))
				.findFirst()
				.orElse(List.of());
		}
		if (asked.getAll() != null)
		{
			List<List<Condition>> parts = asked.getAll().stream().map(this::toBring).collect(Collectors.toList());
			return parts.contains(List.<Condition>of()) ? List.of() : parts.stream().flatMap(List::stream).collect(Collectors.toList());
		}
		boolean isBroughtByAClue = asked.getFact() != null || asked.getHas() != null && !asked.getHas().isWorn();
		return isBroughtByAClue ? List.of(asked) : List.of();
	}
}
