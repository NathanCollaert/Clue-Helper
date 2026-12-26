package com.cluehelper.show;

import com.cluehelper.show.PartFinder.Part;
import java.awt.BasicStroke;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;
import java.util.regex.Pattern;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.*;
import net.runelite.client.util.ImageUtil;

/**
 * Marks what is to be clicked in the game's interfaces: an item by its outline, a line in a list by its text in the
 * colour of the marks, anything else by a box just inside it. An item and a box are filled where a left click does it.
 */
@Singleton
public class InterfaceMarks extends Overlay
{
	static final Stroke LINE = new BasicStroke(2);
	private static final int HALF_THE_LINE = 1;
	/** Not that of the key in front: "&lt;col=735a28&gt;4&lt;/col&gt;: Feldip Hills". */
	private static final Pattern COLOR_OF_THE_WORDS = Pattern.compile("<col=[^>]*>(?!\\w:?</col>)");
	private static final int NO_SHADOW = -1;
	private static final int OPAQUE = 256;

	@Inject
	OverlayManager overlayManager;

	@Inject
	Client client;

	@Inject
	ItemManager itemManager;

	@Inject
	TargetFinder targetFinder;

	@Inject
	MenuMarks menuMarks;

	@Inject
	WayMarks wayMarks;

	public void start()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		overlayManager.add(this);
	}

	public void stop()
	{
		overlayManager.remove(this);
	}

	/** Leaves out a part that closed since the tick, and one that shows another item by now. */
	@Override
	public Dimension render(Graphics2D graphics)
	{
		wayMarks.drawOnTheMinimap(graphics);
		targetFinder.getParts().stream()
			.filter(part -> !part.getWidget().isHidden() && part.getWidget().getItemId() == part.getItem())
			.forEach(part -> mark(graphics, part));
		return null;
	}

	private void mark(Graphics2D graphics, Part part)
	{
		Rectangle inView = inView(part.getWidget());
		if (inView.isEmpty())
		{
			return;
		}
		if (part.getItem() > 0)
		{
			outline(graphics, part, inView);
		}
		else if (part.isLine())
		{
			color(part.getWidget(), inView);
		}
		else
		{
			box(graphics, part, inView);
		}
	}

	private void outline(Graphics2D graphics, Part part, Rectangle inView)
	{
		Rectangle bounds = part.getWidget().getBounds();
		Graphics2D inside = (Graphics2D) graphics.create();
		inside.clip(inView);
		if (menuMarks.isLeftClick(part))
		{
			inside.drawImage(ImageUtil.fillImage(itemManager.getImage(part.getItem(), part.getWidget().getItemQuantity(), false), SceneMarks.FILL),
				bounds.x, bounds.y, null);
		}
		inside.drawImage(itemManager.getItemOutline(part.getItem(), part.getWidget().getItemQuantity(), SceneMarks.OUTLINE),
			bounds.x, bounds.y, null);
		if (part.getCount() != null)
		{
			inside.setFont(FontManager.getRunescapeSmallFont());
			int width = inside.getFontMetrics().stringWidth(part.getCount());
			ItemPictures.drawShadowed(inside, part.getCount(), bounds.x + bounds.width - width - 1, bounds.y + bounds.height - 1,
				SceneMarks.OUTLINE);
		}
		inside.dispose();
	}

	/** Draws the same text over it as the game does, and so leaves the game's own as it is. */
	private void color(Widget line, Rectangle inView)
	{
		Rectangle bounds = line.getBounds();
		Rasterizer game = client.getRasterizer();
		game.setDrawRegion(inView.x, inView.y, inView.x + inView.width, inView.y + inView.height);
		line.getFont().drawWidgetText(COLOR_OF_THE_WORDS.matcher(line.getText()).replaceAll(""),
			bounds.x, bounds.y, bounds.width, bounds.height,
			SceneMarks.OUTLINE.getRGB() & 0xFFFFFF, line.getTextShadowed() ? 0 : NO_SHADOW, OPAQUE,
			line.getXTextAlignment(), line.getYTextAlignment(), line.getLineHeight(), false);
		game.setDrawRegion(0, 0, game.getWidth(), game.getHeight());
	}

	private void box(Graphics2D graphics, Part part, Rectangle inView)
	{
		if (menuMarks.isLeftClick(part))
		{
			graphics.setColor(SceneMarks.FILL);
			graphics.fill(inView);
		}
		graphics.setColor(SceneMarks.OUTLINE);
		graphics.setStroke(LINE);
		inView.grow(-HALF_THE_LINE, -HALF_THE_LINE);
		graphics.draw(inView);
	}

	/** What is left of it by the lists it scrolls in. */
	private static Rectangle inView(Widget widget)
	{
		Rectangle inView = widget.getBounds();
		for (Widget around = widget.getParent(); around != null; around = around.getParent())
		{
			inView = inView.intersection(around.getBounds());
		}
		return inView;
	}
}
