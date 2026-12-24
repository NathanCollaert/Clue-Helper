package com.cluehelper.show;

import com.cluehelper.guide.Guide;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.*;
import javax.inject.*;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.components.ImageComponent;

/** Items as pictures. All of them are one picture to the box: a panel inside a panel cannot be as wide as its rows. */
@Singleton
class ItemPictures
{
	private static final Color OR_COLOR = new Color(135, 135, 135);
	private static final Color TAKEN = new Color(95, 211, 95);
	private static final int WIDTH = 36;
	private static final int HEIGHT = 32;
	private static final float TAKEN_OPACITY = 0.4f;
	private static final String OR = "or";
	private static final int OR_MARGIN = 4;
	private static final int MOST_WAYS = 4;
	private static final String OR_ANOTHER_WAY = "or ...";

	@Inject
	ItemManager itemManager;

	/** As many in a row as fit the width, with "or" between two ways. A way of several items starts a row of its own. */
	public ImageComponent inRows(List<List<Guide.Picture>> ways, int width)
	{
		BufferedImage rows = new BufferedImage(width, howMany(List.of(ways)) * HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = rows.createGraphics();
		graphics.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics metrics = graphics.getFontMetrics();
		int x = 0;
		int y = 0;
		List<List<Guide.Picture>> shown = ways.subList(0, Math.min(MOST_WAYS, ways.size()));
		for (List<Guide.Picture> way : shown)
		{
			if (x > 0)
			{
				drawOr(OR, graphics, x, y);
				x += way.size() > 1 ? width : metrics.stringWidth(OR) + 2 * OR_MARGIN;
			}
			for (Guide.Picture picture : way)
			{
				if (x > 0 && x + WIDTH > width)
				{
					x = 0;
					y += HEIGHT;
				}
				draw(picture, graphics, x, y);
				x += WIDTH;
			}
		}
		if (shown.size() < ways.size())
		{
			drawOr(OR_ANOTHER_WAY, graphics, x, y);
		}
		graphics.dispose();
		return new ImageComponent(rows.getSubimage(0, 0, width, y + HEIGHT));
	}

	/** The pictures shown for some needs, each with its ways. */
	public int howMany(Collection<List<List<Guide.Picture>>> needs)
	{
		return needs.stream().flatMap(ways -> ways.stream().limit(MOST_WAYS)).mapToInt(List::size).sum();
	}

	private void draw(Guide.Picture picture, Graphics2D graphics, int x, int y)
	{
		graphics.setComposite(AlphaComposite.SrcOver.derive(picture.isTaken() ? TAKEN_OPACITY : 1));
		graphics.drawImage(itemManager.getImage(picture.getItem()), x, y, null);
		graphics.setComposite(AlphaComposite.SrcOver);
		if (picture.getCount() != null)
		{
			drawCount(picture, graphics, x, y);
		}
	}

	/** What is had stands above what is wanted where the two are too wide for the picture. */
	private void drawCount(Guide.Picture picture, Graphics2D graphics, int x, int y)
	{
		FontMetrics metrics = graphics.getFontMetrics();
		String count = picture.getCount();
		int baseline = y + metrics.getAscent();
		for (String row : metrics.stringWidth(count) > WIDTH ? count.split("(?=/)") : new String[]{count})
		{
			drawShadowed(graphics, row, x, baseline, picture.isTaken() ? TAKEN : Color.YELLOW);
			baseline += metrics.getAscent();
		}
	}

	private static void drawOr(String or, Graphics2D graphics, int x, int y)
	{
		drawShadowed(graphics, or, x + OR_MARGIN, y + (HEIGHT + graphics.getFontMetrics().getAscent()) / 2, OR_COLOR);
	}

	private static void drawShadowed(Graphics2D graphics, String text, int x, int baseline, Color color)
	{
		graphics.setColor(Color.BLACK);
		graphics.drawString(text, x + 1, baseline + 1);
		graphics.setColor(color);
		graphics.drawString(text, x, baseline);
	}
}
