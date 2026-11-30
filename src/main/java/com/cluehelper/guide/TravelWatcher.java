package com.cluehelper.guide;

import com.cluehelper.memory.UnlockMemory;
import com.cluehelper.player.*;
import com.cluehelper.route.RoutePlanner;
import com.cluehelper.step.SubStep;
import com.cluehelper.step.SubStep.Kind;
import com.cluehelper.transport.Category;
import java.util.Set;
import java.util.stream.Stream;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.WidgetUtil;
import net.runelite.client.util.Text;

/**
 * Client thread only. The current sub-step's travel: the click that starts it, its animation, the jump that lands it,
 * and the game refusing it. A new sub-step starts with none of them seen.
 */
@Singleton
class TravelWatcher
{
	private static final String CAPE_LIMIT_TEXT = "five times per day";
	private static final int NO_ANIMATION = -1;
	/** A teleport's animation can end a tick or two before the player lands. */
	private static final int LANDING_TICKS = 3;
	/** A teleport animates on its click's tick or within two: any other animation (a block while being hit) isn't travel. */
	private static final int TRAVEL_START_TICKS = 2;
	/** The Grouping teleport starts its animation 3-6 ticks after the click. */
	private static final int MINIGAME_TRAVEL_START_TICKS = 7;
	/** The fixed, resizable classic and resizable modern layouts, whose stones open the side panel tabs. */
	private static final Set<Integer> TOPLEVELS = Set.of(InterfaceID.TOPLEVEL, InterfaceID.TOPLEVEL_OSRS_STRETCH,
		InterfaceID.TOPLEVEL_PRE_EOC);

	@Inject
	Client client;
	@Inject
	RoutePlanner routes;
	@Inject
	PlayerModel player;
	@Inject
	UnlockMemory unlocks;
	@Inject
	MenuLines menuLines;
	@Inject
	SceneObjects sceneObjects;
	final ChangeRefusal changeRefusal = new ChangeRefusal();
	final TeleportRefusal teleportRefusal = new TeleportRefusal();
	boolean jumpedThisSubStep;
	int teleportAnimatedTick = ActWatcher.NEVER;
	int travelClickTick = ActWatcher.NEVER;
	/** The travel sub-step's own animation is playing: one that started right after a click during it. */
	boolean travelStarted;
	/**
	 * The fairy ring sub-step's code took the player away: the leaving animation played during it. The last ring's
	 * arrival animation is still playing when the next code is dialled, so any animation won't do.
	 */
	boolean ringVanished;

	void onGameTick(SubStep current, boolean jumped)
	{
		jumpedThisSubStep |= jumped;
		travelStarted = isTravelStep(current) && isAnimating() && (travelStarted || isJustClicked(current));
		if (travelStarted && current.isTravel())
		{
			teleportAnimatedTick = client.getTickCount();
		}
		ringVanished |= isRingStep(current) && isVanishing();
	}

	/** {@code target} is what the current sub-step marks in menus. */
	void onMenuOptionClicked(MenuOptionClicked event, SubStep current, MenuTarget target)
	{
		if (isTravelStep(current) && mayStartTravel(event) && !opensItsList(event, target) && !isOtherObject(event, target))
		{
			travelClickTick = client.getTickCount();
		}
		if (current == null || current.getKind() != Kind.TELEPORT || current.getRow() == null)
		{
			return;
		}
		boolean onItem = (target.getItemIds().contains(event.getItemId())
			|| target.getItemNames().contains(MenuLabels.normalise(event.getMenuTarget())))
			&& menuLines.isTeleportClick(target, Text.removeTags(event.getMenuOption()));
		boolean onObject = StepGuide.isObjectClick(event) && target.getObjectIds().contains(event.getId());
		boolean onMapButton = menuLines.isMapButton(target, event.getWidget());
		if ((onItem || onObject || onMapButton) && !current.getRow().isOpensMenu())
		{
			teleportRefusal.clicked(client.getTickCount(), player.getPosition().getTile());
		}
	}

