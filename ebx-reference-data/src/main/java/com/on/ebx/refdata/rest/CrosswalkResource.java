package com.on.ebx.refdata.rest;

import java.util.List;
import java.util.Map;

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

import com.on.ebx.refdata.core.MiniJson;
import com.on.ebx.refdata.core.RefDataService;
import com.on.ebx.refdata.crosswalk.Crosswalk;
import com.orchestranetworks.rest.inject.SessionContext;

/**
 * REST API of the Reference Data Crosswalk, {@code /ebx-reference-data/rest/v1/crosswalk}: overview and coverage, the
 * values of a domain, loading an application's codes (posted, or through its connector), matching, the review queue and
 * a steward's decisions, and the answers applications use: resolve, translate, lineage, export, publish. {@code ds}
 * selects another dataspace of the hub, e.g. a change request's child dataspace while its review is open.
 */
@Path("/v1/crosswalk")
@Produces(MediaType.APPLICATION_JSON)
public final class CrosswalkResource
{
	private final SessionContext sessionContext;
	private final jakarta.servlet.http.HttpServletRequest request;

	public CrosswalkResource(@Context final SessionContext pSessionContext, @Context final jakarta.servlet.http.HttpServletRequest pRequest)
	{
		this.sessionContext = pSessionContext;
		this.request = pRequest;
	}

	private RefDataService service(final String pDs, final String pDataset)
	{
		UsageFilter.caller(this.request, this.sessionContext.getSession());
		return new RefDataService(this.sessionContext.getRepository(), this.sessionContext.getSession(), this.sessionContext.getLocale(), pDs, pDataset);
	}

	private Crosswalk crosswalk(final String pDs, final String pDataset)
	{
		return this.service(pDs, pDataset).crosswalk();
	}

	static Map<String, Object> body(final java.io.InputStream pBody, final int pMax)
	{
		try
		{
			final byte[] bytes = RefDataMcpEndpoint.readBounded(pBody, pMax);
			if (bytes == null)
			{
				throw new com.on.ebx.refdata.core.HubData.Refused(413, "Request larger than " + (pMax / 1024) + " KB");
			}
			if (bytes.length == 0)
			{
				return new java.util.LinkedHashMap<String, Object>();
			}
			return MiniJson.object(MiniJson.parse(new String(bytes, "UTF-8")));
		}
		catch (final java.io.IOException | IllegalArgumentException ex)
		{
			throw new com.on.ebx.refdata.core.HubData.Refused(400, "The body must be a JSON object");
		}
	}

