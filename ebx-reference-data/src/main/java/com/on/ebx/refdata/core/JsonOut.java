package com.on.ebx.refdata.core;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Date;
import java.util.Map;

/**
 * A minimal JSON writer (the module carries no JSON library; a standard ON EBX lib/ has none). Values are
 * {@link Map}, {@link Collection}, {@link String}, {@link Number}, {@link Boolean}, {@link Date} (ISO-8601) and null.
 * Strings are escaped for JSON and for safe embedding in HTML ({@code <}, {@code >}, {@code &} as unicode escapes).
 */
public final class JsonOut
{
	private JsonOut()
	{
	}

	public static String write(final Object pValue)
	{
		final StringBuilder out = new StringBuilder(256);
		JsonOut.write(out, pValue);
		return out.toString();
	}

	private static void write(final StringBuilder pOut, final Object pValue)
	{
		if (pValue == null)
		{
			pOut.append("null");
		}
		else if (pValue instanceof String)
		{
			JsonOut.string(pOut, (String) pValue);
		}
		else if (pValue instanceof Boolean)
		{
			pOut.append(pValue.toString());
		}
		else if (pValue instanceof BigDecimal)
		{
			pOut.append(((BigDecimal) pValue).toPlainString());
		}
		else if (pValue instanceof Double || pValue instanceof Float)
		{
			final double d = ((Number) pValue).doubleValue();
			if (Double.isNaN(d) || Double.isInfinite(d))
			{
				pOut.append("null");
			}
			else
			{
				pOut.append(BigDecimal.valueOf(d).stripTrailingZeros().toPlainString());
			}
		}
		else if (pValue instanceof Number)
		{
			pOut.append(pValue.toString());
		}
		else if (pValue instanceof Date)
		{
			final java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS");
			JsonOut.string(pOut, format.format((Date) pValue));
		}
		else if (pValue instanceof Map)
		{
			pOut.append('{');
			boolean first = true;
			for (final Map.Entry<?, ?> entry : ((Map<?, ?>) pValue).entrySet())
			{
				if (!first)
				{
					pOut.append(',');
				}
				first = false;
				JsonOut.string(pOut, String.valueOf(entry.getKey()));
				pOut.append(':');
				JsonOut.write(pOut, entry.getValue());
			}
			pOut.append('}');
		}
		else if (pValue instanceof Collection)
		{
			pOut.append('[');
			boolean first = true;
			for (final Object item : (Collection<?>) pValue)
			{
				if (!first)
				{
					pOut.append(',');
				}
				first = false;
				JsonOut.write(pOut, item);
			}
			pOut.append(']');
		}
		else if (pValue instanceof Object[])
		{
			JsonOut.write(pOut, java.util.Arrays.asList((Object[]) pValue));
		}
		else
		{
			JsonOut.string(pOut, pValue.toString());
		}
	}

	private static void string(final StringBuilder pOut, final String pText)
	{
		pOut.append('"');
		for (int i = 0; i < pText.length(); i++)
		{
			final char c = pText.charAt(i);
			switch (c)
			{
			case '"':
				pOut.append("\\\"");
				break;
			case '\\':
				pOut.append("\\\\");
				break;
			case '\n':
				pOut.append("\\n");
				break;
			case '\r':
				pOut.append("\\r");
				break;
			case '\t':
				pOut.append("\\t");
				break;
			case '<':
			case '>':
			case '&':
			case ' ':
			case ' ':
				pOut.append(String.format("\\u%04x", (int) c));
				break;
			default:
				if (c < 0x20)
				{
					pOut.append(String.format("\\u%04x", (int) c));
				}
				else
				{
					pOut.append(c);
				}
			}
		}
		pOut.append('"');
	}
}
