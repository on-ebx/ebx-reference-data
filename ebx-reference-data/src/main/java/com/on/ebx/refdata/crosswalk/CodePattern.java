package com.on.ebx.refdata.crosswalk;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generated codes of a reference domain: a pattern such as {@code SEG-{0000}} gives SEG-0001, SEG-0002... (the zeros
 * set the padding), {@code {0}} gives 1, 2, 3... The domain keeps the next number ({@code codeNext}).
 */
public final class CodePattern
{
	static final Pattern SHAPE = Pattern.compile("[A-Za-z0-9_.\\-]{0,40}\\{(0{1,12})\\}[A-Za-z0-9_.\\-]{0,40}");

	private CodePattern()
	{
	}

	public static boolean valid(final String pPattern)
	{
		return pPattern != null && CodePattern.SHAPE.matcher(pPattern).matches();
	}

	/** The code for a number: format("SEG-{0000}", 7) = SEG-0007; a number longer than the padding is written whole. */
	public static String format(final String pPattern, final long pNumber)
	{
		final Matcher m = CodePattern.SHAPE.matcher(pPattern);
		if (!m.matches())
		{
			throw new IllegalArgumentException("Invalid code pattern " + pPattern);
		}
		final int width = m.group(1).length();
		String digits = Long.toString(pNumber);
		while (digits.length() < width)
		{
			digits = "0" + digits;
		}
		final int open = pPattern.indexOf('{');
		return pPattern.substring(0, open) + digits + pPattern.substring(pPattern.indexOf('}') + 1);
	}
}
