package com.cluehelper.campaign;

import com.cluehelper.campaign.Measured.*;
import com.cluehelper.model.*;
import com.cluehelper.route.Route;
import com.cluehelper.travel.Course.*;
import java.util.*;
import java.util.function.BiPredicate;
import java.util.stream.*;
import lombok.*;
import net.runelite.api.coords.WorldPoint;

/**
 * Cuts the way of one recording into its pieces, each with how long it took. It keeps what every tick showed and works
 * all pieces out anew when asked: when the player was free again shows only at later ticks. It asks the client nothing.
 */
@RequiredArgsConstructor
class MoveTimer
{
	private static final String WENT_ANOTHER_WAY = "you went another way";
	private static final String NO_CLICK_SEEN = "its click was not seen";
	private static final String NO_LANDING_SEEN = "no landing was seen";
	private static final int HALF_TICKS_A_TICK = 2;
	private static final int TILES_RUN_A_TICK = 2;
	/** The game lands a teleport up to so many tiles from where its row says, and a ride on that tile or beside it. */
	private static final int TELEPORT_LANDS_WITHIN = 5;
	private static final int RIDE_LANDS_WITHIN = 1;
	/** What a move may take longer than its price and still be the one that was clicked. */
	private static final int LATE_AT_MOST = 20;

	/** Where the route ends. Null for a step in several parts, whose acts between them have no price. */
	private final Area end;
	/** Whether a step from the one tile to the other goes through a door that is no crossing of its own. */
	private final BiPredicate<WorldPoint, WorldPoint> isADoorway;
	private final List<Moment> moments = new ArrayList<>();

	/** What one tick showed. */
	@Value
	@Builder(toBuilder = true)
	static class Moment
	{
		/** Where the player stands, also inside a house. */
		WorldPoint tile;
		/** The tile a route is asked from: one and the same all over the player's house. */
		WorldPoint place;
		/** Null for none. */
		Route route;
		/** What the box asks. Null for nothing. */
		SubStep line;
		boolean bankOpen;
		@Builder.Default
		Set<Stall> stalls = Set.of();
		@Builder.Default
		Map<Integer, Integer> carried = Map.of();
		@Builder.Default
		Set<Integer> worn = Set.of();
		/** Those made since the tick before. */
		@Builder.Default
		List<Click> clicks = List.of();
	}

	enum On
	{
		GROUND,
		/** One that is no crossing of its own. */
		DOOR,
		/** A move's thing, which opens what its place is picked in. */
		THING,
		/** A line, a button or a dial in what the thing opened. */
		PICK,
		/** A move's thing, where that click does the move. */
		WHOLE_THING,
		CROSSING, BANK, ITEM_TO_PUT_ON
	}

	@Value
	static class Click
	{
		On on;
		/** The move or crossing it was on. Null for none. */
		Transport row;
		/** The item to put on. Null for none. */
		Integer item;
		String itemName;

		static Click on(On on)
		{
			return new Click(on, null, null, null);
		}

		static Click on(On on, Transport row)
		{
			return new Click(on, row, null, null);
		}
	}

	@Value
	private static class Made
	{
		int tick;
		Click click;

		private boolean isOn(On on)
		{
			return click.getOn() == on;
		}
	}

	void see(Moment moment)
	{
		moments.add(moment);
	}

	/** @param isEnded whether no tick is still to come */
	List<Measured> pieces(boolean isEnded)
	{
		return new Cut(isEnded).pieces();
	}

	/** One pass over the ticks. */
	@RequiredArgsConstructor
	private final class Cut
	{
		private final boolean isEnded;
		private final int last = moments.size() - 1;
		private final List<Measured> pieces = new ArrayList<>();
		/** The tick the last piece ended at. */
		private int at;
		/** Clicks up to this tick belong to a move that landed. */
		private int clicksUsedUpTo;
		private int putOnSeenUpTo;
		/** Tiles run past the last piece in its own tick: they are the next walk's. */
		private int tilesPast;

