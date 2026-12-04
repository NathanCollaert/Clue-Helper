package com.cluehelper.guide;

import com.cluehelper.transport.MenuLine;
import java.util.function.Supplier;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;

/**
 * Scrolls an open list so the guide's row is at the top: the fairy ring's travel log to the code being dialled, the
 * Minigame Teleport grid to the row's game, the lectern's tablets to the one the task makes, the portal nexus to the
 * row's destination. Once per opening of the list and row: the player can then scroll away. A fairy log search the
 * player types shows the game's own results.
 * Client thread.
 */
@Singleton
public class ListScroll
{
	public static final int BUILD_FAIRY_LOG_SCRIPT = 8080;
	private static final int NONE = -1;

	@Inject
	Client client;
	@Inject
	StepGuide guide;
	@Inject
	FairyDials fairyDials;
	@Inject
	MenuLines menuLines;

	int scrolledRow = NONE;

	/** Run every frame, so a list the game builds after it opens is scrolled once its row is there. */
	public void refresh()
	{
		boolean listOpen = scrollTo(InterfaceID.FairyringsLog.CONTENTS, InterfaceID.FairyringsLog.SCROLLBAR, this::fairyLogRow)
			|| scrollTo(InterfaceID.Minigames.MINIGAMES, InterfaceID.Minigames.SCROLLBAR, this::minigameCard)
			|| scrollTo(InterfaceID.TeletabsCraftIf.TABLETS_SCROLL_LAYER, InterfaceID.TeletabsCraftIf.TABLETS_SCROLLBAR, guide::getListedTablet)
			|| scrollTo(InterfaceID.TelenexusTeleport.SCROLLING1, InterfaceID.TelenexusTeleport.SCROLLBAR1, this::nexusLine);
		if (!listOpen)
		{
			scrolledRow = NONE;
		}
	}

	/**
	 * Scrolls the row's nearest parent that scrolls, which needn't be the list's own layer: the lectern's is a frame
	 * around the part that scrolls.
	 *
	 * @return whether the list is open
	 */
	private boolean scrollTo(int listId, int scrollbarId, Supplier<Widget> wantedRow)
	{
		Widget list = client.getWidget(listId);
		if (list == null || list.isHidden())
		{
			return false;
		}
		Widget row = wantedRow.get();
		if (row == null || row.getId() == scrolledRow || row.isSelfHidden())
		{
			return true;
		}
		int top = row.getOriginalY();
		Widget layer = row.getParent();
		for (; layer != null && layer.getScrollHeight() <= layer.getHeight(); layer = layer.getParent())
		{
			top += layer.getOriginalY();
		}
		if (layer == null)
		{
			return true;
		}
		int lowest = layer.getScrollHeight() - layer.getHeight();
		layer.setScrollY(Math.min(top, lowest));
		client.runScript(ScriptID.UPDATE_SCROLLBAR, scrollbarId, layer.getId(), layer.getScrollY());
		scrolledRow = row.getId();
		return true;
	}

	/** The code's row in the list or among the favourites at its top; null while dialled or searching. */
	private Widget fairyLogRow()
	{
		MenuTarget target = guide.getHighlights().getMenuTarget();
		String letters = target.getLine() == MenuLine.FAIRY_CODE ? FairyDials.letters(target.getLineKey()) : null;
		if (letters == null || fairyDials.isDialled(letters) || isSearching())
		{
			return null;
		}
		return fairyDials.shownLogRow(target, letters);
	}

	private boolean isSearching()
	{
		String search = client.getVarcStrValue(VarClientID.FAIRYRINGS_SEARCHSTRING);
		return search != null && !search.isBlank();
	}

	private Widget minigameCard()
	{
		return menuLines.minigameCard(guide.getHighlights().getMenuTarget());
	}

	private Widget nexusLine()
	{
		return menuLines.nexusLine(guide.getHighlights().getMenuTarget());
	}
}
