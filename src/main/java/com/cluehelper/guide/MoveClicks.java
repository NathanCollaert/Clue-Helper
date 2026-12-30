package com.cluehelper.guide;

import com.cluehelper.model.*;
import com.cluehelper.player.*;
import com.cluehelper.route.Routes;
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
 * the game refused is closed.
 */
@Slf4j
@Singleton
public class MoveClicks
{
	private static final float BEFORE_THE_ROUTE_IS_ASKED_FOR = -2;
	/** What a move may take longer than its row says. */
	private static final int TICKS_TO_SPARE = 3;
	private static final int TICKS_A_REFUSAL_TAKES = 1;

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
	int clickedAt;
	WorldPoint clickedFrom;
	/** What the game said right after. Null for nothing. */
	String message;
	/** A teleport that went nowhere counts as refused only where nothing was clicked after it. */
	boolean isFollowedByAClick;
	/** A teleport whose thing was clicked and whose pick is still to come. Null for none. */
	Transport awaitingPick;

	public void start()
	{
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		clicked = null;
		awaitingPick = null;
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked click)
	{
		isFollowedByAClick = true;
		awaitingPick = null;
		Transport move = guide.getShown() == null ? null : guide.getShown().getMove();
		if (move == null || move.getTarget() == null)
		{
			return;
		}
		Target target = move.getTarget();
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
				carryOut(move);
			}
			else if (isOnTheThing)
			{
				awaitingPick = move;
			}
		}
	}

	/** A pick made with a key is no click, so the teleport that then plays says that it was made. */
	@Subscribe
	public void onAnimationChanged(AnimationChanged event)
	{
		if (awaitingPick != null && event.getActor() == client.getLocalPlayer() && event.getActor().getAnimation() != -1)
		{
			routes.hold(awaitingPick, awaitingPick.getTicks() + TICKS_TO_SPARE);
			carryOut(awaitingPick);
		}
	}

	private void carryOut(Transport move)
	{
		clicked = move;
		clickedAt = client.getTickCount();
		clickedFrom = tile();
		message = null;
		isFollowedByAClick = false;
		awaitingPick = null;
	}

	/** Whether the teleport's last click was made and it has neither taken the player nor run out of its time. */
	public boolean isUnderWay(Transport move)
	{
		return clicked != null && clicked.equals(move);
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
		if (clicked == null)
		{
			return;
		}
		if (clickedFrom == null || !clickedFrom.equals(tile()))
		{
			clicked = null;
		}
		else if (client.getTickCount() - clickedAt > clicked.getTicks() + TICKS_TO_SPARE)
		{
			if (message != null && !isFollowedByAClick)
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