	/** Game and MESBOX lines that may mean the game refused the current teleport or book change. */
	void onChatMessage(ChatMessage message, SubStep current)
	{
		boolean gameLine = message.getType() == ChatMessageType.GAMEMESSAGE || message.getType() == ChatMessageType.MESBOX;
		if (gameLine && current != null && current.getKind() == Kind.TELEPORT && current.getRow() != null)
		{
			teleportRefusal.onGameLine(current.getRow().getName(), client.getTickCount());
		}
		if (message.getType() != ChatMessageType.MESBOX || current == null || current.getChange() == null)
		{
			return;
		}
		String text = Text.removeTags(message.getMessage());
		if (text.contains(CAPE_LIMIT_TEXT))
		{
			routes.onCapeChangesRefused();
			return;
		}
		changeRefusal.suspect(current.getChange().getName(), current.getBook(), client.getTickCount());
	}

	/** Tells the planner of a book change or teleport the game refused, once its check tick has come. */
	void checkRefusals(SubStep current)
	{
		String refusedChange = changeRefusal.refused(client.getTickCount(), client.getVarbitValue(VarbitID.SPELLBOOK));
		if (refusedChange != null)
		{
			routes.onRowRefused(refusedChange);
		}
		Player local = client.getLocalPlayer();
		String currentRow = current == null || current.getRow() == null ? null : current.getRow().getName();
		boolean standingStill = local != null && local.getAnimation() == NO_ANIMATION;
		String refused = teleportRefusal.refused(client.getTickCount(), currentRow, player.getPosition().getTile(), standingStill);
		if (refused != null)
		{
			routes.onRowRefused(refused);
			if (current != null && current.getRow() != null)
			{
				unlocks.onTeleportRefused(current.getRow());
			}
		}
	}

	/** A new sub-step starts with no click, animation or jump seen during it. */
	void reset()
	{
		jumpedThisSubStep = false;
		teleportAnimatedTick = ActWatcher.NEVER;
		travelClickTick = ActWatcher.NEVER;
		travelStarted = false;
		ringVanished = false;
	}

	void clear()
	{
		reset();
		changeRefusal.clear();
		teleportRefusal.clear();
	}

	/** A teleport or book change is under way, until the player lands: its item, spell and tab are already used. */
	boolean isTravelling()
	{
		boolean landing = !jumpedThisSubStep && teleportAnimatedTick != ActWatcher.NEVER
			&& client.getTickCount() - teleportAnimatedTick <= LANDING_TICKS;
		return travelStarted && isAnimating() || landing;
	}

	/** Travelling, or its click just made: a plan that comes now waits for the landing. */
	boolean isUnderway(SubStep current)
	{
		return isTravelling() || isJustClicked(current);
	}

	/** Any floor: Shortest Path puts some landings on the wrong one. */
	boolean hasLanded(SubStep step, WorldPoint tile)
	{
		return jumpedThisSubStep && tile != null && tile.distanceTo2D(step.getGoal()) <= step.getRadius();
	}

	/** A chained code's ring with no landing of its own: any landing, or the player back after vanishing. */
	boolean hasLeftByRing()
	{
		return jumpedThisSubStep || ringVanished && !isVanishing();
	}

	static boolean isRingStep(SubStep current)
	{
		return current != null && current.getKind() == Kind.FAIRY_RING;
	}

	/**
	 * A click during the travel sub-step, in the ticks before its animation would show. The click already spends the
	 * teleport (a scroll leaves the book), so a plan searched right after it is one without that teleport: held back
	 * like a plan that comes during the animation, or the guide would point at another way out until the landing.
	 */
	private boolean isJustClicked(SubStep current)
	{
		return travelClickTick != ActWatcher.NEVER && client.getTickCount() - travelClickTick <= travelStartTicks(current);
	}

	/**
	 * A walk, an attack or a side panel tab never teleports: the hit or block animation that follows one while fighting
	 * isn't travel, and taking it for travel hides the step's highlights.
	 */
	private static boolean mayStartTravel(MenuOptionClicked event)
	{
		boolean tabStone = event.getMenuAction() == MenuAction.CC_OP
			&& TOPLEVELS.contains(WidgetUtil.componentToInterface(event.getParam1()));
		return event.getMenuAction() != MenuAction.WALK && !tabStone
			&& !StepGuide.ATTACK.equalsIgnoreCase(Text.removeTags(event.getMenuOption()));
	}

