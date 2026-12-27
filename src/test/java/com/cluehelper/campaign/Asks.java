package com.cluehelper.campaign;

import com.cluehelper.campaign.Ask.Ride;
import com.cluehelper.model.*;
import com.cluehelper.route.Route;
import com.cluehelper.travel.Course.Stretch;
import java.util.*;
import java.util.stream.*;
import lombok.*;

/** Which ask is shown at a step, and what the player answered to each. */
final class Asks
{
	private static final String TAKES = "takes ";

	@RequiredArgsConstructor
	enum Said
	{
		AS_DESCRIBED("As described"), NOT_SO("Not so"),
		/** Still open: it comes back at a later step that fits. */
		DID_NOT_COME_UP("Did not come up");

		final String words;
	}

	@Value
	static class Answer
	{
		String id;
		Said said;
		/** What was seen instead. Null where it was as described or did not come up. */
		String note;
		/** Null for one of a sitting. */
		String step;
		String day;
		String commit;
	}

	/** A step that is played, with the way there. */
	@Value
	static class Occasion
	{
		Step step;
		Tier tier;
		boolean forReal;
		/** Null where there is none. */
		Route route;
		Set<Integer> worn;
	}

	private final List<Ask> asks;
	/** The last answer to each, the newest last. */
	private final Map<String, Answer> answers = new LinkedHashMap<>();

	Asks(List<Ask> asks, List<Answer> answers)
	{
		this.asks = asks;
		answers.forEach(this::put);
	}

	void put(Answer answer)
	{
		answers.remove(answer.getId());
		answers.put(answer.getId(), answer);
	}

	List<Answer> answers()
	{
		return List.copyOf(answers.values());
	}

	List<Ask> all()
	{
		return asks;
	}

	Optional<Answer> answerTo(Ask ask)
	{
		return Optional.ofNullable(answers.get(ask.getId()));
	}

	boolean isOpen(Ask ask)
	{
		return ask.isAsked() && answerTo(ask).filter(answer -> answer.getSaid() != Said.DID_NOT_COME_UP).isEmpty();
	}

	/**
	 * Those that name the step come one after another. Of the others a play has one.
	 *
	 * @param answered the ids of those answered in this play
	 */
	Optional<Ask> next(Occasion occasion, Set<String> answered)
	{
		List<Ask> fitting = open().filter(ask -> !answered.contains(ask.getId()) && fits(ask, occasion)).collect(Collectors.toList());
		return fitting.stream().filter(ask -> ask.getStep() != null).findFirst()
			.or(() -> fitting.stream().findFirst().filter(ask -> answered.isEmpty()));
	}

	Optional<Ask> nextOfASitting()
	{
		return open().filter(ask -> ask.getRides() == Ride.SITTING).findFirst();
	}

	/** Those never answered first, then the one that came up longest ago. */
	private Stream<Ask> open()
	{
		List<String> triedInOrder = List.copyOf(answers.keySet());
		return asks.stream().filter(this::isOpen).sorted(Comparator.comparingInt(ask -> triedInOrder.indexOf(ask.getId())));
	}

	private static boolean fits(Ask ask, Occasion occasion)
	{
		switch (ask.getRides())
		{
			case STEP:
			case ANY:
				return !occasion.isForReal() && isOfItsKind(ask, occasion);
			case REAL:
				return occasion.isForReal() && isOfItsKind(ask, occasion);
			case WAY:
				return !occasion.isForReal() && occasion.getRoute() != null && hasOnTheWay(ask.getWords(), occasion);
			default:
				return false;
		}
	}

	private static boolean isOfItsKind(Ask ask, Occasion occasion)
	{
		Step step = occasion.getStep();
		return (ask.getStep() == null || ask.getStep().equals(step.getKey()))
			&& (ask.getTier() == null || ask.getTier() == occasion.getTier())
			&& (ask.getType() == null || ask.getType() == step.getKind())
			&& (ask.getWords() == null || Campaign.actsOf(step).anyMatch(act -> act.getLine().contains(ask.getWords())));
	}

	private static boolean hasOnTheWay(String what, Occasion occasion)
	{
		Route route = occasion.getRoute();
		switch (what)
		{
			case "a bank stop":
				return route.getStop() != null;
			case "a deposit":
				return route.getStop() != null && !route.getStop().getDeposits().isEmpty();
			case "a teleport":
				return route.getStretches().stream().anyMatch(Stretch::isTeleport);
			case "a spell":
				return targetsOf(route).anyMatch(target -> target.getSpell() != null);
			case "a person who gives a ride":
				return targetsOf(route).anyMatch(target -> target.getNpcs() != null);
			case "a worn teleport":
				return targetsOf(route).anyMatch(target -> isWorn(target, occasion));
			case "an item with a list":
				return targetsOf(route).anyMatch(target -> target.getItems() != null && target.getChoice() != null && !isWorn(target, occasion));
			default:
				return route.rows().stream().anyMatch(row -> (TAKES + row.getName()).startsWith(what));
		}
	}

	private static Stream<Target> targetsOf(Route route)
	{
		return route.rows().stream().map(Transport::getTarget).filter(Objects::nonNull);
	}

	private static boolean isWorn(Target target, Occasion occasion)
	{
		return target.getItems() != null && target.getItems().stream().anyMatch(occasion.getWorn()::contains);
	}
}
