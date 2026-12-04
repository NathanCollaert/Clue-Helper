package com.cluehelper.guide;

import java.awt.Rectangle;
import java.util.*;
import net.runelite.api.Client;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;

/** Questions about a widget and the widgets under it. */
public final class Widgets
{
	private Widgets()
	{
	}

	static Widget[] orNone(Widget[] children)
	{
		return children == null ? new Widget[0] : children;
	}

	/** The widget and everything under it, depth first. */
	public static List<Widget> descendants(Widget widget)
	{
		List<Widget> out = new ArrayList<>();
		if (widget == null)
		{
			return out;
		}
		out.add(widget);
		for (Widget[] children : new Widget[][]{widget.getStaticChildren(), widget.getDynamicChildren(), widget.getNestedChildren()})
		{
			if (children == null)
			{
				continue;
			}
			for (Widget child : children)
			{
				out.addAll(descendants(child));
			}
		}
		return out;
	}

	/** The widget under {@code parent} by its name, ignoring tags and case; null for none. */
	public static Widget named(Widget parent, String name)
	{
		return descendants(parent).stream()
			.filter(widget -> widget.getName() != null && Text.removeTags(widget.getName()).equalsIgnoreCase(name))
			.findFirst().orElse(null);
	}

	/** The widget by id is loaded and not hidden. */
	public static boolean shown(Client client, int widgetId)
	{
		Widget widget = client.getWidget(widgetId);
		return widget != null && !widget.isHidden();
	}

	/** Not hidden, and with a width on screen. */
	public static boolean visible(Widget widget)
	{
		return widget != null && !widget.isHidden() && widget.getBounds() != null && widget.getBounds().width > 0;
	}

	static boolean hasText(Widget widget)
	{
		return widget.getText() != null && !Text.removeTags(widget.getText()).isBlank();
	}

	/** A nexus row is a container whose text sits in its children: the text is recoloured, so no box is drawn. */
	static boolean hasTextInside(Widget widget)
	{
		return descendants(widget).stream().anyMatch(Widgets::hasText);
	}

	/** Whether a widget's, object's or NPC's actions list the option, ignoring case; never when they are null. */
	public static boolean hasAction(String[] actions, String option)
	{
		return actions != null && Arrays.stream(actions).anyMatch(option::equalsIgnoreCase);
	}

	/**
	 * Rows scrolled out of view keep {@code hidden = false} and their bounds, and the list's layer is as tall as all its
	 * rows, so only clipping to every ancestor leaves the visible part.
	 */
	public static Rectangle clipped(Widget widget)
	{
		return widget.getBounds().intersection(insideParents(widget));
	}

	private static Rectangle insideParents(Widget widget)
	{
		Rectangle area = new Rectangle(Integer.MIN_VALUE / 2, Integer.MIN_VALUE / 2, Integer.MAX_VALUE, Integer.MAX_VALUE);
		for (Widget parent = widget.getParent(); parent != null && !area.isEmpty(); parent = parent.getParent())
		{
			Rectangle outer = parent.getBounds();
			if (outer != null && outer.width > 0)
			{
				area = area.intersection(outer);
			}
		}
		return area;
	}
}