		private List<Measured> pieces()
		{
			int begin = IntStream.rangeClosed(0, last).filter(i -> moments.get(i).getRoute() != null).findFirst().orElse(last + 1);
			at = begin;
			clicksUsedUpTo = begin;
			putOnSeenUpTo = begin;
			for (int i = begin; i <= last; i++)
			{
				if (i > begin && !cutAt(i))
				{
					return pieces;
				}
				i = Math.max(i, at);
				seeWhatIsPutOnUpTo(i);
				if (end != null && end.contains(place(i)))
				{
					walkTo(i, 0, null);
					if (i > begin)
					{
						wholeRoute(begin, i);
					}
					return pieces;
				}
			}
			if (isEnded && at < last)
			{
				giveUpTheClicksOnAnythingBut(null, last);
				walkTo(last, 0, null);
			}
			return pieces;
		}

		/** False where only a later tick can tell what happened at this one. */
		private boolean cutAt(int i)
		{
			if (moments.get(i).isBankOpen() && !moments.get(i - 1).isBankOpen() && stopHeldAt(i - 1) != null)
			{
				return bankStop(i);
			}
			if (tile(i).equals(tile(i - 1)))
			{
				return true;
			}
			Made clicked = clicksOnRows(i).reduce((before, after) -> after).orElse(null);
			if (clicked != null && hasLanded(clicked.getClick(), i))
			{
				return taken(clicked.getClick(), i);
			}
			if (isCarriedAway(i))
			{
				return clicked == null ? wentUnclicked(i) : carriedAwayAfter(clicked.getClick(), clicked.getTick(), i);
			}
			Optional<Transport> walkedThrough = walksAt(i - 1).flatMap(walk -> walk.getCrossings().stream()).map(Crossing::getRow)
				.filter(row -> isPassedBetween(place(i - 1), row.getStart().aTile(), row.getLanding().aTile(), place(i))).findFirst();
			if (walkedThrough.isPresent())
			{
				notMeasured(Kind.CROSSING, walkedThrough.get(), i - 1, NO_CLICK_SEEN);
				at = i;
				return true;
			}
			doorwayPassedAt(i).ifPresent(near -> doorway(near[0], near[1], i));
			return true;
		}

		/** A ship or a tunnel may show another place before the landing. */
		private boolean carriedAwayAfter(Click clicked, int clickedAt, int i)
		{
			int latest = clickedAt + clicked.getRow().getTicksBefore() + clicked.getRow().getTicks() + LATE_AT_MOST;
			if (IntStream.rangeClosed(i + 1, Math.min(latest, last)).anyMatch(later -> hasLanded(clicked, later)))
			{
				return true;
			}
			if (!isEnded && last < latest)
			{
				return false;
			}
			notMeasured(kindOf(clicked), clicked.getRow(), i - 1, WENT_ANOTHER_WAY);
			landAt(i);
			return true;
		}

		private boolean wentUnclicked(int i)
		{
			walkTo(i - 1, 0, null);
			Route route = moments.get(i - 1).getRoute();
			Optional<Transport> next = route == null ? Optional.empty() : route.rows().stream().findFirst();
			next.ifPresent(row ->
			{
				boolean isACrossing = walksAt(i - 1).flatMap(walk -> walk.getCrossings().stream()).anyMatch(crossing -> crossing.getRow() == row);
				Click unseen = Click.on(isACrossing ? On.CROSSING : On.WHOLE_THING, row);
				notMeasured(kindOf(unseen), row, i - 1, hasLanded(unseen, i) ? NO_CLICK_SEEN : WENT_ANOTHER_WAY);
			});
			landAt(i);
			return true;
		}

		private void landAt(int i)
		{
			at = i;
			clicksUsedUpTo = i;
			tilesPast = 0;
		}

