package com.cluehelper.ui;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.*;
import com.cluehelper.step.SubStep;
import java.awt.Graphics2D;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.*;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

public class ItemHighlightOverlay extends WidgetItemOverlay
{
	@Inject
	Client client;
	@Inject
	StepGuide guide;
	@Inject
	ClueHelperConfig config;
	@Inject
	Highlighter highlighter;
	@Inject
	LeftClicks leftClicks;
	@Inject
	SceneOverlay sceneOverlay;

	ItemHighlightOverlay()
	{
		showOnInventory();
		showOnEquipment();
		showOnBank();
	}

	@Override
	public void renderItemOverlay(Graphics2D graphics, int itemId, WidgetItem item)
	{
		boolean inBank = item.getWidget() != null && WidgetUtil.componentToInterface(item.getWidget().getId()) == InterfaceID.BANKMAIN;
		boolean usedOnPath = !inBank && sceneOverlay.pathItems().contains(itemId);
		boolean marked = inBank ? guide.getHighlights().getBankItems().contains(itemId)
			: guide.getHighlights().getItems().contains(itemId) || usedOnPath;
		if (!config.highlight() || !marked || !inBank && (guide.isTravelling() || isUsedAfterTheBank()))
		{
			return;
		}
		boolean leftClick = inBank ? leftClicks.withdraws(itemId, guide.stillToWithdraw(itemId), item.getQuantity()) : usedOnPath || guide.getHighlights().getFillItems().contains(itemId);
		highlighter.item(graphics, itemId, item.getQuantity(), item.getCanvasBounds(), leftClick);
	}

	/**
	 * With the bank open, a carried item is marked only to deposit it: a teleport marked there reads as one to put in the
	 * bank, though it is used once the bank is closed.
	 */
	private boolean isUsedAfterTheBank()
	{
		SubStep current = guide.getCurrent();
		return Widgets.shown(client, InterfaceID.Bankmain.UNIVERSE) && (current == null || !current.isDeposit());
	}
}
