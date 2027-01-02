package com.cluehelper.guide;

import com.cluehelper.model.*;
import com.cluehelper.player.*;
import com.cluehelper.route.Routes;
import com.cluehelper.travel.Course;
import java.util.List;
import javax.inject.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetUtil;
import net.runelite.client.eventbus.*;

/**
 * Sees the player click the route's next teleport or ride: the route is held while it is carried out, and a teleport
 * the game refused is closed. Sees a crossing of the walk clicked, too, and says while it carries the player.
 */
@Slf4j
@Singleton
public class MoveClicks
{
	/** And after the player is read: at the same priority as that, this class would come first, by its name. */
	private static final float BEFORE_THE_ROUTE_IS_ASKED_FOR = -2.5f;
	/** What a move may take longer than its row says. */
	private static final int TICKS_TO_SPARE = 3;
	private static final int TICKS_A_REFUSAL_TAKES = 1;
	/** A crossing that is not over this long after its click is given up, as one that failed. */
	private static final int LONGEST_CROSSING = 50;

	@Inject
	EventBus eventBus;

	@Inject
	Client client;

	@Inject
	Guide guide;

	@Inject
	PlayerReader playerReader;

	@Inject
	Routes routes;

	/** The teleport whose last click was made, while it is not known whether it took the player. Null for none. */
	Transport clicked;
	/** The act that was clicked where it comes before the teleport's own, such as a spellbook change. Null for its own. */
	SubStep clickedBefore;
	int clickedAt;
	WorldPoint clickedFrom;
	/** What the game said right after. Null for nothing. */
	String message;
	/** A teleport that went nowhere counts as refused only where nothing was clicked after it. */
	boolean isFollowedByAClick;
	/** A teleport whose thing was clicked and whose pick is still to come. Null for none. */
	Transport awaitingPick;
	/** A crossing of the walk whose thing was clicked. Null for none. */
	Course.Crossing crossed;
	int crossedAt;
	/** Where the player stood at the tick before, while a crossing is clicked. Null where it was not known. */
	WorldPoint tileBefore;

	public void start()
	{
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		clicked = null;
		awaitingPick = null;
		crossed = null;
		guide.carriedOver = null;
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked click)
	{
		isFollowedByAClick = true;
		awaitingPick = null;
		noteACrossing(click);
		Transport move = guide.getShown() == null ? null : guide.getShown().getMove();
		if (move == null || move.getTarget() == null)
		{
			return;
		}
		SubStep before = actBeforeItsOwn();
		Target target = before == null ? move.getTarget() : before.getTarget();
		boolean isOnTheThing = isOnTheThing(target, click.getMenuEntry());
		boolean isLast = target.getChoice() == null ? isOnTheThing : target.picks().anyMatch(pick -> isClicked(pick, click));
		if (isOnTheThing || isLast)
		{
			routes.hold(move, move.getTicksBefore() + move.getTicks() + TICKS_TO_SPARE);
		}
		if (move.getStart() == null)
		{
			if (isLast)
			{
				carryOut(move, before);
			}
			else if (isOnTheThing)
			{
				awaitingPick = move;
			}
		}
	}

	/** A click on a tab or the inventory stops nobody on the way to a crossing, and none stops the one that carries. */
	private void noteACrossing(MenuOptionClicked click)
	{
		if (guide.carriedOver != null)
		{
			return;
		}
		Course.Crossing next = guide.getShown() == null ? null : guide.getShown().getCrossing();
		Target target = next == null ? null : next.getRow().getTarget();
		if (target != null && isOnTheThing(target, click.getMenuEntry()))
		{
			crossed = next;
			crossedAt = client.getTickCount();
			tileBefore = tile();
		}
		else if (click.getMenuEntry().getWidget() == null)
		{
			crossed = null;
		}
	}

	private void followTheCrossing()
	{
		if (crossed == null)
		{
			return;
		}
		WorldPoint tile = tile();
		boolean isCarried = tile != null && client.getTickCount() - crossedAt <= LONGEST_CROSSING
			&& (guide.carriedOver != null || isSettingOut(tile))
			&& Guide.isBetween(tile, crossed.getTakenAt(), crossed.getRow().getLanding().aTile());
		tileBefore = tile;
		if (isCarried)
		{
			routes.hold(null, 1);
		}
		else if (guide.carriedOver != null)
		{
			crossed = null;
		}
		guide.carriedOver = isCarried ? crossed : null;
	}

	/** Beside where the crossing is taken a tick ago and further from it now: walking up to it is the other way about. */
	private boolean isSettingOut(WorldPoint tile)
	{
		WorldPoint from = crossed.getTakenAt();
		return tileBefore != null && tileBefore.distanceTo(from) <= 1 && tile.distanceTo(from) > 1;
	}

