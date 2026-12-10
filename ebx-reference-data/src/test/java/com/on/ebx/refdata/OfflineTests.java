package com.on.ebx.refdata;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.on.ebx.refdata.core.Checks;
import com.on.ebx.refdata.core.JsonOut;
import com.on.ebx.refdata.core.MiniJson;

/**
 * Offline tests: the pure functions of the module (JSON reader and writer, input checks, check digits, CSRF decision,
 * GS1 element-string parsing, MCP framing, job error handling). No EBX repository is needed; the EBX jars are on the
 * classpath for the types only. Run by {@code tools/test_local.sh}; exits 1 on the first failed group.
 */
public final class OfflineTests
{
	private static int passed;
	private static int failed;

	public static void main(final String[] pArgs) throws Exception
	{
		OfflineTests.json();
		OfflineTests.checks();
		OfflineTests.checkDigits();
		OfflineTests.csrf();
		com.on.ebx.refdata.core.CoreTestAccess.run();
		com.on.ebx.refdata.rest.RestTestAccess.run();
		com.on.ebx.refdata.governance.GovernanceTestAccess.run();
		com.on.ebx.refdata.crosswalk.CrosswalkTestAccess.run();
		System.out.println("offline tests: " + OfflineTests.passed + " passed, " + OfflineTests.failed + " failed");
		System.exit(OfflineTests.failed == 0 ? 0 : 1);
	}

	public static void eq(final String pName, final Object pExpected, final Object pActual)
	{
		if (pExpected == null ? pActual == null : pExpected.equals(pActual))
		{
			OfflineTests.passed++;
		}
		else
		{
			OfflineTests.failed++;
			System.out.println("FAIL " + pName + ": expected <" + pExpected + "> got <" + pActual + ">");
		}
	}

	public static void ok(final String pName, final boolean pCondition)
	{
		OfflineTests.eq(pName, Boolean.TRUE, Boolean.valueOf(pCondition));
	}

	public static void throwsAny(final String pName, final Runnable pCode)
	{
		try
		{
			pCode.run();
			OfflineTests.ok(pName + " throws", false);
		}
		catch (final RuntimeException ex)
		{
			OfflineTests.ok(pName, true);
		}
	}

	private static void json()
	{
		final Map<String, Object> o = MiniJson.object(MiniJson.parse("{\"a\":1,\"b\":[true,null,\"x\\u00e9\\n\"],\"c\":{\"d\":-2.5e3}}"));
		OfflineTests.eq("json number", "1", String.valueOf(o.get("a")));
		final List<Object> b = MiniJson.array(o.get("b"));
		OfflineTests.eq("json bool", Boolean.TRUE, b.get(0));
		OfflineTests.eq("json null", null, b.get(1));
		OfflineTests.eq("json escape", "xé\n", b.get(2));
		OfflineTests.throwsAny("json garbage", () -> MiniJson.parse("{not json"));
		OfflineTests.throwsAny("json trailing", () -> MiniJson.parse("{} x"));
		final StringBuilder deep = new StringBuilder();
		for (int i = 0; i < 5000; i++)
		{
			deep.append('[');
		}
		OfflineTests.throwsAny("json depth bomb", () -> MiniJson.parse(deep.toString()));
		OfflineTests.eq("json object of array is empty", 0, MiniJson.object(Arrays.asList(1, 2)).size());
		final String w = JsonOut.write(MiniJson.parse("{\"s\":\"</script><b>&\\u2028\"}"));
		OfflineTests.ok("jsonout escapes <", !w.contains("<"));
		OfflineTests.ok("jsonout escapes &", !w.contains("&"));
		OfflineTests.ok("jsonout escapes U+2028", !w.contains(" "));
		OfflineTests.eq("jsonout round trip", "</script><b>& ", MiniJson.text(MiniJson.object(MiniJson.parse(w)), "s"));
	}

	private static void checks()
	{
		OfflineTests.eq("literal plain", "'FR'", Checks.literal("FR"));
		OfflineTests.eq("literal single quote", "\"O'Neil\"", Checks.literal("O'Neil"));
		OfflineTests.eq("literal double quote", "'say \"hi\"'", Checks.literal("say \"hi\""));
		OfflineTests.eq("literal both refused", null, Checks.literal("a'\"b"));
		OfflineTests.ok("table ok", Checks.matches(Checks.TABLE, "Icd10Cm"));
		OfflineTests.ok("table traversal refused", !Checks.matches(Checks.TABLE, "../x"));
		OfflineTests.ok("table slash refused", !Checks.matches(Checks.TABLE, "a/b"));
		OfflineTests.ok("source id traversal refused", !Checks.matches(Checks.SOURCE_ID, "../x"));
		OfflineTests.ok("job id strict", !Checks.matches(Checks.JOB_ID, "../../etc/passwd000000000000000000000"));
		OfflineTests.ok("search length", !Checks.matches(Checks.SEARCH, new String(new char[101]).replace('\0', 'a')));
		OfflineTests.ok("search no double quote", !Checks.matches(Checks.SEARCH, "a\"b"));
		OfflineTests.ok("code no control", !Checks.matches(Checks.CODE, "a\u0000b"));
		OfflineTests.eq("limit clamp high", 200, Checks.limit(100000, 50));
		OfflineTests.eq("limit clamp low", 1, Checks.limit(-5, 50));
		OfflineTests.eq("limit default", 50, Checks.limit(null, 50));
		OfflineTests.eq("shape country", Boolean.TRUE, Checks.shape("country", "fra").get("wellFormed"));
		OfflineTests.eq("shape country bad", Boolean.FALSE, Checks.shape("country", "F1").get("wellFormed"));
		OfflineTests.eq("shape icd10", Boolean.TRUE, Checks.shape("icd10", "e11.9").get("wellFormed"));
		OfflineTests.eq("shape unknown type", null, Checks.shape("nope", "x"));
	}

	private static void checkDigits()
	{
		OfflineTests.eq("gs1 check digit", 4, Checks.gs1CheckDigit("0030074434119"));
		OfflineTests.eq("gtin14 from 12", "00300744341194", Checks.gtin14("300744341194"));
		OfflineTests.eq("gtin14 bad check", null, Checks.gtin14("00300744341195"));
		OfflineTests.eq("gtin14 letters", null, Checks.gtin14("0030074434119A"));
		OfflineTests.ok("lei valid", Checks.lei("5493001KJTIIGC8Y1R12"));
		OfflineTests.ok("lei bad checksum", !Checks.lei("5493001KJTIIGC8Y1R13"));
		OfflineTests.ok("lei too short", !Checks.lei("5493001KJT"));
		OfflineTests.ok("ndc 4-4-2", Checks.ndc("0074-4341-19"));
		OfflineTests.ok("ndc bad", !Checks.ndc("74-43-1"));
	}

	private static void csrf()
	{
		com.on.ebx.refdata.rest.RestTestAccess.csrf();
	}
}
