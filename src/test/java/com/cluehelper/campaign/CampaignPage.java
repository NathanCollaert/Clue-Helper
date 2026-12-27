package com.cluehelper.campaign;

import com.cluehelper.campaign.Asks.*;
import com.cluehelper.campaign.Campaign.*;
import com.cluehelper.data.BakedFile;
import com.cluehelper.guide.RecordedLines;
import com.cluehelper.model.*;
import java.io.*;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import net.runelite.http.api.RuneLiteAPI;

/** Puts what the campaign played, measured and was answered on a page, from its files alone: gradlew campaignPage. */
public class CampaignPage
{
	private static final Path PAGE = Path.of("build", "pages", "campaign.html");
	private static final String NONE = grey("–");
	private static final String STYLE = String.join("\n",
		"body{margin:0;padding:32px 48px;background:#1e1e1e;color:#fff;font:14px/20px system-ui,'Segoe UI',sans-serif}",
		"h1{margin:4px 0;font-size:24px;line-height:32px;font-weight:600}h2{font-size:18px;line-height:24px;margin:32px 0 0}p{margin:4px 0}",
		"input,select{background:#2e2e2e;border:1px solid #3c3c3c;border-radius:4px;color:#fff;padding:6px 10px;font:inherit;margin:12px 16px 0 0}",
		"input{width:280px}table{border-collapse:collapse;width:100%;margin-top:12px}",
		"th{text-align:left;font-size:12px;letter-spacing:.08em;color:#a5a5a5;padding:8px 12px;border-bottom:1px solid #3c3c3c;text-transform:uppercase}",
		"td{padding:10px 12px;border-bottom:1px solid #2e2e2e;vertical-align:top}",
		".id{white-space:nowrap}.grey{color:#a5a5a5}.failed{color:#ff6b6b}.passed{color:#6fcf7f}.off{color:#dc8a00}",
		"summary{cursor:pointer}.three{display:grid;grid-template-columns:1fr 1fr 1fr;gap:24px;margin-top:8px}",
		"h3{font-size:12px;letter-spacing:.08em;color:#a5a5a5;margin:0;text-transform:uppercase}");
	private static final String SCRIPT = String.join("\n",
		"document.querySelectorAll('section.searched').forEach(section => {",
		"  const search = section.querySelector('input'), filter = section.querySelector('select');",
		"  const showWanted = () => section.querySelectorAll('tbody tr').forEach(row => row.hidden =",
		"    !row.textContent.toLowerCase().includes(search.value.toLowerCase()) || filter.value && row.dataset.stands !== filter.value);",
		"  search.addEventListener('input', showWanted);",
		"  filter.addEventListener('change', showWanted);",
		"});");

	private final Campaign campaign;
	private final Asks asks;
	private final PlayedTimes playedTimes;
	/** Those of a play beside a recording. */
	private final Map<String, List<Measured>> piecesByRecording = new LinkedHashMap<>();
	/** Those of files in the campaign's own folder, which no step stands for. */
	private final List<Measured> piecesOfNoStep;

	private CampaignPage(BakedFile bakedFile, CampaignFile saved)
	{
		Map<String, Step> steps = bakedFile.load("steps", Step.class).stream().collect(Collectors.toMap(Step::getKey, Function.identity()));
		campaign = Campaign.read(bakedFile, steps, saved);
		asks = new Asks(bakedFile.load("campaign-asks", Ask.class), saved.getAnswers());
		playedTimes = new PlayedTimes(bakedFile);
		played().flatMap(entry -> entry.getFiles().stream()).forEach(recording ->
			piecesByRecording.put(recording, RecordedLines.movesOf(recording).stream().map(Measured::read).collect(Collectors.toList())));
		piecesOfNoStep = piecesIn(CampaignFile.PATH.getParent());
	}

	public static void main(String[] args) throws IOException
	{
		Files.createDirectories(PAGE.getParent());
		Files.writeString(PAGE, new CampaignPage(new BakedFile(RuneLiteAPI.GSON), CampaignFile.read(CampaignFile.PATH)).html());
		System.out.println(PAGE.toAbsolutePath());
	}

	private static List<Measured> piecesIn(Path folder)
	{
		if (Files.notExists(folder))
		{
			return List.of();
		}
		List<Measured> pieces = new ArrayList<>();
		try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*" + RecordedLines.MOVES_ENDING))
		{
			for (Path file : files)
			{
				Files.readAllLines(file).stream().map(Measured::read).forEach(pieces::add);
			}
		}
		catch (IOException e)
		{
			throw new UncheckedIOException("The measures in " + folder + " cannot be read", e);
		}
		return pieces;
	}

