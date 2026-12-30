package com.cluehelper.campaign;

import com.cluehelper.HiddenField;
import com.cluehelper.campaign.Measured.Stall;
import com.cluehelper.campaign.MoveTimer.*;
import com.cluehelper.guide.*;
import com.cluehelper.model.*;
import com.cluehelper.player.PlayerState;
import com.cluehelper.route.*;
import com.cluehelper.show.TargetFinder;
import com.cluehelper.travel.*;
import com.google.gson.*;
import com.google.inject.Injector;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.BiPredicate;
import java.util.stream.*;
import javax.inject.*;
import lombok.Getter;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.eventbus.*;
import net.runelite.http.api.RuneLiteAPI;

/** Reads in the client what a {@link MoveTimer} is to know of each tick, and says of each click what it was on. For the client thread. */
@Singleton
class MovesInGame
{
	private static final List<Integer> DIALOGUES = List.of(InterfaceID.ChatLeft.UNIVERSE, InterfaceID.ChatRight.UNIVERSE, InterfaceID.ChatBoth.UNIVERSE,
		InterfaceID.Chatmenu.UNIVERSE, InterfaceID.Messagebox.UNIVERSE, InterfaceID.Objectbox.UNIVERSE, InterfaceID.ObjectboxDouble.UNIVERSE,
		InterfaceID.Menu.LJ_LAYER1);
	private static final List<String> PUT_ON = List.of("Wear", "Wield", "Equip", "Hold");
	private static final List<String> OPEN = List.of("Open");
	private static final int NO_ANIMATION = -1;

	@Inject
	private Client client;

	@Inject
	private EventBus eventBus;

	private Guide guide;
	private MoveClicks moveClicks;
	private Routes routes;
	private TargetFinder targetFinder;
	private Recorder recorder;
	private Walks walks;

	/** Null while nothing is recorded. */
	private MoveTimer timer;
	private String recording;
	private final Map<String, List<Measured>> piecesByRecording = new LinkedHashMap<>();
	/** Of every recording of the step, the last one's too. */
	@Getter
	private List<Measured> pieces = List.of();

	private final List<Click> clicks = new ArrayList<>();
	private boolean isLoadingSeen;
	/** The move whose thing was clicked last: what is marked after that is in what it opened. Null for none. */
	private Transport opened;

	void start(Injector mainPlugin)
	{
		guide = mainPlugin.getInstance(Guide.class);
		moveClicks = mainPlugin.getInstance(MoveClicks.class);
		routes = mainPlugin.getInstance(Routes.class);
		targetFinder = mainPlugin.getInstance(TargetFinder.class);
		recorder = mainPlugin.getInstance(Recorder.class);
		walks = mainPlugin.getInstance(Walks.class);
		eventBus.register(this);
	}

	void stop()
	{
		eventBus.unregister(this);
	}

	void forgetTheLastStep()
	{
		timer = null;
		piecesByRecording.clear();
		pieces = List.of();
	}

	/** At the tick of the recording's first line. Another one of the same step has pieces of its own. */
	void beginARecording(String name, Step step, PlayerState player)
	{
		cut(true);
		List<Area> places = routes.placesStillToDo(step, player);
		timer = new MoveTimer(places.size() == 1 ? places.get(0) : null, isADoorway());
		recording = name;
		clicks.clear();
		opened = null;
	}

	void see(PlayerState player)
	{
		if (timer != null)
		{
			timer.see(Moment.builder()
				.tile(client.getLocalPlayer().getWorldLocation())
				.place(player.getTile())
				.route(routes.getAnswer().getRoute())
				.line(guide.getShown() == null || guide.getShown().getNow() == null ? null : guide.getShown().getNow().getSubStep())
				.bankOpen(player.isBankOpen())
				.stalls(stallsNow())
				.carried(player.getCarried())
				.worn(player.getWorn().keySet())
				.clicks(List.copyOf(clicks))
				.build());
			cut(false);
		}
		clicks.clear();
		isLoadingSeen = false;
	}

	/** Beside each recording of the step. */
	void endTheStep()
	{
		cut(true);
		piecesByRecording.forEach((name, ofIt) -> recorder.writeMoves(name, ofIt.stream().map(MovesInGame::inJson).collect(Collectors.toList())));
		timer = null;
	}

	private void cut(boolean isEnded)
	{
		if (timer != null)
		{
			piecesByRecording.put(recording, timer.pieces(isEnded));
			pieces = piecesByRecording.values().stream().flatMap(List::stream).collect(Collectors.toList());
		}
	}

	/** Without what says nothing. A piece that was not measured has no number of ticks. */
	private static String inJson(Measured piece)
	{
		JsonObject written = RuneLiteAPI.GSON.toJsonTree(piece).getAsJsonObject();
		written.entrySet().removeIf(field -> field.getValue().equals(new JsonObject()) || field.getValue().equals(new JsonPrimitive(false)));
		if (piece.getNotMeasured() != null)
		{
			written.remove("halfTicks");
		}
		return written.toString();
	}

