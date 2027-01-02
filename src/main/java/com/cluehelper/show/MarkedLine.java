package com.cluehelper.show;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.*;
import lombok.*;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.components.LayoutableRenderableEntity;

/**
 * A wrapped line whose words differ in colour: a name in square brackets, an item's with a * and an NPC's with an @
 * at its start, a key in curly ones, a level in angled ones. RuneLite's own line measures a word with its colour
 * tags, so it wraps a tagged word too early.
 */
class MarkedLine implements LayoutableRenderableEntity
{
	private static final String BETWEEN_WORDS = " (?![^{]*})";
	private static final Color NAME = new Color(190, 190, 190);
	private static final Color ITEM = new Color(255, 144, 64);
	private static final Color LEVEL = new Color(215, 125, 35);

	final List<List<Piece>> words = new ArrayList<>();
	@Getter
	final Rectangle bounds = new Rectangle();
	@Setter
	Point preferredLocation = new Point();
	@Setter
	Dimension preferredSize = new Dimension();

	/** No line breaks within a key, nor before a piece that follows another without a space, as the colon after a name. */
	MarkedLine(String marked, Color unmarked)
	{
		Map<String, Color> colorAfter = Map.of("[", NAME, "*", ITEM, "@", Color.YELLOW, "{", SceneMarks.OUTLINE, "<", LEVEL, "]", unmarked, "}", unmarked, ">", unmarked);
		Color color = unmarked;
		for (String word : marked.split(BETWEEN_WORDS))
		{
			List<Piece> pieces = new ArrayList<>();
			for (String piece : word.split("(?<=[\\[\\]{}<>*@])|(?=[\\[\\]{}<>*@])"))
			{
				if (colorAfter.containsKey(piece))
				{
					color = colorAfter.get(piece);
				}
				else
				{
					pieces.add(new Piece(piece, color));
				}
			}
			words.add(pieces);
		}
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		graphics.setFont(FontManager.getRunescapeFont());
		FontMetrics metrics = graphics.getFontMetrics();
		int x = 0;
		int baseline = metrics.getHeight();
		for (List<Piece> word : words)
		{
			int width = word.stream().mapToInt(piece -> metrics.stringWidth(piece.getText())).sum();
			if (x > 0 && x + width > preferredSize.width)
			{
				x = 0;
				baseline += metrics.getHeight();
			}
			for (Piece piece : word)
			{
				ItemPictures.drawShadowed(graphics, piece.getText(), preferredLocation.x + x, preferredLocation.y + baseline, piece.getColor());
				x += metrics.stringWidth(piece.getText());
			}
			x += metrics.stringWidth(" ");
		}
		bounds.setBounds(preferredLocation.x, preferredLocation.y, preferredSize.width, baseline);
		return bounds.getSize();
	}

	@Value
	private static class Piece
	{
		String text;
		Color color;
	}
}
