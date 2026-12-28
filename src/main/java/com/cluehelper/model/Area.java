package com.cluehelper.model;

import java.util.List;
import java.util.stream.*;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

@Value
public class Area
{
	List<Rectangle> rectangles;

	public static Area of(WorldPoint tile)
	{
		return new Area(List.of(new Rectangle(tile.getX(), tile.getY(), tile.getX(), tile.getY(), tile.getPlane())));
	}

	public boolean contains(WorldPoint tile)
	{
		return rectangles.stream().anyMatch(rectangle -> rectangle.contains(tile));
	}

	/** One of its tiles, for what is the same over a whole landing. */
	public WorldPoint aTile()
	{
		return rectangles.get(0).tiles().findFirst().orElseThrow();
	}

	public List<WorldPoint> edgeTiles()
	{
		return rectangles.stream()
			.flatMap(Rectangle::tiles)
			.filter(this::hasNeighbourOutside)
			.distinct()
			.collect(Collectors.toList());
	}

	/** How many tiles it has. One that is in two of the rectangles counts twice. */
	public int size()
	{
		return rectangles.stream().mapToInt(rectangle -> (int) rectangle.tiles().count()).sum();
	}

	private boolean hasNeighbourOutside(WorldPoint tile)
	{
		return Stream.of(tile.dx(-1), tile.dx(1), tile.dy(-1), tile.dy(1)).anyMatch(neighbour -> !contains(neighbour));
	}

	@Value
	public static class Rectangle
	{
		int west;
		int south;
		int east;
		int north;
		int plane;

		private boolean contains(WorldPoint tile)
		{
			return tile.getPlane() == plane
				&& west <= tile.getX() && tile.getX() <= east
				&& south <= tile.getY() && tile.getY() <= north;
		}

		public Stream<WorldPoint> tiles()
		{
			return IntStream.rangeClosed(west, east).boxed()
				.flatMap(x -> IntStream.rangeClosed(south, north).mapToObj(y -> new WorldPoint(x, y, plane)));
		}
	}
}
