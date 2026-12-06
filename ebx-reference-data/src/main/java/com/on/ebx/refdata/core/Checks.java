package com.on.ebx.refdata.core;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Input checks and format validators. Everything that reaches an XPath predicate, a URL or a table name goes through
 * here first: values are bounded in length and checked against a pattern, so the API never builds a query or a
 * request from free text.
 */
public final class Checks
{
	/** Table names: those of the data model only (also checked against the model by the caller). */
	public static final Pattern TABLE = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");
	/** Dataspace names: EBX allows digits, dots and hyphens too (a change request works in RefDataCR-894). */
	public static final Pattern DATASPACE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}");
	/** Source ids of ReferenceSource. */
	public static final Pattern SOURCE_ID = Pattern.compile("[A-Za-z0-9_\\-]{1,64}");
	/** Job ids issued by the module. */
	public static final Pattern JOB_ID = Pattern.compile("[a-f0-9\\-]{36}");
	/** Search text: letters, digits and the punctuation found in codes and names. */
	public static final Pattern SEARCH = Pattern.compile("[\\p{L}\\p{N}\\p{M} .,;:'()/+\\-_%#&*\\[\\]]{1,100}");
	/** A key or a code: no quote of either kind (they delimit XPath literals), bounded. */
	public static final Pattern CODE = Pattern.compile("[^\"'<>\\\\\\p{Cntrl}]{1,200}");

	public static final int MAX_LIMIT = 200;

	private Checks()
	{
	}

	public static boolean matches(final Pattern pPattern, final String pValue)
	{
		return pValue != null && pPattern.matcher(pValue).matches();
	}

	public static int limit(final Integer pLimit, final int pDefault)
	{
		if (pLimit == null)
		{
			return pDefault;
		}
		return Math.max(1, Math.min(Checks.MAX_LIMIT, pLimit.intValue()));
	}

	public static int offset(final Integer pOffset)
	{
		return pOffset == null ? 0 : Math.max(0, Math.min(1_000_000, pOffset.intValue()));
	}

	/**
	 * An XPath string literal for a value. EBX XPath has no escape inside a literal, so the delimiter is the quote the
	 * value does not contain; a value with both kinds is refused (null).
	 */
	public static String literal(final String pValue)
	{
		if (pValue.indexOf('\'') < 0)
		{
			return "'" + pValue + "'";
		}
		if (pValue.indexOf('"') < 0)
		{
			return "\"" + pValue + "\"";
		}
		return null;
	}

	// ---------------------------------------------------------------- validators (pure functions, unit-tested)

	/** GS1 mod-10 check digit of the digits before it. */
	public static int gs1CheckDigit(final String pDigitsWithoutCheck)
	{
		int sum = 0;
		boolean three = true;
		for (int i = pDigitsWithoutCheck.length() - 1; i >= 0; i--)
		{
			final int d = pDigitsWithoutCheck.charAt(i) - '0';
			sum += three ? d * 3 : d;
			three = !three;
		}
		return (10 - sum % 10) % 10;
	}

	/** GTIN-8, -12, -13 or -14: digits only and a correct check digit. Returns the GTIN-14 form, or null. */
	public static String gtin14(final String pValue)
	{
		if (pValue == null)
		{
			return null;
		}
		final String digits = pValue.trim();
		if (!digits.matches("\\d{8}|\\d{12}|\\d{13}|\\d{14}"))
		{
			return null;
		}
		final String body = digits.substring(0, digits.length() - 1);
		if (Checks.gs1CheckDigit(body) != digits.charAt(digits.length() - 1) - '0')
		{
			return null;
		}
		final StringBuilder padded = new StringBuilder(digits);
		while (padded.length() < 14)
		{
			padded.insert(0, '0');
		}
		return padded.toString();
	}

	/** ISO 17442 LEI: 20 characters, ISO 7064 mod 97-10 checksum. */
	public static boolean lei(final String pValue)
	{
		if (pValue == null || !pValue.matches("[A-Z0-9]{18}[0-9]{2}"))
		{
			return false;
		}
		final StringBuilder number = new StringBuilder();
		for (final char c : pValue.toCharArray())
		{
			number.append(Character.isDigit(c) ? String.valueOf(c) : String.valueOf(c - 'A' + 10));
		}
		return new BigInteger(number.toString()).mod(BigInteger.valueOf(97)).intValue() == 1;
	}

	/** NDC in one of the three labeler-product-package forms (4-4-2, 5-3-2, 5-4-1) or a product code (4-4, 5-3, 5-4). */
	public static boolean ndc(final String pValue)
	{
		return pValue != null && pValue.matches("\\d{4}-\\d{4}-\\d{2}|\\d{5}-\\d{3}-\\d{2}|\\d{5}-\\d{4}-\\d{1}|\\d{4}-\\d{4}|\\d{5}-\\d{3}|\\d{5}-\\d{4}");
	}

	/** UPC-A for an NDC package: "3" + its 10 digits + check digit. */
	public static String upcForNdc(final String pPackageNdc)
	{
		final String digits = pPackageNdc == null ? "" : pPackageNdc.replaceAll("\\D", "");
		if (digits.length() != 10)
		{
			return null;
		}
		final String body = "3" + digits;
		return body + Checks.gs1CheckDigit(body);
	}

	/** The shape of a code for a type; null when the type is not known. */
	public static Map<String, Object> shape(final String pType, final String pValue)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		final String v = pValue == null ? "" : pValue.trim();
		boolean ok;
		String normalized = v;
		switch (pType.toLowerCase(Locale.ROOT))
		{
		case "country":
			normalized = v.toUpperCase(Locale.ROOT);
			ok = normalized.matches("[A-Z]{2}|[A-Z]{3}|\\d{3}");
			break;
		case "currency":
			normalized = v.toUpperCase(Locale.ROOT);
			ok = normalized.matches("[A-Z]{3}");
			break;
		case "language":
			normalized = v.toLowerCase(Locale.ROOT);
			ok = normalized.matches("[a-z]{2}");
			break;
		case "subdivision":
			normalized = v.toUpperCase(Locale.ROOT);
			ok = normalized.matches("[A-Z]{2}-[A-Z0-9]{1,3}");
			break;
		case "icd10":
			normalized = v.toUpperCase(Locale.ROOT);
			ok = normalized.matches("[A-Z][0-9][0-9A-Z](\\.[0-9A-Z]{1,4})?");
			break;
		case "ucum":
			ok = !v.isEmpty() && v.length() <= 60;
			break;
		case "gtin":
			normalized = Checks.gtin14(v);
			ok = normalized != null;
			if (!ok)
			{
				out.put("reason", "a GTIN is 8, 12, 13 or 14 digits with a correct GS1 check digit");
			}
			break;
		case "lei":
			normalized = v.toUpperCase(Locale.ROOT);
			ok = Checks.lei(normalized);
			if (!ok)
			{
				out.put("reason", "an LEI is 20 characters with an ISO 7064 mod 97-10 checksum");
			}
			break;
		case "ndc":
			ok = Checks.ndc(v);
			break;
		case "legalform":
			normalized = v.toUpperCase(Locale.ROOT);
			ok = normalized.matches("[A-Z0-9]{4}");
			break;
		default:
			return null;
		}
		out.put("wellFormed", Boolean.valueOf(ok));
		out.put("normalized", ok ? normalized : null);
		return out;
	}
}
