package com.soulrend;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The game's "Your X kill count is: N" line, read here and nowhere else.
 *
 * <p>{@link #find} is for local session statistics: any activity, anywhere in the text.
 * {@link #exact} is for evidence and competitions: the whole line, and only the kill, completion and
 * raid wordings. A line that fails {@code exact} must never count as proof of anything.
 */
final class KillCountLine {
	// The counter word varies by activity ("kill", "completion" for the Gauntlet, "chest" for
	// Barrows, "success" for Zalcano, "harvest" for Herbiboar, "lap" for agility courses, and
	// "Total Ticket" for the Brimhaven Agility Arena) and Wintertodt prefixes "subdued". All must
	// be kept OUT of the captured name or it never matches a stat rule.
	private static final Pattern ANY = Pattern.compile("Your (?:completed |subdued )?(?<name>.+?) "
		+ "(?<word>kill |completion |success |chest |harvest |lap |Total Ticket )?count is: (?<count>[\\d,]+)");
	private static final Pattern EXACT = Pattern.compile("^Your (?:(?<name>.+?) (?<word>kill|completion)"
		+ "|completed (?<raid>.+?)) count is: (?<count>[0-9,]+)\\.?$");
	// Bosses that end with a chest or a success, and the Doom of Mokhaiotl, which counts deep delves.
	private static final Pattern WHOLE = Pattern.compile("^(?:Your (?:completed )?(?<name>.+?)(?: (?<word>kill|completion|success|chest))? count is"
		+ "|(?<delves>Deep delves) completed): ?(?<count>[0-9,]+)\\.?$");
	private static final Pattern NUMBER = Pattern.compile("[1-9][0-9]*|[1-9][0-9]{0,2}(?:,[0-9]{3})+");

	final String name;
	/** The total after this kill, or 0 when the digits are not a number the game would print. */
	final int count;
	/** "Your X kill count", not a completion or raid wording. */
	final boolean kill;

	private KillCountLine(String name, String word, String digits) {
		this.name = name.trim();
		this.kill = word != null && word.trim().equals("kill");
		this.count = number(digits);
	}

	/** The first count line of any wording inside {@code text}, or null. */
	static KillCountLine find(String text) {
		Matcher m = ANY.matcher(text);
		return m.find() ? new KillCountLine(m.group("name"), m.group("word"), m.group("count")) : null;
	}

	/** {@code line} when all of it is a kill, completion or raid count, or null. */
	static KillCountLine exact(String line) {
		Matcher m = EXACT.matcher(line);
		if (!m.matches()) return null;
		String raid = m.group("raid");
		return new KillCountLine(raid == null ? m.group("name") : raid, m.group("word"), m.group("count"));
	}

	/** {@code line} when all of it is any kind of count, or null. Only for someone who knows which name to expect. */
	static KillCountLine whole(String line) {
		Matcher m = WHOLE.matcher(line);
		if (!m.matches()) return null;
		String delves = m.group("delves");
		return new KillCountLine(delves == null ? m.group("name") : delves, m.group("word"), m.group("count"));
	}

	private static int number(String digits) {
		if (!NUMBER.matcher(digits).matches()) return 0;
		try {
			return Integer.parseInt(digits.replace(",", ""));
		} catch (NumberFormatException tooLarge) {
			return 0;
		}
	}
}
