package com.on.ebx.refdata.rest;

import java.util.Map;

import com.on.ebx.refdata.core.RefDataService;
import com.orchestranetworks.rest.inject.SessionContext;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/**
 * Governed registration of new reference data and the hub's publication to the Data Catalog:
 * {@code /ebx-reference-data/rest/v1/registrations} (submit, list, read, decide) and {@code /v1/catalog} (status, sync).
 * Same rules as the MCP tools refdata_register_domain, refdata_list_registrations, refdata_decide_registration,
 * refdata_catalog_status and refdata_catalog_sync.
 */
@Path("/v1")
@Produces(MediaType.APPLICATION_JSON)
public final class RegistrationResource
{
	private final SessionContext sessionContext;
	private final HttpServletRequest request;

	public RegistrationResource(@Context final SessionContext pSessionContext, @Context final HttpServletRequest pRequest)
	{
		this.sessionContext = pSessionContext;
		this.request = pRequest;
	}

	private RefDataService service(final String pDs, final String pDataset)
	{
		UsageFilter.caller(this.request, this.sessionContext.getSession());
		return new RefDataService(this.sessionContext.getRepository(), this.sessionContext.getSession(), this.sessionContext.getLocale(), pDs, pDataset);
	}

	/**
	 * Submits a new reference domain. Body: {domainId, label, scope: Global|Hybrid|Local, description, category, standard,
	 * publisher, sourceUrl, hubTable, hubCodeField, hubLabelField, hubAltFields, languages, owner, sensitive, initialValues, reason,
	 * channel: "Hub page"|"REST API"}. initialValues: lines code|label|synonyms, or [{code, label, synonyms}].
	 */
	@POST
	@Path("/registrations")
	@Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response submit(final java.io.InputStream pBody, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		final Response response = RefDataResource.answer(() -> {
			final Map<String, Object> body = CrosswalkResource.body(pBody, 512 * 1024);
			final String channel = "Hub page".equals(com.on.ebx.refdata.core.MiniJson.text(body, "channel")) ? "Hub page" : "REST API";
			return this.service(pDs, pDataset).registerDomain(body, channel);
		});
		return response.getStatus() == 200 ? Response.status(201).entity(response.getEntity()).build() : response;
	}

	@GET
	@Path("/registrations")
	public Response list(@QueryParam("status") final String pStatus, @QueryParam("limit") @DefaultValue("50") final int pLimit,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).registrations(pStatus, pLimit));
	}

	@GET
	@Path("/registrations/{id}")
	public Response get(@PathParam("id") final String pId, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).registration(pId));
	}

	/** A steward's decision. Body: {"decision": "approve|reject", "note": "..."} (a note is required to reject). */
	@POST
	@Path("/registrations/{id}/decision")
	@Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response decide(@PathParam("id") final String pId, final java.io.InputStream pBody, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> {
			final Map<String, Object> body = CrosswalkResource.body(pBody, 16 * 1024);
			return this.service(pDs, pDataset).decideRegistration(pId, com.on.ebx.refdata.core.MiniJson.text(body, "decision"),
				com.on.ebx.refdata.core.MiniJson.text(body, "note"));
		});
	}

	@GET
	@Path("/catalog")
	public Response catalog(@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).catalogStatus());
	}

	/** The catalog's pipeline gate for one hub table (PASS, WARN, BLOCK, NONE), read with the caller's permissions. */
	@GET
	@Path("/catalog/gate/{table}")
	public Response gate(@PathParam("table") final String pTable, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).catalogGate(pTable));
	}

	/** Publishes the hub to the Data Catalog (stewards): assets and glossary terms. dryRun=true counts only. */
	@POST
	@Path("/catalog/sync")
	public Response catalogSync(@QueryParam("dryRun") @DefaultValue("false") final boolean pDryRun, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		final String base = this.request.getScheme() + "://" + this.request.getServerName() + ":" + this.request.getServerPort();
		return RefDataResource.answer(() -> this.service(pDs, pDataset).catalogSync(pDryRun, base));
	}

	/** Reads a subscription's feed without writing anything: what Submit will check (0 errors). Body: {"feed": "RefHub: ..."}. */
	@POST
	@Path("/registrations/simulate")
	@jakarta.ws.rs.Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response simulate(final java.io.InputStream pBody, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> {
			this.service(pDs, pDataset);
			final Map<String, Object> body = CrosswalkResource.body(pBody, 16 * 1024);
			return com.on.ebx.refdata.crosswalk.Registrations.simulate(this.sessionContext.getSession(), com.on.ebx.refdata.core.MiniJson.text(body, "feed"));
		});
	}
}
