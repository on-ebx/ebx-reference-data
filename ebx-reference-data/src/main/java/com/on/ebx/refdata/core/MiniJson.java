package com.on.ebx.refdata.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small JSON reader for the module's own packaged files (the perspective definition). A standard EBX
 * {@code lib/} has no Jackson (only some development workspaces add it), so the module carries no JSON library and
 * reads its resources with this. Objects map to {@link LinkedHashMap}, arrays to {@link ArrayList}, numbers to
 * {@link Double} or {@link Long}, plus {@link String}, {@link Boolean} and {@code null}.
 */
public final class MiniJson
{
	/** Nesting allowed: a request body nested deeper is refused rather than exhausting the stack. */
	static final int MAX_DEPTH = 64;
	private final String text;
	private int at;
	private int depth;

	private MiniJson(final String pText)
	{
		this.text = pText;
	}

	public static Object parse(final String pText)
	{
		final MiniJson reader = new MiniJson(pText);
		final Object value = reader.value();
		reader.space();
		if (reader.at != reader.text.length())
		{
			throw reader.error("unexpected text after the value");
		}
		return value;
	}

	@SuppressWarnings("unchecked")
	public static Map<String, Object> object(final Object pValue)
	{
		return pValue instanceof Map ? (Map<String, Object>) pValue : new LinkedHashMap<String, Object>();
	}

	@SuppressWarnings("unchecked")
	public static List<Object> array(final Object pValue)
	{
		return pValue instanceof List ? (List<Object>) pValue : new ArrayList<Object>();
	}

	/** The field as non-blank text, or null. */
	public static String text(final Map<String, Object> pObject, final String pField)
	{
		final Object value = pObject.get(pField);
		if (value == null)
		{
			return null;
		}
		final String text = String.valueOf(value);
		return text.trim().isEmpty() ? null : text;
	}

	public static boolean bool(final Map<String, Object> pObject, final String pField, final boolean pDefault)
	{
		final Object value = pObject.get(pField);
		return value instanceof Boolean ? ((Boolean) value).booleanValue() : pDefault;
	}

	private Object value()
	{
		this.space();
		if (this.at >= this.text.length())
		{
			throw this.error("unexpected end");
		}
		final char c = this.text.charAt(this.at);
		switch (c)
		{
		case '{':
			return this.readObject();
		case '[':
			return this.readArray();
		case '"':
			return this.readString();
		case 't':
			this.word("true");
			return Boolean.TRUE;
		case 'f':
			this.word("false");
			return Boolean.FALSE;
		case 'n':
			this.word("null");
			return null;
		default:
			return this.readNumber();
		}
	}

	private Map<String, Object> readObject()
	{
		this.enter();
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		this.at++;
		this.space();
		if (this.peek() == '}')
		{
			this.at++;
			this.depth--;
			return out;
		}
		while (true)
		{
			this.space();
			if (this.peek() != '"')
			{
				throw this.error("expected a field name");
			}
			final String key = this.readString();
			this.space();
			this.expect(':');
			out.put(key, this.value());
			this.space();
			if (this.peek() == ',')
			{
				this.at++;
				continue;
			}
			this.expect('}');
			this.depth--;
			return out;
		}
	}

	private List<Object> readArray()
	{
		this.enter();
		final List<Object> out = new ArrayList<Object>();
		this.at++;
		this.space();
		if (this.peek() == ']')
		{
			this.at++;
			this.depth--;
			return out;
		}
		while (true)
		{
			out.add(this.value());
			this.space();
			if (this.peek() == ',')
			{
				this.at++;
				continue;
			}
			this.expect(']');
			this.depth--;
			return out;
		}
	}

	private String readString()
	{
		final StringBuilder out = new StringBuilder();
		this.at++;
		while (this.at < this.text.length())
		{
			final char c = this.text.charAt(this.at++);
			if (c == '"')
			{
				return out.toString();
			}
			if (c != '\\')
			{
				out.append(c);
				continue;
			}
			if (this.at >= this.text.length())
			{
				break;
			}
			final char e = this.text.charAt(this.at++);
			switch (e)
			{
			case 'b':
				out.append('\b');
				break;
			case 'f':
				out.append('\f');
				break;
			case 'n':
				out.append('\n');
				break;
			case 'r':
				out.append('\r');
				break;
			case 't':
				out.append('\t');
				break;
			case 'u':
				if (this.at + 4 > this.text.length())
				{
					throw this.error("bad unicode escape");
				}
				out.append((char) Integer.parseInt(this.text.substring(this.at, this.at + 4), 16));
				this.at += 4;
				break;
			default:
				out.append(e);
			}
		}
		throw this.error("unterminated string");
	}

	private Object readNumber()
	{
		final int start = this.at;
		while (this.at < this.text.length() && "+-0123456789.eE".indexOf(this.text.charAt(this.at)) >= 0)
		{
			this.at++;
		}
		final String number = this.text.substring(start, this.at);
		if (number.isEmpty())
		{
			throw this.error("unexpected character");
		}
		try
		{
			return number.matches("-?\\d+") ? (Object) Long.valueOf(number) : (Object) Double.valueOf(number);
		}
		catch (final NumberFormatException ex)
		{
			throw this.error("bad number " + number);
		}
	}

	private void enter()
	{
		if (++this.depth > MiniJson.MAX_DEPTH)
		{
			throw this.error("nested deeper than " + MiniJson.MAX_DEPTH);
		}
	}

	private void word(final String pWord)
	{
		if (!this.text.startsWith(pWord, this.at))
		{
			throw this.error("expected " + pWord);
		}
		this.at += pWord.length();
	}

	private void expect(final char pChar)
	{
		if (this.peek() != pChar)
		{
			throw this.error("expected '" + pChar + "'");
		}
		this.at++;
	}

	private char peek()
	{
		return this.at < this.text.length() ? this.text.charAt(this.at) : '\0';
	}

	private void space()
	{
		while (this.at < this.text.length() && Character.isWhitespace(this.text.charAt(this.at)))
		{
			this.at++;
		}
	}

	private IllegalArgumentException error(final String pMessage)
	{
		return new IllegalArgumentException("JSON: " + pMessage + " at character " + this.at);
	}
}
