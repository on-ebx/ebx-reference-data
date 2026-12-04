package com.on.ebx.refdata.rest;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.ext.Provider;

/** Response headers of every API answer: no caching of reference data answers by intermediaries, no MIME sniffing, no framing. */
@Provider
public final class SecurityHeaders implements ContainerResponseFilter
{
	@Override
	public void filter(final ContainerRequestContext pRequest, final ContainerResponseContext pResponse)
	{
		pResponse.getHeaders().putSingle("X-Content-Type-Options", "nosniff");
		pResponse.getHeaders().putSingle("Cache-Control", "no-store");
		pResponse.getHeaders().putSingle("X-Frame-Options", "DENY");
		pResponse.getHeaders().putSingle("Referrer-Policy", "no-referrer");
		pResponse.getHeaders().putSingle("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
	}
}