	private String html()
	{
		List<Measured> everyPiece = Stream.concat(piecesByRecording.values().stream().flatMap(List::stream), piecesOfNoStep.stream()).collect(Collectors.toList());
		List<PlayedTimes.Row> times = playedTimes.rowsOf(everyPiece);
		return "<!doctype html><html lang=\"en\"><meta charset=\"utf-8\"><title>The campaign</title><style>" + STYLE + "</style>"
			+ heading()
			+ "<h2>What is played</h2>" + playedByTierAndType()
			+ "<h2>Steps</h2>" + steps()
			+ "<h2>Measured against priced</h2><p class=\"grey\">In ticks. A row that differs by a tick or more stands first. Only a play that says something of a price counts. Of an opening and a bank stop the lowest is set against the price, of all else the middle."
			+ (piecesOfNoStep.isEmpty() ? "" : " From files in the campaign's own folder: " + piecesOfNoStep.size() + ".") + "</p>" + times(times)
			+ "<h2>Proposed corrections</h2><p class=\"grey\">Nothing is changed by itself. One play alone proposes nothing.</p>" + corrections(times)
			+ "<h2>What to look for</h2>" + whatToLookFor()
			+ "<script>" + SCRIPT + "</script></html>";
	}

	private String heading()
	{
		Filter all = new Filter(null, null);
		long asked = asks.all().stream().filter(Ask::isAsked).count();
		long open = asks.all().stream().filter(asks::isOpen).count();
		return "<h1>" + campaign.count(all, isOf(Verdict.PASSED)) + " of " + campaign.count(all, entry -> true) + " steps passed</h1><p class=\"grey\">"
			+ String.join(" · ", campaign.count(all, isOf(Verdict.FAILED)) + " failed", campaign.count(all, CampaignPage::isFlagged) + " flagged",
				campaign.count(all, isOf(Verdict.CANNOT_BE_PLAYED)) + " cannot be played", campaign.count(all, CampaignPage::isLeft) + " left",
				campaign.count(all, Entry::isForReal) + " played for real", asked - open + " of " + asked + " asks answered",
				"made " + LocalDate.now() + " from " + piecesByRecording.size() + " recordings")
			+ "</p>";
	}

	private String playedByTierAndType()
	{
		List<String> columns = Stream.concat(Stream.of("Type"), Stream.of(Tier.values()).map(CampaignPanel::inWords)).collect(Collectors.toList());
		return table(columns, Stream.of(Step.Kind.values())
			.filter(type -> campaign.count(new Filter(null, type), entry -> true) > 0)
			.map(type -> row(Stream.concat(Stream.of(CampaignPanel.inWords(type)),
				Stream.of(Tier.values()).map(tier -> howFarIn(new Filter(tier, type)))))));
	}

	private String howFarIn(Filter filter)
	{
		if (campaign.count(filter, entry -> true) == 0)
		{
			return NONE;
		}
		int left = campaign.count(filter, CampaignPage::isLeft);
		return Stream.of(coloured("passed", campaign.count(filter, isOf(Verdict.PASSED)), "passed"), coloured("failed", campaign.count(filter, isOf(Verdict.FAILED)), "failed"),
				coloured("off", campaign.count(filter, CampaignPage::isFlagged), "flagged"),
				coloured("grey", campaign.count(filter, isOf(Verdict.CANNOT_BE_PLAYED)), "cannot be played"), left == 0 ? "" : left + " left")
			.filter(line -> !line.isEmpty()).collect(Collectors.joining("<br>"));
	}

	private static String coloured(String kind, int count, String what)
	{
		return count == 0 ? "" : in(kind, count + " " + what);
	}

	private String steps()
	{
		return searched("the steps", Stream.of(Verdict.values()).map(CampaignPanel::inWords), table(List.of("Step", "Stands", "Flags and note"), played()
			.sorted(Comparator.comparing((Entry entry) -> entry.getVerdict() != Verdict.FAILED).thenComparing(entry -> !isFlagged(entry)))
			.map(entry -> row(CampaignPanel.inWords(entry.getVerdict()), Stream.of(stepWithItsPlay(entry), stands(entry), flagsAndNote(entry))))));
	}