		private boolean taken(Click clicked, int landing)
		{
			Transport row = clicked.getRow();
			giveUpTheClicksOnAnythingBut(row, landing);
			List<Made> clicks = clicksOnRows(landing).filter(made -> made.getClick().getRow() == row).distinct().collect(Collectors.toList());
			if (MovesInGame.isSeveralActs(row))
			{
				return severalActs(row, clicks, landing);
			}
			List<Made> tries = clicks.stream().filter(made -> !made.isOn(On.PICK)).collect(Collectors.toList());
			Made lastTry = tries.isEmpty() ? clicks.get(0) : tries.get(tries.size() - 1);
			int tryBefore = tries.size() < 2 ? -1 : clicks.indexOf(tries.get(tries.size() - 2));
			Optional<Made> pickAfter = clicks.stream().skip(clicks.indexOf(lastTry)).filter(made -> made.isOn(On.PICK)).reduce((before, after) -> after);
			// A minigame teleport's spell is picked first, and the window's button is the thing.
			Optional<Made> pickBefore = clicks.subList(tryBefore + 1, clicks.indexOf(lastTry)).stream().filter(made -> made.isOn(On.PICK)).findFirst();
			int failedFrom = tries.size() < 2 ? -1 : beginOf(row, tries.get(0).getTick(), landing);
			boolean isOpenedFirst = lastTry.isOn(On.THING) && pickAfter.isPresent() || pickBefore.isPresent();
			int begin = beginOf(row, pickBefore.orElse(lastTry).getTick(), landing);
			int commit = beginOf(row, pickAfter.orElse(lastTry).getTick(), landing);
			walkTo(isOpenedFirst ? begin : commit, clicked.getOn() == On.CROSSING ? tilesRunTo(row.getStart(), commit) : 0, row);
			if (isOpenedFirst)
			{
				pieces.add(piece(Kind.OPENING, row, begin, commit, failedFrom).pricedAt(row.getTicksBefore() * HALF_TICKS_A_TICK).build());
			}
			boolean isPickUnseen = !isOpenedFirst && lastTry.isOn(On.THING);
			return untilFree(isPickUnseen ? Kind.WHOLE_MOVE : kindOf(clicked), row, commit, landing, isOpenedFirst ? -1 : failedFrom);
		}

		/** Each act from the first click on its thing until the box asks another, and the whole, which alone has a price. */
		private boolean severalActs(Transport row, List<Made> clicks, int landing)
		{
			int begin = IntStream.range(Math.max(at, clicks.get(0).getTick() - 1), landing).filter(i -> i == landing - 1 || tile(i).equals(tile(i + 1))).findFirst().orElse(at);
			walkTo(begin, 0, row);
			int actEnd = begin;
			for (Made made : clicks)
			{
				int click = made.getTick();
				SubStep act = moments.get(click - 1).getLine();
				if (click > actEnd && act != null)
				{
					actEnd = IntStream.range(click, landing).filter(i -> !act.equals(moments.get(i).getLine())).findFirst().orElse(landing);
					pieces.add(piece(Kind.ACT_OF_A_MOVE, row, Math.max(begin, click - 1), actEnd, -1).what(act.getLine()).build());
				}
			}
			return untilFree(Kind.WHOLE_MOVE, row, begin, landing, -1);
		}

		/**
		 * From the tick the move begins until the player can walk on. That tick is known where they clicked on at every
		 * tick since the landing; else the animation's end stands for it.
		 *
		 * @param failedFrom the tick the first of several tries began at, -1 for one try
		 */
		private boolean untilFree(Kind kind, Transport row, int begin, int landing, int failedFrom)
		{
			int movesAt = IntStream.rangeClosed(landing + 1, last).filter(i -> !tile(i).equals(tile(landing))).findFirst().orElse(last + 1);
			OptionalInt nextAct = nextActFrom(landing, movesAt);
			int stillThere = nextAct.orElse(movesAt) - 1;
			OptionalInt animationEnds = IntStream.rangeClosed(landing, stillThere).filter(i -> !moments.get(i).getStalls().contains(Stall.ANIMATION)).findFirst();
			boolean isStillHeld = movesAt > last && nextAct.isEmpty() && animationEnds.isEmpty();
			if (isStillHeld && !isEnded)
			{
				return false;
			}
			boolean isClickedThrough = movesAt <= last && nextAct.isEmpty() && IntStream.range(landing + 1, movesAt).allMatch(this::isWalkClickedOrLoading);
			int free = isClickedThrough ? stillThere : animationEnds.orElse(stillThere);
			boolean isACrossing = kind == Kind.CROSSING;
			int tilesRunBeside = isACrossing ? tilesRunTo(row.getStart(), begin) + tilesRunTo(row.getLanding(), landing) : 0;
			boolean isWhole = kind == Kind.WHOLE_MOVE;
			Measured.MeasuredBuilder piece = piece(kind, row, begin, free, failedFrom);
			pieces.add(piece.halfTicks((free - begin) * HALF_TICKS_A_TICK - tilesRunBeside)
				.pricedAt((row.getTicks() + (isWhole ? row.getTicksBefore() : 0)) * HALF_TICKS_A_TICK)
				.ticksToTheLanding(landing - begin)
				.clickedThrough(isClickedThrough)
				.build());
			landAt(landing);
			at = free;
			tilesPast = isACrossing ? tilesRunTo(row.getLanding(), landing) : 0;
			return true;
		}

