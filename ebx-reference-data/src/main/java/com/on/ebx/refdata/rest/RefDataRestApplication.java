package com.on.ebx.refdata.rest;

import jakarta.ws.rs.ApplicationPath;

import com.orchestranetworks.rest.RESTApplicationAbstract;

/**
 * REST API and MCP server of the Reference Data Hub on the EBX REST Toolkit (EBX authentication: HTTP Basic, token,
 * session, SSO). Mounted under the module: {@code /ebx-reference-data/rest/v1/...} and {@code /ebx-reference-data/rest/mcp}.
 */
@ApplicationPath("/rest")
public final class RefDataRestApplication extends RESTApplicationAbstract
{
	public RefDataRestApplication()
	{
		super(pConfigurator -> {
			pConfigurator.register(RefDataResource.class);
			pConfigurator.register(CrosswalkResource.class);
			pConfigurator.register(RegistrationResource.class);
			pConfigurator.register(RefDataMcpEndpoint.class);
			pConfigurator.register(CsrfGuard.class);
			pConfigurator.register(SecurityHeaders.class);
			pConfigurator.register(UsageFilter.class);
		});
	}
}
