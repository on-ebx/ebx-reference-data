package com.on.ebx.refdata.rest;

import java.util.Date;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.ext.Provider;

import com.on.ebx.refdata.core.Usage;
import com.orchestranetworks.service.Session;

/**
 * Measures every call to {@code /rest/v1}: who (the EBX login the resource authenticated, and the optional
 * {@code X-RefHub-Consumer} application name), which endpoint (the path with its parameters named, e.g.
 * {@code crosswalk/resolve/{domain}/{code}}), about which reference data (the {@code domain}, {@code table}, {@code type}
 * or {@code id} parameter), the HTTP status and the time taken. The MCP server records its tools itself
 * ({@link RefDataMcpEndpoint}). Nothing of the request body or the answer is kept.
 */
@Provider
public final class UsageFilter implements ContainerRequestFilter, ContainerResponseFilter
{
	static final String STARTED = "refhub.usage.started";
	static final String USER = "refhub.usage.user";
	public static final String HEADER = "X-RefHub-Consumer";
	static final String[] TARGET_PARAMETERS = { "domain", "table", "type" };

	@Context
	private HttpServletRequest request;

	/** Called by the resources once the caller is authenticated: the login to count the call for. */
	static void caller(final HttpServletRequest pRequest, final Session pSession)
	{
		if (pRequest != null && pSession != null && pSession.getUserReference() != null)
		{
			pRequest.setAttribute(UsageFilter.USER, pSession.getUserReference().getUserId());
		}
	}

	@Override
	public void filter(final ContainerRequestContext pRequest)
	{
		pRequest.setProperty(UsageFilter.STARTED, Long.valueOf(System.nanoTime()));
	}

	@Override
	public void filter(final ContainerRequestContext pRequest, final ContainerResponseContext pResponse)
	{
		try
		{
			final String path = pRequest.getUriInfo().getPath();
			final String clean = path.startsWith("/") ? path.substring(1) : path;
			if (!clean.startsWith("v1/") || clean.startsWith("v1/openapi.json") || !Usage.enabled())
			{
				return;
			}
			final Object started = pRequest.getProperty(UsageFilter.STARTED);
			final int ms = started instanceof Long ? (int) ((System.nanoTime() - ((Long) started).longValue()) / 1000000L) : 0;
			final MultivaluedMap<String, String> parameters = pRequest.getUriInfo().getPathParameters();
			final String application = pRequest.getHeaderString(UsageFilter.HEADER);
			final Object user = this.request == null ? null : this.request.getAttribute(UsageFilter.USER);
			Usage.record(new Usage.Event(new Date(), user == null ? null : user.toString(), application,
				Usage.PAGE_APPLICATION.equals(application) ? Usage.CHANNEL_PAGE : Usage.CHANNEL_REST,
				UsageFilter.operation(pRequest.getMethod(), clean.substring(3), parameters), UsageFilter.target(clean.substring(3), parameters), pResponse.getStatus(), ms));
		}
		catch (final RuntimeException ex)
		{
			// measuring never breaks the answer
		}
	}

	/** The endpoint with its parameters named: GET crosswalk/resolve/{domain}/{code}. */
	static String operation(final String pMethod, final String pPath, final Map<String, List<String>> pParameters)
	{
		String path = pPath;
		for (final Map.Entry<String, List<String>> parameter : pParameters.entrySet())
		{
			for (final String value : parameter.getValue())
			{
				if (value != null && !value.isEmpty())
				{
					path = UsageFilter.replaceSegment(path, value, "{" + parameter.getKey() + "}");
				}
			}
		}
		return ("GET".equals(pMethod) ? "" : pMethod + " ") + path;
	}

	static String replaceSegment(final String pPath, final String pValue, final String pName)
	{
		final String[] segments = pPath.split("/", -1);
		for (int i = 0; i < segments.length; i++)
		{
			if (segments[i].equals(pValue))
			{
				segments[i] = pName;
				return String.join("/", segments);
			}
		}
		return pPath;
	}

	/** The reference data the call is about: the first of domain, table, type, or the source of sources/{id}. */
	static String target(final String pPath, final Map<String, List<String>> pParameters)
	{
		if (pPath.startsWith("sources/") && pParameters.get("id") != null && !pParameters.get("id").isEmpty())
		{
			return "source:" + pParameters.get("id").get(0);
		}
		for (final String name : UsageFilter.TARGET_PARAMETERS)
		{
			final List<String> values = pParameters.get(name);
			if (values != null && !values.isEmpty() && values.get(0) != null && !values.get(0).isEmpty())
			{
				return values.get(0);
			}
		}
		return null;
	}
}
