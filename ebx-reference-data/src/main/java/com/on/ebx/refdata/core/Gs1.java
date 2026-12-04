package com.on.ebx.refdata.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.orchestranetworks.schema.Path;

/**
 * Parses a GS1 element string with the Application Identifiers governed in the hub: the human-readable form
 * {@code (01)00300744341194(17)281231(10)LOT} and the raw form with FNC1/GS separators ({@code \u001d}, or {@code |}
 * typed by hand). Each value is checked against the AI's own regular expression, and AI 01 (GTIN) against its check
 * digit. The AI table is read once and kept for 10 minutes per dataset.
 */
public final class Gs1
{
	private static final Pattern BRACKETED = Pattern.compile("\\((\\d{2,4})\\)([^()]*)");
	private static final Pattern FIXED = Pattern.compile("N(\\d+)$");
	private static final long TTL_MS = 10 * 60 * 1000L;
	private static final int MAX_INPUT = 200;

	/** One Application Identifier as the parser needs it. */
	static final class Ai
	{
		final String code;
		final String title;
		final Pattern regex;
		final int fixedValueLength;

		Ai(final String pCode, final String pTitle, final Pattern pRegex, final int pFixedValueLength)
		{
			this.code = pCode;
			this.title = pTitle;
			this.regex = pRegex;
			this.fixedValueLength = pFixedValueLength;
		}
	}

	private static final class Cached
	{
		final long at;
		final Map<String, Ai> ais;

		Cached(final Map<String, Ai> pAis)
		{
			this.at = System.currentTimeMillis();
			this.ais = pAis;
		}
	}

	private static final Map<String, Cached> CACHE = new ConcurrentHashMap<String, Cached>();

	private Gs1()
	{
	}

	public static Map<String, Object> parse(final HubData pHub, final String pData)
	{
		if (pData == null || pData.isEmpty() || pData.length() > Gs1.MAX_INPUT)
		{
			throw new HubData.Refused(400, "data: 1 to " + Gs1.MAX_INPUT + " characters");
		}
		final Map<String, Ai> ais = Gs1.ais(pHub);
		final String data = pData.trim();
		final List<String[]> pairs = data.startsWith("(") ? Gs1.bracketed(data) : Gs1.raw(data, ais);
		final List<Map<String, Object>> elements = new ArrayList<Map<String, Object>>();
		String gtin = null;
		boolean allValid = !pairs.isEmpty();
		for (final String[] pair : pairs)
		{
			final Map<String, Object> element = new LinkedHashMap<String, Object>();
			element.put("ai", pair[0]);
			element.put("value", pair[1]);
			final Ai ai = ais.get(pair[0]);
			boolean valid;
			if (ai == null)
			{
				valid = false;
				element.put("reason", "unknown Application Identifier");
			}
			else
			{
				element.put("title", ai.title);
				valid = ai.regex == null || ai.regex.matcher(pair[1]).matches();
				if (!valid)
				{
					element.put("reason", "value does not match the AI format");
				}
				if (valid && "01".equals(pair[0]))
				{
					gtin = Checks.gtin14(pair[1]);
					valid = gtin != null;
					if (!valid)
					{
						element.put("reason", "wrong GTIN check digit");
					}
				}
			}
			element.put("valid", Boolean.valueOf(valid));
			allValid &= valid;
			elements.add(element);
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("input", data);
		out.put("valid", Boolean.valueOf(allValid));
		out.put("elements", elements);
		if (pairs.isEmpty())
		{
			out.put("reason", "no Application Identifier found");
		}
		if (gtin != null)
		{
			out.put("gtin14", gtin);
			try
			{
				final Map<String, Object> found = pHub.lookup("gtin", gtin);
				if (Boolean.TRUE.equals(found.get("found")))
				{
					out.put("package", found.get("record"));
				}
			}
			catch (final HubData.Refused ex)
			{
				// the packages table is not readable by this user: the parse result stands on its own
			}
		}
		return out;
	}

	static List<String[]> bracketed(final String pData)
	{
		final List<String[]> out = new ArrayList<String[]>();
		final Matcher m = Gs1.BRACKETED.matcher(pData);
		int end = 0;
		while (m.find())
		{
			if (m.start() != end)
			{
				throw new HubData.Refused(400, "unexpected text at position " + end);
			}
			out.add(new String[] { m.group(1), m.group(2) });
			end = m.end();
		}
		if (end != pData.length())
		{
			throw new HubData.Refused(400, "unexpected text at position " + end);
		}
		return out;
	}

	static List<String[]> raw(final String pData, final Map<String, Ai> pAis)
	{
		final String data = pData.replace('|', '\u001d').replaceFirst("^\\]C1|^\\]d2|^\\]Q3|^\\]e0", "");
		final List<String[]> out = new ArrayList<String[]>();
		int at = 0;
		while (at < data.length())
		{
			if (data.charAt(at) == '\u001d')
			{
				at++;
				continue;
			}
			Ai ai = null;
			for (int len = 2; len <= 4 && ai == null; len++)
			{
				if (at + len <= data.length())
				{
					ai = pAis.get(data.substring(at, at + len));
				}
			}
			if (ai == null)
			{
				throw new HubData.Refused(400, "no known Application Identifier at position " + at);
			}
			at += ai.code.length();
			int end;
			if (ai.fixedValueLength > 0)
			{
				end = Math.min(data.length(), at + ai.fixedValueLength);
			}
			else
			{
				end = data.indexOf('\u001d', at);
				if (end < 0)
				{
					end = data.length();
				}
			}
			out.add(new String[] { ai.code, data.substring(at, end) });
			at = end;
		}
		return out;
	}

	static Map<String, Ai> ais(final HubData pHub)
	{
		final String key = pHub.dataset().toPublicReference();
		final Cached cached = Gs1.CACHE.get(key);
		if (cached != null && System.currentTimeMillis() - cached.at < Gs1.TTL_MS)
		{
			return cached.ais;
		}
		final AdaptationTable table = pHub.table("Gs1ApplicationIdentifier");
		final Map<String, Ai> ais = new LinkedHashMap<String, Ai>();
		for (final Adaptation row : pHub.all(table, null, 2000))
		{
			final String code = String.valueOf(row.get(Path.parse("./ai")));
			final Object regex = row.get(Path.parse("./regex"));
			final Object format = row.get(Path.parse("./formatString"));
			final Object fixed = row.get(Path.parse("./fixedLength"));
			Pattern pattern = null;
			if (regex != null && String.valueOf(regex).length() < 300)
			{
				try
				{
					pattern = Pattern.compile(String.valueOf(regex));
				}
				catch (final PatternSyntaxException ex)
				{
					pattern = null;
				}
			}
			int fixedLength = 0;
			if (Boolean.TRUE.equals(fixed) && format != null)
			{
				final Matcher m = Gs1.FIXED.matcher(String.valueOf(format));
				if (m.find())
				{
					fixedLength = Integer.parseInt(m.group(1));
				}
			}
			ais.put(code, new Ai(code, String.valueOf(row.get(Path.parse("./title"))), pattern, fixedLength));
		}
		Gs1.CACHE.put(key, new Cached(ais));
		return ais;
	}

	/** Drops cached AI tables (tests, or after a refresh of the AI feed). */
	public static void clearCache()
	{
		Gs1.CACHE.clear();
	}
}
