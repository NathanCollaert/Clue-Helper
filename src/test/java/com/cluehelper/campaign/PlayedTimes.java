package com.cluehelper.campaign;

import com.cluehelper.campaign.Measured.Kind;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.*;
import java.util.*;
import java.util.stream.*;
import lombok.*;

/** The times that were played, beside the ones a route counts with now. */
final class PlayedTimes
{
	private static final int HALF_TICKS_A_TICK = 2;
	/** Each has another price at every route. */
	private static final Set<Kind> WITHOUT_A_ROW = EnumSet.of(Kind.WALK, Kind.WHOLE_ROUTE, Kind.ACT_OF_A_MOVE);
	private static final String COUNTED_BY_THE_PLUGIN = "The plugin's own count, timed by nobody";

	/** What one row of the page is about. */
	@Value
	static class Price
	{
		String name;
		int halfTicks;
		String from;
	}

	/** What the measures of several plays say of one price. In half ticks. */
	@Value
	static class Row
	{
		Price price;
		/** From the lowest to the highest. */
		List<Integer> played;
		/** What waits for the player's own next click is as fast as its fastest. Of all else the middle counts. */
		boolean theLowestCounted;

		int middle()
		{
			return played.get((played.size() - 1) / 2);
		}

		int getCounts()
		{
			return theLowestCounted ? played.get(0) : middle();
		}

		int difference()
		{
			return getCounts() - price.getHalfTicks();
		}

		boolean differs()
		{
			return Math.abs(difference()) >= HALF_TICKS_A_TICK;
		}

		/** One play alone never corrects a price. */
		boolean isACorrection()
		{
			return differs() && played.size() > 1;
		}
	}

	/** A price of the data. */
	@Value
	private static class Priced
	{
		Transport row;
		Source source;
	}

	/** The form of the baked file. */
	@Value
	private static class Sources
	{
		String table;
		Source source;
		List<Integer> rows;
	}

	@Value
	private static class Source
	{
		String opening;
		String move;
	}

	/** Several where a home teleport has more than one animation, or a web another blade. */
	private final Map<String, List<Priced>> pricedByPlace = new HashMap<>();

	PlayedTimes(BakedFile bakedFile)
	{
		Map<String, List<Transport>> tables = Stream.of("transports", "crossings").collect(Collectors.toMap(name -> name, name -> bakedFile.load(name, Transport.class)));
		for (Sources sources : bakedFile.load("price-sources", Sources.class))
		{
			sources.getRows().stream().map(tables.get(sources.getTable())::get)
				.forEach(row -> pricedByPlace.computeIfAbsent(placeOf(row), none -> new ArrayList<>()).add(new Priced(row, sources.getSource())));
		}
	}

	/** Those that differ first, by how much, and then by name. */
	List<Row> rowsOf(List<Measured> pieces)
	{
		return pieces.stream()
			.filter(piece -> piece.correctsAPrice() && !WITHOUT_A_ROW.contains(piece.getKind()))
			.collect(Collectors.groupingBy(this::priceOf))
			.entrySet().stream()
			.map(ofAPrice -> rowOf(ofAPrice.getKey(), ofAPrice.getValue()))
			.sorted(Comparator.comparing(Row::differs).thenComparing(row -> row.differs() ? Math.abs(row.difference()) : 0).reversed().thenComparing(row -> row.getPrice().getName()))
			.collect(Collectors.toList());
	}

	private static Row rowOf(Price price, List<Measured> pieces)
	{
		Kind kind = pieces.get(0).getKind();
		return new Row(price, pieces.stream().map(Measured::getHalfTicks).sorted().collect(Collectors.toList()), kind == Kind.OPENING || kind == Kind.BANK_STOP);
	}

	/** As the data has it now, or as the route counted it then where no row of the data does. */
	private Price priceOf(Measured piece)
	{
		String name = nameOf(piece);
		List<Price> ofItsPlace = Stream.of(piece.getFrom(), null)
			.flatMap(from -> pricedByPlace.getOrDefault(placeOf(piece.getWhat(), from, piece.getTo()), List.of()).stream())
			.map(priced -> new Price(name, priceOf(piece.getKind(), priced), sourceOf(piece.getKind(), priced)))
			.collect(Collectors.toList());
		return ofItsPlace.stream().filter(price -> price.getHalfTicks() == piece.getPricedAt()).findFirst()
			.or(() -> ofItsPlace.stream().findFirst())
			.orElse(new Price(name, piece.getPricedAt(), COUNTED_BY_THE_PLUGIN));
	}

	private static String nameOf(Measured piece)
	{
		switch (piece.getKind())
		{
			case OPENING:
				return piece.getWhat().split(": ")[0] + ", opened";
			case CROSSING:
				return piece.getWhat() + ", " + piece.getFrom() + " to " + piece.getTo();
			case MOVE:
				return piece.getWhat();
			case WHOLE_MOVE:
				return piece.getWhat() + ", with its opening";
			default:
				return CampaignPanel.inWords(piece.getKind());
		}
	}

	private static String placeOf(Transport row)
	{
		return placeOf(row.getName() + (row.getDestination() == null ? "" : ": " + row.getDestination()),
			row.getStart() == null ? null : MoveTimer.inWords(row.getStart().aTile()), MoveTimer.inWords(row.getLanding().aTile()));
	}

	private static String placeOf(String what, String from, String to)
	{
		return what + "|" + from + "|" + to;
	}

	private static int priceOf(Kind kind, Priced priced)
	{
		int opening = priced.getRow().getTicksBefore();
		int move = priced.getRow().getTicks();
		return HALF_TICKS_A_TICK * (kind == Kind.OPENING ? opening : kind == Kind.WHOLE_MOVE ? opening + move : move);
	}

	private static String sourceOf(Kind kind, Priced priced)
	{
		Source source = priced.getSource();
		return kind == Kind.OPENING ? source.getOpening()
			: kind == Kind.WHOLE_MOVE && source.getOpening() != null ? source.getOpening() + "; " + source.getMove() : source.getMove();
	}
}