	/** A pick made with a key is no click, so the teleport that then plays says that it was made. */
	@Subscribe
	public void onAnimationChanged(AnimationChanged event)
	{
		if (awaitingPick != null && event.getActor() == client.getLocalPlayer() && event.getActor().getAnimation() != -1)
		{
			routes.hold(awaitingPick, awaitingPick.getTicks() + TICKS_TO_SPARE);
			carryOut(awaitingPick, actBeforeItsOwn());
		}
	}

	/** The act shown where it is one of the next teleport's that comes before its own. Null for any other. */
	private SubStep actBeforeItsOwn()
	{
		Guide.Shown shown = guide.getShown();
		Guide.Entry now = shown == null ? null : shown.getNow();
		List<SubStep> acts = shown == null || shown.getMove() == null ? null : shown.getMove().getProgram();
		boolean isOne = now != null && now.getTarget() != null && acts != null && acts.subList(0, acts.size() - 1).contains(now.getSubStep());
		return isOne ? now.getSubStep() : null;
	}

	private void carryOut(Transport move, SubStep before)
	{
		clicked = move;
		clickedBefore = before;
		clickedAt = client.getTickCount();
		clickedFrom = tile();
		message = null;
		isFollowedByAClick = false;
		awaitingPick = null;
	}

	/**
	 * Whether the teleport's last click was made and it has neither taken the player nor run out of its time. After the
	 * last click of an act before its own, only while that act is still the one shown: the teleport's own is to click then.
	 */
	public boolean isUnderWay(Transport move)
	{
		return clicked != null && clicked.equals(move) && (clickedBefore == null || clickedBefore.equals(actBeforeItsOwn()));
	}

	/** The click on a line of a list may say the line, or nothing but "Continue" with the line's words on what it hits. */
	private static boolean isClicked(String pick, MenuOptionClicked click)
	{
		Widget hit = click.getWidget();
		return Target.isTheSame(click.getMenuOption(), pick) || hit != null && Target.isTheLine(hit.getText(), pick);
	}

	private boolean isOnTheThing(Target target, MenuEntry entry)
	{
		boolean isAnItemOfIt = target.getItems() != null && (entry.getItemId() < 1 || target.getItems().contains(entry.getItemId()));
		boolean isAnObjectOfIt = target.getObjects() != null && target.getObjects().contains(entry.getIdentifier());
		boolean isAnNpcOfIt = target.getNpcs() != null && entry.getNpc() != null && target.getNpcs().contains(entry.getNpc().getId());
		boolean isItsSpell = target.getSpell() != null && Target.isTheSame(entry.getTarget(), target.getSpell());
		boolean isItsButton = target.getMinigame() != null && WidgetUtil.componentToInterface(entry.getParam1()) == InterfaceID.MINIGAMES;
		return (isAnItemOfIt || isAnObjectOfIt || isAnNpcOfIt || isItsSpell || isItsButton)
			&& Target.isAnyOf(entry, target.wordsOnTheThing(), client);
	}

	/** The game gives refusals as this type; what it says of a click it cannot reach, or of a charge used, has another. */
	@Subscribe
	public void onChatMessage(ChatMessage said)
	{
		if (clicked != null && said.getType() == ChatMessageType.GAMEMESSAGE && client.getTickCount() - clickedAt <= TICKS_A_REFUSAL_TAKES)
		{
			message = said.getMessage();
		}
	}

	/** A message alone is no refusal: many a teleport that works gives one too. */
	@Subscribe(priority = BEFORE_THE_ROUTE_IS_ASKED_FOR)
	public void onGameTick(GameTick tick)
	{
		followTheCrossing();
		if (clicked == null)
		{
			return;
		}
		if (clickedFrom == null || !clickedFrom.equals(tile()))
		{
			clicked = null;
		}
		else if (client.getTickCount() - clickedAt > (clickedBefore == null ? clicked.getTicks() : clicked.getTicksBefore()) + TICKS_TO_SPARE)
		{
			// An act before the teleport's own leaves the player where they stand, and a spellbook change says something as it works.
			if (clickedBefore == null && message != null && !isFollowedByAClick)
			{
				log.debug("Refused by the game: {} {}, which said \"{}\"", clicked.getName(), clicked.getDestination(), message);
				routes.refuse(clicked);
			}
			clicked = null;
		}
	}

	/** Null where it is not known. */
	private WorldPoint tile()
	{
		return playerReader.state().map(PlayerState::getTile).orElse(null);
	}
}
