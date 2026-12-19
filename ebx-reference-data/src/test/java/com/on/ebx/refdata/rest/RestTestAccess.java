package com.on.ebx.refdata.rest;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.on.ebx.refdata.OfflineTests;
import com.on.ebx.refdata.core.JsonOut;
import com.on.ebx.refdata.core.MiniJson;

/** Offline tests of the REST layer: CSRF decision and MCP framing. */
public final class RestTestAccess
{
	private static final List<String> SELF = Arrays.asList("http://ebx.example:8100", "https://proxy.example:443");

	public static void csrf()
	{
		OfflineTests.eq("csrf GET free", null, CsrfGuard.refusal("GET", RestTestAccess.SELF, null, null, "http://evil.example", null));
		OfflineTests.eq("csrf same origin", null, CsrfGuard.refusal("POST", RestTestAccess.SELF, null, null, "http://ebx.example:8100", null));
		OfflineTests.eq("csrf proxy origin", null, CsrfGuard.refusal("POST", RestTestAccess.SELF, null, null, "https://proxy.example", null));
		OfflineTests.ok("csrf foreign origin", CsrfGuard.refusal("POST", RestTestAccess.SELF, null, null, "http://evil.example", null) != null);
		OfflineTests.ok("csrf foreign origin with auth", CsrfGuard.refusal("POST", RestTestAccess.SELF, "Basic x", null, "http://evil.example", null) != null);
		OfflineTests.ok("csrf foreign origin with XRW", CsrfGuard.refusal("POST", RestTestAccess.SELF, null, "x", "http://evil.example", null) != null);
		OfflineTests.ok("csrf null origin", CsrfGuard.refusal("POST", RestTestAccess.SELF, "Basic x", null, "null", null) != null);
		OfflineTests.ok("csrf port differs", CsrfGuard.refusal("POST", RestTestAccess.SELF, null, null, "http://ebx.example:9999", null) != null);
		OfflineTests.ok("csrf scheme differs", CsrfGuard.refusal("POST", RestTestAccess.SELF, null, null, "https://ebx.example:8100", null) != null);
		OfflineTests.eq("csrf referer fallback", null, CsrfGuard.refusal("POST", RestTestAccess.SELF, null, null, null, "http://ebx.example:8100/x/y"));
		OfflineTests.ok("csrf foreign referer", CsrfGuard.refusal("POST", RestTestAccess.SELF, null, null, null, "http://evil.example/") != null);
		OfflineTests.eq("csrf program with auth", null, CsrfGuard.refusal("POST", RestTestAccess.SELF, "Bearer t", null, null, null));
		OfflineTests.eq("csrf XRW no origin", null, CsrfGuard.refusal("POST", RestTestAccess.SELF, null, "XMLHttpRequest", null, null));
		OfflineTests.ok("csrf bare post", CsrfGuard.refusal("POST", RestTestAccess.SELF, null, null, null, null) != null);
		OfflineTests.eq("hostOrigin default port", "http://ebx.example:80", CsrfGuard.hostOrigin("http", "ebx.example"));
		OfflineTests.eq("hostOrigin first of list", "https://a.example:443", CsrfGuard.hostOrigin("https", "a.example, b.example"));
		OfflineTests.eq("hostOrigin junk", null, CsrfGuard.hostOrigin("http", "evil.example/path"));
		OfflineTests.eq("hostOrigin bad scheme", null, CsrfGuard.hostOrigin("javascript", "x"));
		OfflineTests.eq("hostOrigin ipv6", "http://[::1]:8100", CsrfGuard.hostOrigin("http", "[::1]:8100"));
	}

