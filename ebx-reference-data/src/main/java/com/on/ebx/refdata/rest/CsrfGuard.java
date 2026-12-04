package com.on.ebx.refdata.rest;

import java.net.URI;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;

/**
 * Cross-site request forgery guard. EBX accepts its session cookie on these routes, so a page of another site could
 * make a signed-in user's browser post a refresh. A state-changing request (POST, PUT, PATCH, DELETE) is accepted only
 * when something shows it was not forged:
 * <ul>
 * <li>an {@code X-Requested-With} header (a page of another site cannot add it without a CORS pre-flight, which EBX does
 * not grant; the hub page sends it);</li>
 * <li>an {@code Origin} (failing that, a {@code Referer}) naming the host and port the browser sent the request to (its
 * {@code Host} header, or {@code X-Forwarded-Host} behind a proxy), or one listed in {@code -Debx.refdata.allowedOrigins}
 * (comma-separated {@code scheme://host:port});</li>
 * <li>an {@code Authorization} header on a request that names no origin (a program or an MCP client, not a browser).
 * With an origin of another site it is refused all the same, because a browser replays cached Basic credentials.</li>
 * </ul>
 * Safe methods (GET, HEAD, OPTIONS) are not affected. Same rules as the other ON EBX accelerators.
 */
@Provider
public final class CsrfGuard implements ContainerRequestFilter
{
	@Override
	public void filter(final ContainerRequestContext pContext)
	{
		final java.util.List<String> selves = new java.util.ArrayList<String>();
		final URI requestUri = pContext.getUriInfo().getRequestUri();
		final String scheme = requestUri == null || requestUri.getScheme() == null ? "http" : requestUri.getScheme();
		selves.add(CsrfGuard.originOf(requestUri == null ? null : requestUri.toString()));
		selves.add(CsrfGuard.hostOrigin(scheme, pContext.getHeaderString("Host")));
		final String forwardedProto = pContext.getHeaderString("X-Forwarded-Proto");
		selves.add(CsrfGuard.hostOrigin(forwardedProto == null ? scheme : forwardedProto.split(",")[0].trim(), pContext.getHeaderString("X-Forwarded-Host")));
		for (final String allowed : System.getProperty("ebx.refdata.allowedOrigins", "").split(","))
		{
			selves.add(CsrfGuard.originOf(allowed));
		}
		final String refusal = CsrfGuard.refusal(pContext.getMethod(), selves, pContext.getHeaderString("Authorization"),
			pContext.getHeaderString("X-Requested-With"), pContext.getHeaderString("Origin"), pContext.getHeaderString("Referer"));
		if (refusal != null)
		{
			pContext.abortWith(Response.status(403).type(MediaType.APPLICATION_JSON).entity("{\"error\":\"" + refusal + "\"}").build());
		}
	}

	/** Null when the request is accepted, else the reason. Pure function (unit-tested). */
	static String refusal(final String pMethod, final java.util.List<String> pSelves, final String pAuthorization, final String pRequestedWith, final String pOrigin,
		final String pReferer)
	{
		final String method = pMethod == null ? "" : pMethod.toUpperCase(java.util.Locale.ROOT);
		if ("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method))
		{
			return null;
		}
		final String origin = CsrfGuard.originOf(pOrigin != null && !pOrigin.isEmpty() && !"null".equals(pOrigin) ? pOrigin : pReferer);
		if (origin != null)
		{
			for (final String self : pSelves)
			{
				if (origin.equalsIgnoreCase(self))
				{
					return null;
				}
			}
			return "Cross-site request refused";
		}
		if ("null".equals(pOrigin))
		{
			return "Cross-site request refused";
		}
		if (pRequestedWith != null && !pRequestedWith.isEmpty())
		{
			return null;
		}
		if (pAuthorization != null && !pAuthorization.isEmpty())
		{
			return null;
		}
		return "Add an X-Requested-With header (browsers) or an Authorization header (programs)";
	}

	/** scheme://host:port from a Host header value ({@code host[:port]}, first one when a proxy lists several), or null. */
	static String hostOrigin(final String pScheme, final String pHost)
	{
		if (pHost == null || pHost.trim().isEmpty() || pScheme == null || !pScheme.matches("(?i)https?"))
		{
			return null;
		}
		final String host = pHost.split(",")[0].trim();
		return host.matches("[A-Za-z0-9.\\-]+(:\\d{1,5})?|\\[[0-9A-Fa-f:.]+\\](:\\d{1,5})?") ? CsrfGuard.originOf(pScheme + "://" + host) : null;
	}

	/** scheme://host:port of a URL with the default port made explicit, or null. */
	static String originOf(final String pUrl)
	{
		if (pUrl == null || pUrl.isEmpty())
		{
			return null;
		}
		try
		{
			final URI uri = URI.create(pUrl.trim());
			if (uri.getScheme() == null || uri.getHost() == null)
			{
				return null;
			}
			final int port = uri.getPort() > 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
			return uri.getScheme().toLowerCase(java.util.Locale.ROOT) + "://" + uri.getHost().toLowerCase(java.util.Locale.ROOT) + ":" + port;
		}
		catch (final IllegalArgumentException ex)
		{
			return null;
		}
	}
}
