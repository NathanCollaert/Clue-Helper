package com.cluehelper;

import com.cluehelper.BoxMockCase.Item;
import com.cluehelper.BoxMockCase.ItemState;
import com.cluehelper.BoxMockCase.Reason;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.Value;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.ComponentConstants;
import net.runelite.client.ui.overlay.components.ImageComponent;
import net.runelite.client.ui.overlay.components.LayoutableRenderableEntity;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TextComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/**
 * Draws one example box in the game, so the box's layout can be judged there: the box the plugin had
 * before, with items as pictures in place of a text line each. It reads nothing from the game.
 */
class BoxMockOverlay extends OverlayPanel
{
	private static final String TITLE = "Clue Helper";
	private static final Color MUTED = new Color(190, 190, 190);
	private static final Color KEY = new Color(64, 208, 255);
	private static final Color DANGER = new Color(255, 60, 60);
	private static final Color NOTE = new Color(255, 170, 60);
	private static final Color UPCOMING = new Color(135, 135, 135);
	private static final Color TAKEN = new Color(95, 211, 95);
	private static final int INNER_WIDTH = ComponentConstants.STANDARD_WIDTH - 2 * ComponentConstants.STANDARD_BORDER;
	private static final int PICTURE_WIDTH = 36;
	private static final int PICTURE_HEIGHT = 32;
	private static final int PICTURES_IN_A_ROW = INNER_WIDTH / PICTURE_WIDTH;
	private static final float TAKEN_PICTURE_OPACITY = 0.4f;
	private static final int OR_MARGIN = 4;
	private static final int GAP_ABOVE_PICTURES = 4;
	private static final String OR = "or";
	private static final String LIST_MARK = "[-] ";

	@Inject
	private ItemManager itemManager;

	private volatile BoxMockCase boxCase = BoxMockCase.ALL[0];

	@Inject
	private BoxMockOverlay()
	{
		setPosition(OverlayPosition.TOP_LEFT);
	}

	void show(BoxMockCase boxCase)
	{
		this.boxCase = boxCase;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		BoxMockCase drawn = boxCase;
		if (drawn == BoxMockCase.NO_BOX)
		{
			return null;
		}
		if (drawn.isUnderClueScrollLines())
		{
			addClueScrollLines();
			addGap();
		}
		add(TitleComponent.builder().text(TITLE).build());
		addLineAndItems(drawn);
		addDangerAndNotes(drawn);
		addLineAfter(drawn);
		return super.render(graphics);
	}

	private void addClueScrollLines()
	{
		add(TitleComponent.builder().text("Cryptic Clue").build());
		addText("NPC:", Color.WHITE);
		addText("Hans", MUTED);
		addText("Solution:", Color.WHITE);
		addText("Hans can be found at Lumbridge Castle.", MUTED);
	}

	private void addLineAndItems(BoxMockCase boxCase)
	{
		if (boxCase.getHeadline() != null)
		{
			addText(boxCase.getHeadline(), KEY);
		}
		if (boxCase.getLine() != null)
		{
			add(new MarkedLine(wordsOf(boxCase.getLine(), Color.WHITE)));
		}
		if (!boxCase.getItems().isEmpty() || !boxCase.getMissingNeeds().isEmpty())
		{
			add(new ImageComponent(new BufferedImage(1, GAP_ABOVE_PICTURES, BufferedImage.TYPE_INT_ARGB)));
		}
		if (!boxCase.getItems().isEmpty())
		{
			add(itemGrid(boxCase.getItems()));
		}
		boxCase.getMissingNeeds().forEach(waysToMeetIt -> add(needRow(waysToMeetIt)));
		for (Reason reason : boxCase.getReasons())
		{
			addGap();
			addText(reason.getGroup(), Color.WHITE);
			reason.getLines().forEach(line -> add(new MarkedLine(wordsOf(LIST_MARK + line, NOTE))));
		}
	}

	private void addDangerAndNotes(BoxMockCase boxCase)
	{
		boolean hasTextAbove = boxCase.getLine() != null;
		if (hasTextAbove && (boxCase.getDanger() != null || !boxCase.getNotes().isEmpty()))
		{
			addGap();
		}
		if (boxCase.getDanger() != null)
		{
			addText(boxCase.getDanger(), DANGER);
		}
		boxCase.getNotes().forEach(note -> addText(note, NOTE));
	}

	private void addLineAfter(BoxMockCase boxCase)
	{
		if (boxCase.getAfter() != null)
		{
			addGap();
			add(LineComponent.builder()
				.left("Then: " + boxCase.getAfter())
				.leftFont(FontManager.getRunescapeSmallFont())
				.leftColor(UPCOMING)
				.build());
		}
	}

