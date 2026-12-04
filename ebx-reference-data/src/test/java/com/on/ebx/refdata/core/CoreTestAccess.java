package com.on.ebx.refdata.core;

import java.io.IOException;
import java.util.List;

import com.on.ebx.refdata.OfflineTests;

/** Offline tests of package-private core functions. */
public final class CoreTestAccess
{
	public static void run()
	{
		final List<String[]> gs1 = Gs1.bracketed("(01)00300744341194(17)281231(10)DEMOLOT");
		OfflineTests.eq("gs1 bracketed count", 3, gs1.size());
		OfflineTests.eq("gs1 first AI", "01", gs1.get(0)[0]);
		OfflineTests.eq("gs1 lot", "DEMOLOT", gs1.get(2)[1]);
		OfflineTests.throwsAny("gs1 leading junk", () -> Gs1.bracketed("junk(01)00300744341194"));
		OfflineTests.throwsAny("gs1 unclosed AI", () -> Gs1.bracketed("(01)00300744341194(10"));
		OfflineTests.eq("gs1 value kept for the AI check", "00300744341194 junk", Gs1.bracketed("(01)00300744341194 junk").get(0)[1]);

		OfflineTests.eq("errorText toolkit", ": HTTP error 401.", RefreshJobs.errorText("{\"code\":401,\"errors\":[{\"message\":\"HTTP error 401.\"}]}"));
		OfflineTests.eq("errorText error field", ": No mapping 'x'", RefreshJobs.errorText("{\"error\":\"No mapping 'x'\"}"));
		OfflineTests.eq("errorText empty", "", RefreshJobs.errorText(""));
		OfflineTests.eq("errorText html", ": (not JSON)", RefreshJobs.errorText("<html>"));
		OfflineTests.ok("errorText control chars stripped", !RefreshJobs.errorText("{\"error\":\"a\\nb\"}").contains("\n"));
		OfflineTests.ok("errorText capped", RefreshJobs.errorText("{\"error\":\"" + new String(new char[500]).replace('\0', 'x') + "\"}").length() < 210);
		OfflineTests.ok("fatal 401", RefreshJobs.fatal("HTTP 401: x"));
		OfflineTests.ok("fatal bridge", RefreshJobs.fatal("connector bridge: no answer"));
		OfflineTests.ok("fatal no mapping", RefreshJobs.fatal("HTTP 404: No mapping 'x'"));
		OfflineTests.ok("not fatal 500", !RefreshJobs.fatal("HTTP 500: upstream"));
		OfflineTests.ok("not fatal null", !RefreshJobs.fatal(null));

		try
		{
			OfflineTests.eq("bridge ok result", "7", String.valueOf(ConnectorsBridge.toolResult(
				"{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"{\\\"count\\\":7}\"}],\"isError\":false}}").get("count")));
		}
		catch (final IOException ex)
		{
			OfflineTests.ok("bridge ok result: " + ex.getMessage(), false);
		}
		CoreTestAccess.bridgeFails("bridge tool error", "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"{\\\"error\\\":\\\"denied\\\"}\"}],\"isError\":true}}", "denied");
		CoreTestAccess.bridgeFails("bridge rpc error", "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32001,\"message\":\"An EBX Session is required\"}}", "Session");
		CoreTestAccess.bridgeFails("bridge garbage", "not json", "unreadable");
	}

	private static void bridgeFails(final String pName, final String pAnswer, final String pExpect)
	{
		try
		{
			ConnectorsBridge.toolResult(pAnswer);
			OfflineTests.ok(pName + " should fail", false);
		}
		catch (final IOException ex)
		{
			OfflineTests.ok(pName, ex.getMessage() != null && ex.getMessage().contains(pExpect));
		}
	}
}