		/** The first click on what the player did next where they landed, without a step to show that they were free. */
		private OptionalInt nextActFrom(int landing, int movesAt)
		{
			int until = Math.min(movesAt, last);
			boolean isABankOpened = IntStream.rangeClosed(landing + 1, until).anyMatch(i -> moments.get(i).isBankOpen());
			Transport taken = IntStream.rangeClosed(landing + 1, until).mapToObj(i -> moments.get(i).getClicks().stream()).flatMap(clicks -> clicks)
				.filter(click -> click.getRow() != null && movesAt <= last && hasLanded(click, movesAt)).map(Click::getRow).findFirst().orElse(null);
			return IntStream.rangeClosed(landing + 1, until).filter(i -> moments.get(i).getClicks().stream().anyMatch(click ->
				click.getOn() == On.BANK && isABankOpened || click.getRow() != null && (click.getRow().getStart() == null || click.getRow() == taken))).findFirst();
		}

		private boolean isWalkClickedOrLoading(int i)
		{
			return moments.get(i).getStalls().contains(Stall.LOADING) || moments.get(i).getClicks().stream()
				.anyMatch(click -> click.getOn() != On.PICK && click.getOn() != On.ITEM_TO_PUT_ON && (click.getRow() == null || click.getRow().getStart() != null));
		}

		/** From its click, or from the arrival at it where it was clicked from further off. */
		private int beginOf(Transport row, int click, int landing)
		{
			int begin = Math.max(at, click - 1);
			return row.getStart() == null ? begin : Math.max(begin, arrivalAt(row.getStart(), landing));
		}

		/** The first tick on the tile a thing was used from. The way across may show tiles of its own before the landing. */
		private int arrivalAt(Area near, int landing)
		{
			int stoodAt = IntStream.range(at, landing).filter(i -> near.contains(place(i))).reduce((before, after) -> after).orElse(landing - 1);
			return firstTickOn(stoodAt);
		}

		/** Since when the player has stood on the tile of a tick. */
		private int firstTickOn(int i)
		{
			int first = i;
			while (first > at && tile(first - 1).equals(tile(i)))
			{
				first--;
			}
			return first;
		}

		/** Its opening starts it and the click after its closing ends it, which is made before the closing shows. */
		private boolean bankStop(int opened)
		{
			OptionalInt closed = IntStream.rangeClosed(opened + 1, last).filter(i -> !moments.get(i).isBankOpen()).findFirst();
			if (closed.isEmpty() && !isEnded)
			{
				return false;
			}
			int begin = IntStream.rangeClosed(clicksUsedUpTo + 1, opened).filter(i -> clicksAt(i, On.BANK).findAny().isPresent()).findFirst().orElse(opened) - 1;
			begin = Math.max(Math.max(at, begin), firstTickOn(opened));
			int leaves = closed.orElse(last + 1) - 1;
			Route.BankStop stop = stopHeldAt(opened - 1);
			giveUpTheClicksOnAnythingBut(null, begin);
			walkTo(begin, 0, null);
			Measured piece = piece(Kind.BANK_STOP, null, begin, leaves, -1).pricedAt(stop.halfTicks()).tickByItem(ticksAtWhichMoved(stop, begin, leaves)).build();
			pieces.add(piece.toBuilder().halfTicks(piece.getHalfTicks() - piece.ticksOf(Stall.BANK_PIN) * HALF_TICKS_A_TICK).build());
			landAt(leaves);
			return true;
		}