	/**
	 * A click on the teleport's own item that only opens its list (the scroll book's Open): the hit or block animation that
	 * follows one while fighting isn't travel either, and would hide the book's outlined scroll.
	 */
	private boolean opensItsList(MenuOptionClicked event, MenuTarget target)
	{
		boolean onItem = target.getItemIds().contains(event.getItemId());
		return onItem && !menuLines.isTeleportClick(target, Text.removeTags(event.getMenuOption()));
	}

	/**
	 * A click on a scene object that isn't the teleport's own: drinking from a house's pool next to its jewellery box
	 * animates like the box's teleport would.
	 */
	private boolean isOtherObject(MenuOptionClicked event, MenuTarget target)
	{
		return event.getMenuAction().name().startsWith("GAME_OBJECT")
			&& Stream.concat(Stream.of(target), target.getAlternatives().stream())
				.noneMatch(teleport -> sceneObjects.isFormOf(event.getId(), teleport.getObjectIds()));
	}

	private static int travelStartTicks(SubStep current)
	{
		boolean minigame = current != null && current.getRow() != null && current.getRow().getCategory() == Category.MINIGAME;
		return minigame ? MINIGAME_TRAVEL_START_TICKS : TRAVEL_START_TICKS;
	}

	private static boolean isTravelStep(SubStep current)
	{
		return current != null && (current.isTravel() || current.getChange() != null);
	}

	private boolean isAnimating()
	{
		Player local = client.getLocalPlayer();
		return local != null && local.getAnimation() != NO_ANIMATION;
	}

	private boolean isVanishing()
	{
		Player local = client.getLocalPlayer();
		return local != null && local.getAnimation() == AnimationID.HUMAN_FAIRY_VANISH;
	}

	/** Client thread only. A refused book change leaves the book as it was; two ticks later shows whether it changed. */
	private static final class ChangeRefusal
	{
		private static final int CHECK_TICKS = 2;

		String candidate;
		Book book;
		int checkTick;

		/** A MESBOX line during the change: the change is suspect until its check tick. */
		void suspect(String change, Book book, int tick)
		{
			candidate = change;
			this.book = book;
			checkTick = tick + CHECK_TICKS;
		}

		/** The change the game refused, once its check tick has come and the book is not the one it changes to; null otherwise. */
		String refused(int tick, int spellbookVarbit)
		{
			if (candidate == null || tick < checkTick)
			{
				return null;
			}
			String refused = spellbookVarbit != book.ordinal() ? candidate : null;
			candidate = null;
			return refused;
		}

		void clear()
		{
			candidate = null;
		}
	}

	/** Client thread only. A game message right after a teleport click, with no animation, means the game refused it. */
	static final class TeleportRefusal
	{
		/** A teleport animates on its click's tick or within two: three ticks without one means it was refused. */
		private static final int CHECK_TICKS = 3;

		int clickTick = ActWatcher.NEVER;
		WorldPoint clickTile;
		String row;
		int checkTick = ActWatcher.NEVER;

		void clicked(int tick, WorldPoint tile)
		{
			clickTick = tick;
			clickTile = tile;
		}

		/** A game line within a tick of the click: the row is suspect until its check tick. */
		void onGameLine(String rowName, int tick)
		{
			if (clickTick != ActWatcher.NEVER && tick - clickTick <= 1)
			{
				row = rowName;
				checkTick = tick + CHECK_TICKS;
			}
		}

		/**
		 * The row the game refused, once its check tick has come while the step is still its teleport and the player stands
		 * by the click's tile without animating; null otherwise.
		 */
		String refused(int tick, String currentRow, WorldPoint tile, boolean standingStill)
		{
			if (row == null || tick < checkTick)
			{
				return null;
			}
			boolean sameStep = row.equals(currentRow);
			boolean stayed = tile != null && clickTile != null && !PositionRules.teleported(clickTile, tile);
			String refused = sameStep && stayed && standingStill ? row : null;
			row = null;
			clickTick = ActWatcher.NEVER;
			return refused;
		}

		void clear()
		{
			row = null;
			clickTick = ActWatcher.NEVER;
		}
	}
}