	private Set<Stall> stallsNow()
	{
		Set<Stall> stalls = EnumSet.noneOf(Stall.class);
		if (client.getLocalPlayer().getAnimation() != NO_ANIMATION)
		{
			stalls.add(Stall.ANIMATION);
		}
		if (isLoadingSeen)
		{
			stalls.add(Stall.LOADING);
		}
		if (DIALOGUES.stream().anyMatch(this::isShown))
		{
			stalls.add(Stall.DIALOGUE);
		}
		if (isShown(InterfaceID.BankpinKeypad.UNIVERSE))
		{
			stalls.add(Stall.BANK_PIN);
		}
		if (client.getVarpValue(VarPlayerID.OPTION_RUN) == 0 || client.getEnergy() == 0)
		{
			stalls.add(Stall.NOT_RUNNING);
		}
		return stalls;
	}

	private boolean isShown(int component)
	{
		Widget widget = client.getWidget(component);
		return widget != null && !widget.isHidden();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged change)
	{
		isLoadingSeen |= change.getGameState() == GameState.LOADING;
	}

	/** Of what the guide does not name only a walk and the opening of a door are kept, and neither with what it was. */
	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked click)
	{
		if (timer != null)
		{
			clickOn(click).ifPresent(clicks::add);
		}
	}

	private Optional<Click> clickOn(MenuOptionClicked click)
	{
		if (click.getMenuAction() == MenuAction.WALK)
		{
			return Optional.of(Click.on(On.GROUND));
		}
		return clickOnTheMove(click)
			.or(() -> Optional.ofNullable(routes.getAnswer().getRoute()).flatMap(route -> clickOnTheWay(click, route)))
			.or(() -> isOnAnObject(click) && Target.isAnyOf(click.getMenuOption(), OPEN) ? Optional.of(Click.on(On.DOOR)) : Optional.empty());
	}

	private Optional<Click> clickOnTheMove(MenuOptionClicked click)
	{
		Transport move = guide.getShown() == null ? null : guide.getShown().getMove();
		if (move == null || move.getTarget() == null)
		{
			return Optional.empty();
		}
		if (isSeveralActs(move))
		{
			return move.getProgram().stream().anyMatch(act -> isOn(act.getTarget(), click)) ? Optional.of(Click.on(On.WHOLE_THING, move)) : Optional.empty();
		}
		Target target = move.getTarget();
		boolean isThePick = target.picks().anyMatch(pick -> Target.isTheSame(click.getMenuOption(), pick));
		if (isOn(target, click))
		{
			opened = move;
			return Optional.of(Click.on(target.getChoice() == null || isThePick ? On.WHOLE_THING : On.THING, move));
		}
		boolean isOpen = opened == move || target.getMinigame() != null;
		boolean isMarkedInIt = isOpen && targetFinder.getParts().stream().anyMatch(part -> part.getWords().isEmpty() && part.isOn(click.getMenuEntry()));
		return isThePick || isMarkedInIt ? Optional.of(Click.on(On.PICK, move)) : Optional.empty();
	}

	static boolean isSeveralActs(Transport move)
	{
		return move.getProgram() != null && move.getProgram().size() > 1;
	}

	private Optional<Click> clickOnTheWay(MenuOptionClicked click, Route route)
	{
		Optional<Transport> crossing = route.getStretches().stream().flatMap(stretch -> stretch.getCrossings().stream()).map(Course.Crossing::getRow)
			.filter(row -> isOn(row.getTarget(), click)).findFirst();
		if (crossing.isPresent())
		{
			return Optional.of(Click.on(On.CROSSING, crossing.get()));
		}
		if (route.getStop() != null && isOn(route.getStop().getBank().getTarget(), click))
		{
			return Optional.of(Click.on(On.BANK));
		}
		boolean isToPutOn = Target.isAnyOf(click.getMenuOption(), PUT_ON) && route.getToPutOn().values().stream().anyMatch(items -> items.contains(click.getItemId()));
		return isToPutOn ? Optional.of(new Click(On.ITEM_TO_PUT_ON, null, click.getItemId(), client.getItemDefinition(click.getItemId()).getName())) : Optional.empty();
	}

	private static boolean isOnAnObject(MenuOptionClicked click)
	{
		return click.getMenuAction().name().startsWith("GAME_OBJECT");
	}

	/** As the plugin itself tells it when it holds the route. */
	private boolean isOn(Target target, MenuOptionClicked click)
	{
		if (target == null)
		{
			return false;
		}
		try
		{
			Method isOnTheThing = MoveClicks.class.getDeclaredMethod("isOnTheThing", Target.class, MenuEntry.class);
			isOnTheThing.setAccessible(true);
			return (boolean) isOnTheThing.invoke(moveClicks, target, click.getMenuEntry());
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("The plugin no longer tells what a click was on by that name", e);
		}
	}

	private BiPredicate<WorldPoint, WorldPoint> isADoorway()
	{
		CollisionMap map = (CollisionMap) HiddenField.get(walks, "map");
		return (near, far) ->
		{
			int side = far.getY() > near.getY() ? CollisionMap.NORTH : far.getX() > near.getX() ? CollisionMap.EAST
				: far.getY() < near.getY() ? CollisionMap.SOUTH : CollisionMap.WEST;
			boolean isStraight = far.getX() == near.getX() || far.getY() == near.getY();
			return map != null && isStraight
				&& (map.stepsFrom(near.getX(), near.getY(), near.getPlane()) & map.walls(near.getX(), near.getY(), near.getPlane()) & side) != 0;
		};
	}
}
