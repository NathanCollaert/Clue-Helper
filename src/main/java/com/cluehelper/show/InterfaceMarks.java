package com.cluehelper.show;

import com.cluehelper.show.PartFinder.Part;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;
import java.awt.image.BufferedImage;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.*;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.*;
import net.runelite.client.util.ImageUtil;

/**
 * Marks what is to be clicked in the game's interfaces: an item by its outline, a line in a list by its text in the
 * colour of the marks, a tab of the side panel by the shape of its stone, anything else by a box with rounded corners
 * just inside it. All but a line are filled where a left click does it.
 */
@Singleton
public class InterfaceMarks extends Overlay
{
	private static final int LINE_WIDTH = 2;
	static final Stroke LINE = new BasicStroke(LINE_WIDTH);
	private static final int CORNER = 8;
	/** An emote's picture reaches this far past where it is clicked. With as much off the left it is in the middle. */
	private static final int OFF_THE_LEFT = 6;
	/** Not that of the key in front: "&lt;col=735a28&gt;4&lt;/col&gt;: Feldip Hills". */
	private static final Pattern COLOR_OF_THE_WORDS = Pattern.compile("<col=[^>]*>(?!\\w:?</col>)");
	private static final int NO_SHADOW = -1;
	private static final int OPAQUE = 256;
	/** The game's own list of the picture that each stone of the side panel gets while its tab is open. */
	private static final int PICTURES_OF_THE_STONES = 1133;

	@Inject
	OverlayManager overlayManager;

	@Inject
	Client client;

	@Inject
	ItemManager itemManager;

	@Inject
	SpriteManager spriteManager;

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
			stoneOf(part.getWidget()).ifPresentOrElse(stone -> stone(graphics, stone, inView), () -> box(graphics, part, inView));
		}
	}

	private void outline(Graphics2D graphics, Part part, Rectangle inView)
	{
		Widget item = part.getWidget();
		Rectangle bounds = item.getBounds();
		Graphics2D inside = (Graphics2D) graphics.create();
		inside.clip(inView);
		boolean isLeftClick = menuMarks.isLeftClick(part);
		if (isLeftClick)
		{
			inside.drawImage(ImageUtil.fillImage(itemManager.getImage(part.getItem(), item.getItemQuantity(), false), SceneMarks.FILL),
				bounds.x, bounds.y, null);
		}
		inside.drawImage(itemManager.getItemOutline(part.getItem(), item.getItemQuantity(), isLeftClick ? SceneMarks.OUTLINE : SceneMarks.RIGHT_CLICK),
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

	/**
	 * Draws the same text over it as the game does, and so leaves the game's own as it is. An answer in the chat box gets
	 * its key in front, left of where its words stand.
	 */
	private void color(Widget line, Rectangle inView)
	{
		Rectangle bounds = line.getBounds();
		boolean isAnswer = line.getId() == InterfaceID.Chatmenu.OPTIONS;
		String key = isAnswer ? "[" + line.getIndex() + "] " : "";
		int keyWidth = line.getFont().getTextWidth(key);
		Rasterizer game = client.getRasterizer();
		game.setDrawRegion(inView.x, inView.y, inView.x + inView.width, inView.y + inView.height);
		line.getFont().drawWidgetText(key + COLOR_OF_THE_WORDS.matcher(line.getText()).replaceAll(""),
			bounds.x - keyWidth, bounds.y, bounds.width + keyWidth, bounds.height,
			(isAnswer ? SceneMarks.ANSWER : SceneMarks.OUTLINE).getRGB() & 0xFFFFFF, line.getTextShadowed() ? 0 : NO_SHADOW, OPAQUE,
			line.getXTextAlignment(), line.getYTextAlignment(), line.getLineHeight(), false);
		game.setDrawRegion(0, 0, game.getWidth(), game.getHeight());
	}

	private void box(Graphics2D graphics, Part part, Rectangle inView)
	{
		boolean isLeftClick = menuMarks.isLeftClick(part);
		if (isLeftClick)
		{
			graphics.setColor(SceneMarks.FILL);
			graphics.fillRoundRect(inView.x, inView.y, inView.width, inView.height, CORNER, CORNER);
		}
		graphics.setColor(isLeftClick ? SceneMarks.OUTLINE : SceneMarks.RIGHT_CLICK);
		graphics.setStroke(LINE);
		inView.grow(-LINE_WIDTH / 2, -LINE_WIDTH / 2);
		graphics.drawRoundRect(inView.x, inView.y, inView.width, inView.height, CORNER, CORNER);
	}

	/** Empty for what is no tab, and while the game has not loaded the picture. */
	private Optional<BufferedImage> stoneOf(Widget widget)
	{
		int picture = client.getEnum(PICTURES_OF_THE_STONES).getIntValue(widget.getId());
		return picture < 0 ? Optional.empty() : Optional.ofNullable(spriteManager.getSprite(picture, 0));
	}

	/** Its line is what a smaller stone cut out of it leaves. */
	private static void stone(Graphics2D graphics, BufferedImage stone, Rectangle inView)
	{
		BufferedImage line = ImageUtil.fillImage(stone, SceneMarks.OUTLINE);
		Graphics2D inside = line.createGraphics();
		inside.setComposite(AlphaComposite.DstOut);
		inside.drawImage(stone, LINE_WIDTH, LINE_WIDTH, stone.getWidth() - 2 * LINE_WIDTH, stone.getHeight() - 2 * LINE_WIDTH, null);
		inside.dispose();
		graphics.drawImage(ImageUtil.fillImage(stone, SceneMarks.FILL), inView.x, inView.y, null);
		graphics.drawImage(line, inView.x, inView.y, null);
	}

	/** What is left of it by the lists it scrolls in. */
	private static Rectangle inView(Widget widget)
	{
		Rectangle inView = widget.getBounds();
		if (widget.getParentId() == InterfaceID.Emote.CONTENTS)
		{
			inView.x += OFF_THE_LEFT;
			inView.width -= OFF_THE_LEFT;
		}
		for (Widget around = widget.getParent(); around != null; around = around.getParent())
		{
			inView = inView.intersection(around.getBounds());
		}
		return inView;
	}
}
