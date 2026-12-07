package com.cluehelper.perf;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Stands in for one of the plugin's overlays in the overlay manager and times each render. It takes the overlay's
 * place, layer, priority, draw hooks and menu entries, and its name, so a moved overlay keeps its saved spot; where the
 * overlay sits and how big it is stay the overlay's own.
 */
final class TimedOverlay extends Overlay
{
	private final Overlay overlay;
	private final PluginMeter.Entry entry;
	private final PluginMeter meter;

	TimedOverlay(Overlay overlay, PluginMeter.Entry entry, PluginMeter meter)
	{
		super(overlay.getPlugin());
		this.overlay = overlay;
		this.entry = entry;
		this.meter = meter;
		setPosition(overlay.getPosition());
		setLayer(overlay.getLayer());
		setPriority(overlay.getPriority());
		setMovable(overlay.isMovable());
		setSnappable(overlay.isSnappable());
		setResizable(overlay.isResizable());
		setResettable(overlay.isResettable());
		setMinimumSize(overlay.getMinimumSize());
		setDragTargetable(overlay.isDragTargetable());
		getDrawHooks().addAll(overlay.getDrawHooks());
		getMenuEntries().addAll(overlay.getMenuEntries());
	}

	Overlay getOverlay()
	{
		return overlay;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		return meter.time(entry, () -> overlay.render(graphics));
	}

	@Override
	public String getName()
	{
		return overlay.getName();
	}

	@Override
	public Point getPreferredLocation()
	{
		return overlay.getPreferredLocation();
	}

	@Override
	public void setPreferredLocation(Point location)
	{
		overlay.setPreferredLocation(location);
	}

	@Override
	public Dimension getPreferredSize()
	{
		return overlay.getPreferredSize();
	}

	@Override
	public void setPreferredSize(Dimension size)
	{
		overlay.setPreferredSize(size);
	}

	@Override
	public OverlayPosition getPreferredPosition()
	{
		return overlay.getPreferredPosition();
	}

	@Override
	public void setPreferredPosition(OverlayPosition position)
	{
		overlay.setPreferredPosition(position);
	}

	@Override
	public void setBounds(Rectangle bounds)
	{
		super.setBounds(bounds);
		overlay.setBounds(bounds);
	}

	@Override
	public void onMouseOver()
	{
		overlay.onMouseOver();
	}
}