	// One picture for the whole grid: a panel inside the box takes the box's width, not a row's, when it wraps.
	private ImageComponent itemGrid(List<Item> items)
	{
		int rows = (items.size() + PICTURES_IN_A_ROW - 1) / PICTURES_IN_A_ROW;
		BufferedImage grid = new BufferedImage(
			PICTURES_IN_A_ROW * PICTURE_WIDTH, rows * PICTURE_HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = grid.createGraphics();
		for (int i = 0; i < items.size(); i++)
		{
			int x = i % PICTURES_IN_A_ROW * PICTURE_WIDTH;
			int y = i / PICTURES_IN_A_ROW * PICTURE_HEIGHT;
			graphics.drawImage(pictureWithCount(items.get(i)), x, y, null);
		}
		graphics.dispose();
		return new ImageComponent(grid);
	}

	private ImageComponent needRow(List<Item> waysToMeetIt)
	{
		BufferedImage row = new BufferedImage(INNER_WIDTH, PICTURE_HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = row.createGraphics();
		graphics.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics metrics = graphics.getFontMetrics();
		int orWidth = metrics.stringWidth(OR) + 2 * OR_MARGIN;
		int x = 0;
		for (Item way : waysToMeetIt)
		{
			if (x > 0)
			{
				drawShadowed(graphics, OR, x + OR_MARGIN, (PICTURE_HEIGHT + metrics.getAscent()) / 2, UPCOMING);
				x += orWidth;
			}
			graphics.drawImage(pictureWithCount(way), x, 0, null);
			x += PICTURE_WIDTH;
		}
		graphics.dispose();
		return new ImageComponent(row);
	}

	private BufferedImage pictureWithCount(Item item)
	{
		BufferedImage picture = new BufferedImage(PICTURE_WIDTH, PICTURE_HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = picture.createGraphics();
		boolean taken = item.getState() == ItemState.TAKEN;
		if (taken)
		{
			graphics.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, TAKEN_PICTURE_OPACITY));
		}
		graphics.drawImage(itemManager.getImage(item.getId()), 0, 0, null);
		graphics.setComposite(AlphaComposite.SrcOver);
		if (item.getCount() != null)
		{
			graphics.setFont(FontManager.getRunescapeSmallFont());
			int baseline = graphics.getFontMetrics().getAscent();
			drawShadowed(graphics, item.getCount(), 0, baseline, taken ? TAKEN : Color.YELLOW);
		}
		graphics.dispose();
		return picture;
	}

	private static void drawShadowed(Graphics2D graphics, String text, int x, int baseline, Color color)
	{
		graphics.setColor(Color.BLACK);
		graphics.drawString(text, x + 1, baseline + 1);
		graphics.setColor(color);
		graphics.drawString(text, x, baseline);
	}

	/**
	 * Splits a line into words, each a run of pieces in one colour: what to click in square brackets,
	 * a key in curly brackets, anything else in the unmarked colour. A piece that follows another without a space
	 * (the colon after a name) stays in the same word, so a line never breaks between them.
	 */
	private static List<List<Piece>> wordsOf(String marked, Color unmarked)
	{
		List<List<Piece>> words = new ArrayList<>();
		List<Piece> word = new ArrayList<>();
		StringBuilder text = new StringBuilder();
		Color color = unmarked;
		for (char c : (marked + " ").toCharArray())
		{
			boolean endsPiece = " []{}".indexOf(c) >= 0;
			if (!endsPiece)
			{
				text.append(c);
				continue;
			}
			if (text.length() > 0)
			{
				word.add(new Piece(text.toString(), color));
				text.setLength(0);
			}
			if (c == ' ' && !word.isEmpty())
			{
				words.add(word);
				word = new ArrayList<>();
			}
			else if (c == '[')
			{
				color = MUTED;
			}
			else if (c == '{')
			{
				color = KEY;
			}
			else if (c != ' ')
			{
				color = unmarked;
			}
		}
		return words;
	}

	private void addGap()
	{
		addText("", Color.WHITE);
	}

	private void addText(String text, Color color)
	{
		add(LineComponent.builder().left(text).leftColor(color).build());
	}

	private void add(LayoutableRenderableEntity part)
	{
		panelComponent.getChildren().add(part);
	}

	@Value
	private static class Piece
	{
		String text;
		Color color;
	}

	/**
	 * A wrapped line whose words differ in colour. RuneLite's own line measures a word with its
	 * colour tags, so it wraps a tagged word too early.
	 */
	@RequiredArgsConstructor
	private static final class MarkedLine implements LayoutableRenderableEntity
	{
		private final List<List<Piece>> words;
		@Getter
		private final Rectangle bounds = new Rectangle();
		@Setter
		private Point preferredLocation = new Point();
		@Setter
		private Dimension preferredSize = new Dimension();

		@Override
		public Dimension render(Graphics2D graphics)
		{
			graphics.setFont(FontManager.getRunescapeFont());
			FontMetrics metrics = graphics.getFontMetrics();
			int spaceWidth = metrics.stringWidth(" ");
			int x = 0;
			int baseline = metrics.getHeight();
			for (List<Piece> word : words)
			{
				int wordWidth = word.stream().mapToInt(piece -> metrics.stringWidth(piece.getText())).sum();
				if (x > 0 && x + wordWidth > preferredSize.width)
				{
					x = 0;
					baseline += metrics.getHeight();
				}
				for (Piece piece : word)
				{
					TextComponent text = new TextComponent();
					text.setText(piece.getText());
					text.setColor(piece.getColor());
					text.setPosition(new Point(preferredLocation.x + x, preferredLocation.y + baseline));
					text.render(graphics);
					x += metrics.stringWidth(piece.getText());
				}
				x += spaceWidth;
			}
			Dimension size = new Dimension(preferredSize.width, baseline);
			bounds.setLocation(preferredLocation);
			bounds.setSize(size);
			return size;
		}
	}
}
