package com.cluehelper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Puts each mock beside the real mark, as captured in the game: gradlew markPairs. */
public class MarkPairsPage
{
	static final Path FOLDER = Path.of("build", "marks");
	private static final Path PAGE = Path.of("build", "pages", "marks.html");
	private static final String STYLE = "body{font:14px system-ui;margin:24px;background:#1e1e1e;color:#fff}h1,h2{color:#dc8a00}"
		+ "section{display:flex;gap:24px}figure{margin:0}img{width:420px;image-rendering:pixelated}figcaption{color:#a5a5a5}";

	public static void main(String[] args) throws IOException
	{
		String pairs = Stream.of(HighlightMockCase.values())
			.filter(HighlightMockCase::isARealMark)
			.map(MarkPairsPage::pair)
			.collect(Collectors.joining());
		Files.createDirectories(PAGE.getParent());
		Files.writeString(PAGE, "<!doctype html><html lang=\"en\"><meta charset=\"utf-8\"><title>Marks</title><style>" + STYLE
			+ "</style><h1>The mock and the real mark</h1>" + pairs + "</html>");
		System.out.println(PAGE.toAbsolutePath());
	}

	private static String pair(HighlightMockCase captured)
	{
		return "<h2>" + captured + "</h2><section>" + picture(captured, "mock", "The mock") + picture(captured, "real", "The real mark") + "</section>";
	}

	private static String picture(HighlightMockCase captured, String drawnBy, String caption)
	{
		Path picture = FOLDER.resolve(captured.name() + "-" + drawnBy + ".png");
		return "<figure>" + (Files.exists(picture) ? "<img src=\"../marks/" + picture.getFileName() + "\" alt=\"\">" : "Not captured yet.")
			+ "<figcaption>" + caption + "</figcaption></figure>";
	}
}