		/** Of the items the route has the player move, and no other. */
		private Map<Integer, Integer> ticksAtWhichMoved(Route.BankStop stop, int begin, int leaves)
		{
			Map<Integer, Integer> tickByItem = new TreeMap<>();
			Stream.concat(stop.getWithdrawals().stream().map(Route.Withdrawal::getItem), stop.getDeposits().keySet().stream()).distinct().forEach(item ->
				IntStream.rangeClosed(begin + 1, Math.min(leaves + 1, last))
					.filter(i -> !Objects.equals(moments.get(i).getCarried().get(item), moments.get(i - 1).getCarried().get(item)))
					.findFirst().ifPresent(i -> tickByItem.put(item, i - begin)));
			return tickByItem;
		}

		/** The step of the route that goes through a door and lies between the tiles of two ticks. */
		private Optional<WorldPoint[]> doorwayPassedAt(int i)
		{
			return walksAt(i - 1).map(Stretch::getTiles).flatMap(tiles -> IntStream.range(1, tiles.size())
				.mapToObj(step -> new WorldPoint[]{tiles.get(step - 1), tiles.get(step)}))
				.filter(step -> isPassedBetween(place(i - 1), step[0], step[1], place(i)) && isADoorway.test(step[0], step[1]))
				.findFirst();
		}

		/** A closed one holds the player before it from the click on it. */
		private void doorway(WorldPoint near, WorldPoint far, int passed)
		{
			int clicked = IntStream.rangeClosed(at + 1, passed).filter(i -> clicksAt(i, On.DOOR).findAny().isPresent()).findFirst().orElse(passed);
			int begin = Math.max(Math.max(at, clicked - 1), firstTickOn(passed - 1));
			int tilesBefore = place(begin).distanceTo(near);
			walkTo(begin, tilesBefore, null);
			tilesPast = far.distanceTo(place(passed));
			pieces.add(piece(Kind.DOORWAY, null, begin, passed, -1)
				.halfTicks((passed - begin) * HALF_TICKS_A_TICK - tilesBefore - tilesPast)
				.pricedAt(HALF_TICKS_A_TICK + 1)
				.from(inWords(near)).to(inWords(far))
				.build());
			at = passed;
		}

		/**
		 * The ticks the player moved in since the last piece. The others are listed as what they went to.
		 *
		 * @param tilesInTheNext those of it that are run in the next piece's first tick
		 * @param next           the move or crossing it leads to; null for another end
		 */
		private void walkTo(int to, int tilesInTheNext, Transport next)
		{
			if (to <= at)
			{
				return;
			}
			int from = at;
			Map<Stall, List<Integer>> stalls = new EnumMap<>(Stall.class);
			int moved = 0;
			for (int i = from + 1; i <= to; i++)
			{
				Set<Stall> seen = moments.get(i).getStalls();
				boolean isMoving = !tile(i).equals(tile(i - 1));
				moved += isMoving ? 1 : 0;
				Stream<Stall> spentOn = seen.stream().filter(stall -> isMoving == (stall == Stall.NOT_RUNNING));
				boolean isOnlyStanding = !isMoving && seen.stream().allMatch(stall -> stall == Stall.NOT_RUNNING);
				int tick = i - from;
				(isOnlyStanding ? Stream.of(Stall.STANDING_STILL) : spentOn).forEach(stall -> stalls.computeIfAbsent(stall, none -> new ArrayList<>()).add(tick));
			}
			boolean isInTheHouse = next != null && next.getWalkInsideTheHouse() > 0;
			int tilesBeside = tilesPast + tilesInTheNext;
			Integer price = isInTheHouse ? priceInsideTheHouse(next, to) : priceOfTheWalk(from, to);
			pieces.add(piece(Kind.WALK, null, from, to, -1)
				.what(isInTheHouse ? "inside the house" : null)
				.halfTicks(moved * HALF_TICKS_A_TICK + tilesBeside)
				.pricedAt(price == null ? null : Integer.valueOf(price + tilesBeside))
				.stalls(stalls)
				.build());
			at = to;
			tilesPast = 0;
		}

