package com.cluehelper.ui;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.*;
import com.cluehelper.memory.BankMemory;
import com.cluehelper.player.PlayerModel;
import com.cluehelper.step.SubStep;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import javax.inject.Inject;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.*;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

public class ItemHighlightOverlay extends WidgetItemOverlay
{
	private static final Color SHORT = new Color(255, 144, 64);
	private static final Color CARRIED = new Color(60, 224, 60);

	@Inject
	BankMemory bankMemory;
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
	@Inject
	PlayerModel player;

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
		if (config.highlight() && inBank && !marked && guide.isWantedThisVisit(itemId))
		{
			drawCarriedOfWanted(graphics, itemId, item.getCanvasBounds());
			return;
		}
		if (!config.highlight() || !marked || !inBank && (guide.isTravelling() || isUsedAfterTheBank()))
		{
			return;
		}
		boolean leftClick = inBank ? leftClicks.withdraws(itemId, guide.stillToWithdraw(itemId), item.getQuantity()) : usedOnPath || guide.getHighlights().getFillItems().contains(itemId);
		highlighter.item(graphics, itemId, item.getQuantity(), item.getCanvasBounds(), leftClick);
		if (inBank)
		{
			drawCarriedOfWanted(graphics, itemId, item.getCanvasBounds());
		}
	}

	/** "0/8" in the slot's bottom-right corner: carried after the bank against what the step wants, green once enough. */
	private void drawCarriedOfWanted(Graphics2D graphics, int itemId, Rectangle slot)
	{
		int carried = player.carried(itemId);
		int wanted = guide.wantedAfterBank(itemId);
		String count = carried + "/" + wanted;
		graphics.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics metrics = graphics.getFontMetrics();
		int x = slot.x + slot.width - metrics.stringWidth(count);
		int y = slot.y + slot.height;
		graphics.setColor(Color.BLACK);
		graphics.drawString(count, x + 1, y + 1);
		graphics.setColor(carried >= wanted ? CARRIED : SHORT);
		graphics.drawString(count, x, y);
	}

	/**
	 * With the bank open, a carried item is marked only to deposit it: a teleport marked there reads as one to put in the
	 * bank, though it is used once the bank is closed.
	 */
	private boolean isUsedAfterTheBank()
	{
		SubStep current = guide.getCurrent();
		return bankMemory.isBankOpen() && (current == null || !current.isDeposit());
	}
}
