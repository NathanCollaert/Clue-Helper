package com.cluehelper.show;

import java.awt.Color;
import java.awt.Graphics2D;
import net.runelite.client.ui.FontManager;

/** The white cap of a keyboard's key, on a thing to click whose list has a key for the pick. */
class KeyCap
{
	static final int HEIGHT = 14;
	private static final int BESIDE_THE_KEY = 3;
	private static final int CORNER = 4;
	private static final int SIDE_HEIGHT = 2;
	private static final Color TOP = new Color(236, 236, 232);
	private static final Color SIDE = new Color(150, 150, 150);

	static int widthOf(Graphics2D graphics, String key)
	{
		return Math.max(HEIGHT - 1, graphics.getFontMetrics(FontManager.getRunescapeSmallFont()).stringWidth(key) + 2 * BESIDE_THE_KEY);
	}

	static void draw(Graphics2D graphics, String key, int left, int top)
	{
		int width = widthOf(graphics, key);
		graphics.setColor(Color.BLACK);
		graphics.fillRoundRect(left, top, width, HEIGHT, CORNER, CORNER);
		graphics.setColor(SIDE);
		graphics.fillRect(left + 1, top + 1, width - 2, HEIGHT - 2);
		graphics.setColor(TOP);
		graphics.fillRect(left + 1, top + 1, width - 2, HEIGHT - 2 - SIDE_HEIGHT);
		graphics.setColor(Color.BLACK);
		graphics.setFont(FontManager.getRunescapeSmallFont());
		graphics.drawString(key, left + (width - graphics.getFontMetrics().stringWidth(key) + 1) / 2, top + HEIGHT - SIDE_HEIGHT);
	}
}