	/** Totals, categories and one page of reference domains (filter by category and text). */
	@GET
	public Response overview(@QueryParam("category") final String pCategory, @QueryParam("q") final String pText,
		@QueryParam("offset") @DefaultValue("0") final int pOffset, @QueryParam("limit") @DefaultValue("25") final int pLimit,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).overview(pCategory, pText, pOffset, pLimit));
	}

	@GET
	@Path("/queue")
	public Response queue(@QueryParam("domain") final String pDomain, @QueryParam("limit") @DefaultValue("100") final int pLimit,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset, @QueryParam("lang") final String pLang)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).language(pLang).queue(pDomain, pLimit));
	}

	@GET
	@Path("/domains/{domain}")
	public Response values(@PathParam("domain") final String pDomain, @QueryParam("status") final String pStatus, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset, @QueryParam("lang") final String pLang)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).language(pLang).values(pDomain, pStatus));
	}

	/** Synchronises a hub-backed reference domain from its hub table. */
	@POST
	@Path("/domains/{domain}/sync")
	public Response sync(@PathParam("domain") final String pDomain, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).syncHub(pDomain));
	}

	/** A reference list as it is distributed: values with labels, synonyms, origin, status and response attributes. */
	@GET
	@Path("/domains/{domain}/list")
	public Response listing(@PathParam("domain") final String pDomain, @QueryParam("retired") @DefaultValue("false") final boolean pRetired,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset, @QueryParam("lang") final String pLang)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).language(pLang).listing(pDomain, pRetired));
	}

	/** Sends a reference list to any target: a write operation of any connector. Checked by the catalog's quality gate; dryRun only builds it. */
	@POST
	@Path("/domains/{domain}/distribute")
	public Response distribute(@PathParam("domain") final String pDomain, @QueryParam("connector") final String pConnector,
		@QueryParam("operation") final String pOperation, @QueryParam("retired") @DefaultValue("false") final boolean pRetired,
		@QueryParam("dryRun") @DefaultValue("true") final boolean pDryRun, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset,
		@QueryParam("lang") final String pLang)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).language(pLang).distribute(pDomain, pConnector, pOperation, pRetired, pDryRun));
	}

	/** Loads an application's codes. Body: {"values": [{"code": "USA", "label": "United States"}…], "propose": true}. */
	@POST
	@Path("/domains/{domain}/load")
	@Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response load(@PathParam("domain") final String pDomain, final java.io.InputStream pBody, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> {
			final Map<String, Object> body = CrosswalkResource.body(pBody, 2 * 1024 * 1024);
			final Object values = body.get("values");
			return this.crosswalk(pDs, pDataset).load(pDomain, values instanceof List ? MiniJson.array(values) : null, MiniJson.bool(body, "propose", true));
		});
	}

	/** Loads an application's codes through its connector's inbound mapping, then matches them. */
	@POST
	@Path("/domains/{domain}/connector")
	public Response loadFromConnector(@PathParam("domain") final String pDomain, @QueryParam("dryRun") @DefaultValue("false") final boolean pDryRun,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).loadFromConnector(pDomain, pDryRun));
	}

	@POST
	@Path("/domains/{domain}/propose")
	public Response propose(@PathParam("domain") final String pDomain, @QueryParam("rematch") @DefaultValue("false") final boolean pRematch,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).propose(pDomain, pRematch));
	}

	/** A steward's decision. Body: {"code": "FRAN", "decision": "approve|map|reject|reset", "value": "FR", "note": "..."}. */
	@POST
	@Path("/domains/{domain}/decide")
	@Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response decide(@PathParam("domain") final String pDomain, final java.io.InputStream pBody, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> {
			final Map<String, Object> body = CrosswalkResource.body(pBody, 16 * 1024);
			return this.crosswalk(pDs, pDataset).decide(pDomain, MiniJson.text(body, "code"), MiniJson.text(body, "decision"), MiniJson.text(body, "value"),
				MiniJson.text(body, "note"));
		});
	}

	/** Starts a change request to review the domain's pending proposals (for those who may not write the master). Body: {"reason": "..."}. */
	@POST
	@Path("/domains/{domain}/review")
	@Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response review(@PathParam("domain") final String pDomain, final java.io.InputStream pBody, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		final Response response = RefDataResource.answer(() -> {
			final Map<String, Object> body = CrosswalkResource.body(pBody, 16 * 1024);
			return this.service(pDs, pDataset).requestReview(pDomain, MiniJson.text(body, "reason"), "/ebx/");
		});
		return response.getStatus() == 200 ? Response.status(201).entity(response.getEntity()).build() : response;
	}

	@GET
	@Path("/resolve/{domain}/{code}")
	public Response resolve(@PathParam("domain") final String pDomain, @PathParam("code") final String pCode, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset, @QueryParam("lang") final String pLang)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).language(pLang).resolve(pDomain, pCode));
	}

	@GET
	@Path("/translate")
	public Response translate(@QueryParam("from") final String pFrom, @QueryParam("code") final String pCode, @QueryParam("to") final String pTo,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset, @QueryParam("lang") final String pLang)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).language(pLang).translate(pFrom, pCode, pTo));
	}

	@GET
	@Path("/lineage/{domain}/{code}")
	public Response lineage(@PathParam("domain") final String pDomain, @PathParam("code") final String pCode, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset, @QueryParam("lang") final String pLang)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).language(pLang).lineage(pDomain, pCode));
	}

	@GET
	@Path("/export/{domain}")
	public Response export(@PathParam("domain") final String pDomain, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset, @QueryParam("lang") final String pLang)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).language(pLang).export(pDomain));
	}

	/** Sends the approved crosswalk to the application through its connector; dryRun (default true) only builds the document. */
	@POST
	@Path("/domains/{domain}/publish")
	public Response publish(@PathParam("domain") final String pDomain, @QueryParam("dryRun") @DefaultValue("true") final boolean pDryRun,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).publish(pDomain, pDryRun));
	}

	/** Adds a value to a Local or Hybrid domain; without a code, the domain's code pattern gives one. Body: {"label", "code"?, "parentCode"?, "synonyms"?}. */
	@POST
	@Path("/domains/{domain}/values")
	@Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response addValue(@PathParam("domain") final String pDomain, final java.io.InputStream pBody, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> {
			final Map<String, Object> body = CrosswalkResource.body(pBody, 16 * 1024);
			return this.crosswalk(pDs, pDataset).addValue(pDomain, MiniJson.text(body, "code"), MiniJson.text(body, "label"), MiniJson.text(body, "parentCode"),
				MiniJson.text(body, "synonyms"));
		});
	}

	/** A hierarchy of the domain: the default one (each value's parent) or an alternative one; at: a snapshot, to see it as it was. */
	@GET
	@Path("/domains/{domain}/hierarchy")
	public Response hierarchy(@PathParam("domain") final String pDomain, @QueryParam("hierarchy") final String pHierarchy, @QueryParam("at") final String pAt,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).hierarchy(pDomain, pHierarchy == null || pHierarchy.isEmpty() || "default".equals(pHierarchy) ? null : pHierarchy,
			pAt == null || pAt.isEmpty() ? null : pAt));
	}

	/** Creates an alternative hierarchy. Body: {"id", "label", "description"?}. */
	@POST
	@Path("/domains/{domain}/hierarchies")
	@Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response createHierarchy(@PathParam("domain") final String pDomain, final java.io.InputStream pBody, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> {
			final Map<String, Object> body = CrosswalkResource.body(pBody, 16 * 1024);
			return this.crosswalk(pDs, pDataset).createHierarchy(pDomain, MiniJson.text(body, "id"), MiniJson.text(body, "label"), MiniJson.text(body, "description"));
		});
	}

	/** Moves a node. Body: {"code", "parent" (null: top), "hierarchy"? (default: the values' own), "label"? (a grouping node), "order"?}. */
	@POST
	@Path("/domains/{domain}/hierarchy/move")
	@Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response move(@PathParam("domain") final String pDomain, final java.io.InputStream pBody, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> {
			final Map<String, Object> body = CrosswalkResource.body(pBody, 16 * 1024);
			final String h = MiniJson.text(body, "hierarchy");
			final Object order = body.get("order");
			return this.crosswalk(pDs, pDataset).move(pDomain, h == null || h.isEmpty() || "default".equals(h) ? null : h, MiniJson.text(body, "code"),
				MiniJson.text(body, "parent"), MiniJson.text(body, "label"), order instanceof Number ? Integer.valueOf(((Number) order).intValue()) : null);
		});
	}

	/** The snapshots of the hub's dataspace, for point-in-time views. */
	@GET
	@Path("/snapshots")
	public Response snapshots(@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.crosswalk(pDs, pDataset).snapshots());
	}
}