		/** What the stretch counts above the row's own ticks. */
		private Integer priceInsideTheHouse(Transport row, int to)
		{
			Route route = moments.get(to).getRoute();
			return route == null ? null : route.getStretches().stream().filter(stretch -> stretch.getMove() == row).findFirst()
				.map(stretch -> stretch.getHalfTicks() - (row.getTicksBefore() + row.getTicks()) * HALF_TICKS_A_TICK).orElse(null);
		}

		/** Half a tick a tile, by the first route that has the player's tile: the answer comes after a landing. Null where no route was walked. */
		private Integer priceOfTheWalk(int from, int to)
		{
			int tilesBefore = 0;
			for (int i = from; i <= to; i++)
			{
				tilesBefore += i == from || isCarriedAway(i) ? 0 : place(i - 1).distanceTo(place(i));
				WorldPoint place = place(i);
				Route route = moments.get(i).getRoute();
				Optional<List<WorldPoint>> tiles = route == null ? Optional.empty() : route.getStretches().stream()
					.filter(stretch -> stretch.getMove() == null).map(Stretch::getTiles).filter(walk -> walk.contains(place)).findFirst();
				if (tiles.isPresent())
				{
					List<WorldPoint> ahead = tiles.get().subList(tiles.get().indexOf(place), tiles.get().size());
					int nearestToTheEnd = IntStream.range(0, ahead.size()).boxed().min(Comparator.comparing(tile -> ahead.get(tile).distanceTo(place(to)))).orElseThrow();
					return ahead.get(nearestToTheEnd).distanceTo(place(to)) > TILES_RUN_A_TICK ? null : Integer.valueOf(tilesBefore + nearestToTheEnd);
				}
			}
			return null;
		}

		private void seeWhatIsPutOnUpTo(int i)
		{
			for (int click = putOnSeenUpTo + 1; click <= i; click++)
			{
				int clickedAt = click;
				clicksAt(click, On.ITEM_TO_PUT_ON).forEach(clicked -> IntStream.rangeClosed(clickedAt, last)
					.filter(later -> moments.get(later).getWorn().contains(clicked.getItem())).findFirst()
					.ifPresent(worn -> pieces.add(piece(Kind.PUT_ON, null, clickedAt - 1, worn, -1).what(clicked.getItemName()).pricedAt(HALF_TICKS_A_TICK).build())));
			}
			putOnSeenUpTo = Math.max(putOnSeenUpTo, i);
		}

		/** The player's own standing about and the bank's PIN are in no price. */
		private void wholeRoute(int begin, int arrival)
		{
			int notCounted = pieces.stream().mapToInt(piece -> piece.ticksOf(Stall.STANDING_STILL)).sum()
				+ (int) moments.subList(begin + 1, arrival + 1).stream().filter(moment -> moment.getStalls().contains(Stall.BANK_PIN)).count();
			pieces.add(piece(Kind.WHOLE_ROUTE, null, begin, arrival, -1)
				.halfTicks((arrival - begin - notCounted) * HALF_TICKS_A_TICK)
				.pricedAt(moments.get(begin).getRoute().ticks() * HALF_TICKS_A_TICK)
				.stalls(Map.of())
				.build());
		}

		/** Rows that were clicked on since the last landing and led nowhere. */
		private void giveUpTheClicksOnAnythingBut(Transport taken, int upTo)
		{
			Map<Transport, Made> lastClicks = new IdentityHashMap<>();
			clicksOnRows(upTo).filter(made -> made.getClick().getRow() != taken).forEach(made -> lastClicks.put(made.getClick().getRow(), made));
			lastClicks.values().stream().sorted(Comparator.comparing(Made::getTick)).forEach(made ->
				pieces.add(unmeasured(kindOf(made.getClick()), made.getClick().getRow(), Math.max(at, made.getTick() - 1), NO_LANDING_SEEN)));
		}

		private void notMeasured(Kind kind, Transport row, int until, String why)
		{
			walkTo(until, 0, row);
			pieces.add(unmeasured(kind, row, until, why));
		}

		private Measured unmeasured(Kind kind, Transport row, int begin, String why)
		{
			return piece(kind, row, begin, begin, -1).pricedAt(row.getTicks() * HALF_TICKS_A_TICK).notMeasured(why).build();
		}