	private String stepWithItsPlay(Entry entry)
	{
		String key = entry.getKey();
		String about = CampaignPanel.inWords(campaign.tierOf(key)) + ", " + CampaignPanel.inWords(campaign.stepOf(key).getKind()).toLowerCase();
		String step = escaped(campaign.wordsOf(key)) + "<br>" + grey(about + ", " + escaped(key));
		if (entry.getFiles().isEmpty())
		{
			return step;
		}
		String newest = entry.getFiles().get(entry.getFiles().size() - 1);
		return "<details><summary>" + step + "</summary><div class=\"three\">"
			+ list("The box's lines", RecordedLines.of(newest).stream().map(line -> escaped(line.replaceAll("[\\[\\]{}]", ""))))
			+ list("The first version's way", RecordedLines.firstVersionsWay(newest).map(CampaignPage::firstVersionsWay).orElse(Stream.of("Not asked.")))
			+ list("Measured, in ticks", piecesByRecording.get(newest).stream().map(CampaignPage::pieceInWords)) + "</div></details>";
	}

	private static Stream<String> firstVersionsWay(String written)
	{
		Ways.Way way = FirstVersionsWay.read(written, item -> "item " + item);
		return Stream.concat(way.getLegs().stream().map(Ways.Leg::getWords), Stream.ofNullable(way.getWords())).map(CampaignPage::escaped);
	}

	private static String pieceInWords(Measured piece)
	{
		String name = escaped(piece.getWhat() == null ? CampaignPanel.inWords(piece.getKind()) : piece.getWhat())
			+ (piece.getKind() == Measured.Kind.OPENING ? ", opened" : "");
		if (piece.getNotMeasured() != null)
		{
			return name + ": " + grey("not measured, " + escaped(piece.getNotMeasured()));
		}
		String ticks = Measured.inTicks(piece.getHalfTicks()) + (piece.getPricedAt() == null ? "" : ", priced " + Measured.inTicks(piece.getPricedAt()));
		return name + ": " + (piece.differsFromItsPrice() ? in("off", ticks) : ticks) + (piece.correctsAPrice() ? "" : grey(", says nothing of a price"));
	}

	private static String stands(Entry entry)
	{
		String verdict = CampaignPanel.inWords(entry.getVerdict()) + (entry.isForReal() ? ", for real" : "");
		return in(entry.getVerdict() == Verdict.FAILED ? "failed" : isFlagged(entry) ? "off" : entry.getVerdict() == Verdict.PASSED ? "passed" : "grey", verdict);
	}

	private static String flagsAndNote(Entry entry)
	{
		return Stream.concat(Stream.ofNullable(entry.getNote()), entry.getFlags().stream()).map(CampaignPage::escaped).collect(Collectors.joining("<br>"));
	}

	private static String times(List<PlayedTimes.Row> times)
	{
		return table(List.of("Row", "Lowest", "Middle", "Highest", "Plays", "Price", "Differs by", "Price from"), times.stream().map(time ->
		{
			List<Integer> played = time.getPlayed();
			return row(Stream.of(escaped(time.getPrice().getName()), Measured.inTicks(played.get(0)), Measured.inTicks(time.middle()), Measured.inTicks(played.get(played.size() - 1)),
				played.size() == 1 ? in("off", "1") : String.valueOf(played.size()), Measured.inTicks(time.getPrice().getHalfTicks()), differsBy(time), escaped(time.getPrice().getFrom())));
		}));
	}

	private static String differsBy(PlayedTimes.Row time)
	{
		String ticks = (time.difference() < 0 ? "-" : time.difference() > 0 ? "+" : "") + Measured.inTicks(Math.abs(time.difference()));
		return time.differs() ? in("off", ticks) : grey(ticks);
	}

	private static String corrections(List<PlayedTimes.Row> times)
	{
		return table(List.of("Row", "Price", "Proposed", "Plays", "Price from"), times.stream()
			.filter(PlayedTimes.Row::isACorrection)
			.map(time -> row(Stream.of(escaped(time.getPrice().getName()), Measured.inTicks(time.getPrice().getHalfTicks()), Measured.inTicks(time.getCounts()), String.valueOf(time.getPlayed().size()),
				escaped(time.getPrice().getFrom()) + (time.getPrice().getFrom().contains("default") ? grey(", which other rows share") : "")))));
	}