	public static void run() throws Exception
	{
		final RefDataMcpEndpoint mcp = new RefDataMcpEndpoint(null, null, null);
		final Map<String, Object> init = RestTestAccess.call(mcp, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}");
		OfflineTests.eq("mcp protocol", RefDataMcpEndpoint.PROTOCOL_VERSION, MiniJson.text(MiniJson.object(init.get("result")), "protocolVersion"));
		final Map<String, Object> list = RestTestAccess.call(mcp, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
		final List<Object> tools = MiniJson.array(MiniJson.object(list.get("result")).get("tools"));
		OfflineTests.eq("mcp tool count", 33, tools.size());
		// usage statistics: the endpoint with its parameters named, the reference data it is about
		final java.util.Map<String, java.util.List<String>> params = new java.util.LinkedHashMap<String, java.util.List<String>>();
		params.put("domain", java.util.Collections.singletonList("CNTRY"));
		params.put("code", java.util.Collections.singletonList("FRAN"));
		OfflineTests.eq("usage operation", "crosswalk/resolve/{domain}/{code}", UsageFilter.operation("GET", "crosswalk/resolve/CNTRY/FRAN", params));
		OfflineTests.eq("usage operation post", "POST crosswalk/domains/{domain}/values", UsageFilter.operation("POST", "crosswalk/domains/CNTRY/values",
			java.util.Collections.singletonMap("domain", java.util.Collections.singletonList("CNTRY"))));
		OfflineTests.eq("usage target", "CNTRY", UsageFilter.target("crosswalk/resolve/CNTRY/FRAN", params));
		OfflineTests.eq("usage target source", "source:ICD10CM", UsageFilter.target("sources/ICD10CM",
			java.util.Collections.singletonMap("id", java.util.Collections.singletonList("ICD10CM"))));
		OfflineTests.eq("usage outcome ok", "OK", com.on.ebx.refdata.core.Usage.outcome(200));
		OfflineTests.eq("usage outcome refused", "REFUSED", com.on.ebx.refdata.core.Usage.outcome(403));
		OfflineTests.eq("usage outcome error", "ERROR", com.on.ebx.refdata.core.Usage.outcome(500));
		for (final Object t : tools)
		{
			final Map<String, Object> tool = MiniJson.object(t);
			OfflineTests.ok("mcp tool name " + tool.get("name"), String.valueOf(tool.get("name")).matches("(refdata|crosswalk)_[a-z0-9_]+"));
			OfflineTests.ok("mcp tool schema " + tool.get("name"), MiniJson.object(tool.get("inputSchema")).containsKey("properties"));
		}
		OfflineTests.eq("mcp notification", null, mcp.dispatch(MiniJson.object(MiniJson.parse("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}")), null));
		OfflineTests.eq("mcp unknown method", "-32601", RestTestAccess.errorCode(RestTestAccess.call(mcp, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"x\"}")));
		OfflineTests.eq("mcp wrong version", "-32600", RestTestAccess.errorCode(RestTestAccess.call(mcp, "{\"jsonrpc\":\"1.0\",\"id\":4,\"method\":\"ping\"}")));
		OfflineTests.eq("mcp unknown tool", "-32602",
			RestTestAccess.errorCode(RestTestAccess.call(mcp, "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"rm\"}}")));
		final Map<String, Object> missing = RestTestAccess.call(mcp,
			"{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{\"name\":\"refdata_lookup\",\"arguments\":{\"type\":\"country\"}}}");
		OfflineTests.eq("mcp missing argument is a tool error", Boolean.TRUE, MiniJson.object(missing.get("result")).get("isError"));
		OfflineTests.eq("mcp readBounded ok", 3, RefDataMcpEndpoint.readBounded(new ByteArrayInputStream(new byte[3]), 10).length);
		OfflineTests.eq("mcp readBounded too big", null, RefDataMcpEndpoint.readBounded(new ByteArrayInputStream(new byte[11]), 10));
		OfflineTests.eq("mcp integer string", Integer.valueOf(5), RefDataMcpEndpoint.integer("5"));
		OfflineTests.eq("mcp integer junk", null, RefDataMcpEndpoint.integer("5; drop"));
	}

	private static Map<String, Object> call(final RefDataMcpEndpoint pMcp, final String pMessage)
	{
		final Object answer = pMcp.dispatch(MiniJson.object(MiniJson.parse(pMessage)), null);
		return MiniJson.object(MiniJson.parse(JsonOut.write(answer)));
	}

	private static String errorCode(final Map<String, Object> pAnswer)
	{
		return String.valueOf(MiniJson.object(pAnswer.get("error")).get("code"));
	}
}