		/** With all ticks between the two counted, and what they were spent on. */
		private Measured.MeasuredBuilder piece(Kind kind, Transport row, int begin, int until, int failedFrom)
		{
			Map<Stall, List<Integer>> stalls = new EnumMap<>(Stall.class);
			for (int i = begin + 1; i <= until; i++)
			{
				int tick = i - begin;
				moments.get(i).getStalls().stream().filter(stall -> stall != Stall.NOT_RUNNING)
					.forEach(stall -> stalls.computeIfAbsent(stall, none -> new ArrayList<>()).add(tick));
			}
			if (failedFrom >= 0 && failedFrom < begin)
			{
				stalls.put(Stall.FAILED_TRY, IntStream.rangeClosed(failedFrom - begin + 1, 0).boxed().collect(Collectors.toList()));
			}
			return Measured.builder()
				.kind(kind)
				.what(row == null ? null : row.getName() + (row.getDestination() == null ? "" : ": " + row.getDestination()))
				.from(inWords(row == null || row.getStart() == null ? place(begin) : row.getStart().aTile()))
				.to(inWords(row == null ? place(until) : row.getLanding().aTile()))
				.line(begin + 1)
				.halfTicks((until - begin) * HALF_TICKS_A_TICK)
				.stalls(stalls);
		}

		private boolean hasLanded(Click clicked, int i)
		{
			return isByTheLandingOf(clicked, i) && (isCarriedAway(i) || !isByTheLandingOf(clicked, i - 1));
		}

		private boolean isByTheLandingOf(Click clicked, int i)
		{
			Transport row = clicked.getRow();
			int away = tilesFrom(row.getLanding(), i);
			return clicked.getOn() == On.CROSSING ? away <= TILES_RUN_A_TICK && away < tilesFrom(row.getStart(), i)
				: away <= (row.getStart() == null ? TELEPORT_LANDS_WITHIN : RIDE_LANDS_WITHIN);
		}

		private boolean isCarriedAway(int i)
		{
			return tile(i - 1).distanceTo(tile(i)) > TILES_RUN_A_TICK;
		}

		private boolean isPassedBetween(WorldPoint before, WorldPoint near, WorldPoint far, WorldPoint now)
		{
			int tilesBefore = before.distanceTo(near);
			int tilesAfter = far.distanceTo(now);
			return tilesBefore < TILES_RUN_A_TICK && tilesAfter < TILES_RUN_A_TICK && tilesBefore + 1 + tilesAfter <= TILES_RUN_A_TICK;
		}

		private Kind kindOf(Click click)
		{
			return click.getOn() == On.CROSSING ? Kind.CROSSING : Kind.MOVE;
		}

		private int tilesFrom(Area area, int i)
		{
			return area.getRectangles().stream().flatMap(Area.Rectangle::tiles).mapToInt(place(i)::distanceTo).min().orElseThrow();
		}

		/** What of a running tick went to the tiles beside a crossing. */
		private int tilesRunTo(Area area, int i)
		{
			int tiles = tilesFrom(area, i);
			return tiles < TILES_RUN_A_TICK ? tiles : 0;
		}

		private Stream<Stretch> walksAt(int i)
		{
			return Stream.ofNullable(moments.get(i).getRoute()).flatMap(route -> route.getStretches().stream()).filter(stretch -> stretch.getMove() == null);
		}

		private Route.BankStop stopHeldAt(int i)
		{
			return moments.get(i).getRoute() == null ? null : moments.get(i).getRoute().getStop();
		}

		private Stream<Made> clicksOnRows(int upTo)
		{
			return IntStream.rangeClosed(clicksUsedUpTo + 1, upTo).boxed()
				.flatMap(i -> moments.get(i).getClicks().stream().filter(click -> click.getRow() != null).map(click -> new Made(i, click)));
		}

		private Stream<Click> clicksAt(int i, On on)
		{
			return moments.get(i).getClicks().stream().filter(click -> click.getOn() == on);
		}

		private WorldPoint tile(int i)
		{
			return moments.get(i).getTile();
		}

		private WorldPoint place(int i)
		{
			return moments.get(i).getPlace();
		}
	}

	static String inWords(WorldPoint tile)
	{
		return tile.getX() + " " + tile.getY() + " " + tile.getPlane();
	}
}