	private String whatToLookFor()
	{
		return searched("the asks", Stream.of("Answered", "Open", "Not asked"), table(List.of("Ask", "Clicks", "What should be seen", "Rides on", "Answer"), asks.all().stream()
			.sorted(Comparator.comparingInt(this::placeOnThePage))
			.map(ask -> row(!ask.isAsked() ? "Not asked" : asks.isOpen(ask) ? "Open" : "Answered",
				Stream.of("<span class=\"id\">" + escaped(ask.getId()) + "</span>", orNone(ask.getClicks()), orNone(ask.getSeen()), ridesOn(ask), answerInWords(ask))))));
	}

	/** What was not as described first, then the rest of the answered, the open and what is not asked. */
	private int placeOnThePage(Ask ask)
	{
		boolean isNotSo = asks.answerTo(ask).filter(answer -> answer.getSaid() == Said.NOT_SO).isPresent();
		return isNotSo ? 0 : !ask.isAsked() ? 3 : asks.isOpen(ask) ? 2 : 1;
	}

	private static String ridesOn(Ask ask)
	{
		String kind = Stream.of(ask.getTier(), ask.getType()).filter(Objects::nonNull).map(part -> CampaignPanel.inWords(part).toLowerCase()).collect(Collectors.joining(", "));
		return CampaignPanel.inWords(ask.getRides()) + "<br>" + grey(Stream.of(ask.getStep(), kind.isEmpty() ? null : kind, ask.getWords(), ask.getNeeds())
			.filter(Objects::nonNull).map(CampaignPage::escaped).collect(Collectors.joining("<br>")));
	}

	private String answerInWords(Ask ask)
	{
		if (!ask.isAsked())
		{
			return escaped(ask.getWhy());
		}
		return asks.answerTo(ask).map(answer -> (answer.getSaid() == Said.NOT_SO ? in("failed", "\"" + escaped(answer.getNote()) + "\"")
				: in(answer.getSaid() == Said.AS_DESCRIBED ? "passed" : "grey", answer.getSaid().words))
			+ "<br>" + grey(Stream.of(answer.getStep(), answer.getDay()).filter(Objects::nonNull).map(CampaignPage::escaped).collect(Collectors.joining(", "))))
			.orElse(grey("Open"));
	}

	private Stream<Entry> played()
	{
		return campaign.entries().stream().filter(entry -> entry.getVerdict() != null && campaign.canBePlayed(entry));
	}

	private static Predicate<Entry> isOf(Verdict verdict)
	{
		return entry -> entry.getVerdict() == verdict;
	}

	private static boolean isLeft(Entry entry)
	{
		return entry.getVerdict() == null || entry.getVerdict() == Verdict.PUT_BACK;
	}

	private static boolean isFlagged(Entry entry)
	{
		return !entry.getFlags().isEmpty();
	}

	private static String searched(String what, Stream<String> choices, String table)
	{
		return "<section class=\"searched\"><input placeholder=\"Search " + what + "\"><select><option value=\"\">All</option>"
			+ choices.map(choice -> "<option>" + choice + "</option>").collect(Collectors.joining()) + "</select>" + table + "</section>";
	}

	private static String table(List<String> columns, Stream<String> rows)
	{
		String written = rows.collect(Collectors.joining());
		return "<table><thead><tr>" + columns.stream().map(column -> "<th>" + column + "</th>").collect(Collectors.joining()) + "</tr></thead><tbody>"
			+ (written.isEmpty() ? "<tr><td class=\"grey\" colspan=\"" + columns.size() + "\">None yet.</td></tr>" : written) + "</tbody></table>";
	}

	private static String row(Stream<String> cells)
	{
		return row("", cells);
	}

	/** @param stands what the section's choice shows it by */
	private static String row(String stands, Stream<String> cells)
	{
		return "<tr data-stands=\"" + stands + "\">" + cells.map(cell -> "<td>" + cell + "</td>").collect(Collectors.joining()) + "</tr>";
	}

	private static String list(String heading, Stream<String> lines)
	{
		return "<div><h3>" + heading + "</h3>" + lines.map(line -> "<p>" + line + "</p>").collect(Collectors.joining()) + "</div>";
	}

	private static String orNone(String text)
	{
		return text == null ? NONE : escaped(text);
	}

	private static String grey(String text)
	{
		return in("grey", text);
	}

	private static String in(String kind, String text)
	{
		return "<span class=\"" + kind + "\">" + text + "</span>";
	}

	private static String escaped(String text)
	{
		return text.replace("&", "&amp;").replace("<", "&lt;");
	}
}
