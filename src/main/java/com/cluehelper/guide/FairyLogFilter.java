package com.cluehelper.guide;

import com.cluehelper.transport.MenuLine;
import java.util.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;

/**
 * While the sub-step dials a fairy ring code, the ring's travel log is scrolled so the code's row is at the top, once
 * per opening of the log and code: the player can then scroll away. A search the player types shows the game's own results.
 * Client thread.
 */
@Singleton
public class FairyLogFilter
{
	public static final int BUILD_LOG_SCRIPT = 8080;
	private static final int NONE = -1;

	@Inject
	Client client;
	@Inject
	StepGuide guide;
	@Inject
	FairyDials fairyDials;
	@Inject
	ClientThread clientThread;

	int scrolledRow = NONE;

	/**
	 * The game builds the list again when it opens and about every tick after. Scrolled once the first build is over:
	 * the scrollbar's script can't run inside the build's.
	 */
	public void onScriptPostFired(ScriptPostFired event)
	{
		if (event.getScriptId() == BUILD_LOG_SCRIPT)
		{
			clientThread.invokeLater(this::refresh);
		}
	}

	/** Scrolls the open list to a new code, in the list or among the favourites at its top. */
	public void refresh()
	{
		Widget contents = client.getWidget(InterfaceID.FairyringsLog.CONTENTS);
		if (contents == null || contents.isHidden())
		{
			scrolledRow = NONE;
			return;
		}
		Widget row = wantedRow();
		Widget parent = row == null ? null : row.getParent();
		boolean inList = parent != null && parent.getId() == contents.getId();
		boolean inFavourites = parent != null && parent.getParentId() == contents.getId();
		if (row == null || row.getId() == scrolledRow || row.isSelfHidden() || !inList && !inFavourites)
		{
			return;
		}
		int top = row.getOriginalY() + (inList ? 0 : parent.getOriginalY());
		int lowest = Math.max(0, contents.getScrollHeight() - contents.getHeight());
		contents.setScrollY(Math.min(top, lowest));
		client.runScript(ScriptID.UPDATE_SCROLLBAR, InterfaceID.FairyringsLog.SCROLLBAR, contents.getId(), contents.getScrollY());
		scrolledRow = row.getId();
	}

	/** Null for none. */
	private Widget wantedRow()
	{
		Widget contents = client.getWidget(InterfaceID.FairyringsLog.CONTENTS);
		MenuTarget target = guide.getHighlights().getMenuTarget();
		String letters = target.getLine() == MenuLine.FAIRY_CODE ? FairyDials.letters(target.getLineKey()) : null;
		if (contents == null || contents.isHidden() || letters == null || fairyDials.isDialled(letters) || isSearching())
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

	/**
	 * The game draws a row's code at the row's height: in the list as its dynamic children, among the favourites as a
	 * text beside the row.
	 */
	static List<Widget> codeBeside(Widget row)
	{
		Widget parent = row.getParent();
		if (parent == null)
		{
			return List.of();
		}
		List<Widget> beside = new ArrayList<>();
		for (Widget drawn : orNone(parent.getDynamicChildren()))
		{
			if (drawn.getOriginalY() == row.getOriginalY())
			{
				beside.add(drawn);
			}
		}
		for (Widget laidOut : orNone(parent.getStaticChildren()))
		{
			if (laidOut != row && laidOut.getOriginalY() == row.getOriginalY() && Widgets.hasText(laidOut))
			{
				beside.add(laidOut);
			}
		}
		return beside;
	}

	private static Widget[] orNone(Widget[] children)
	{
		return children == null ? new Widget[0] : children;
	}
}
