package com.on.ebx.refdata.rest;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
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

import com.on.ebx.refdata.RefDataVersion;
import com.on.ebx.refdata.core.HubData;
import com.on.ebx.refdata.core.JsonOut;
import com.on.ebx.refdata.core.MiniJson;
import com.on.ebx.refdata.core.RefDataService;
import com.on.ebx.refdata.core.RefreshJobs;
import com.orchestranetworks.rest.inject.SessionContext;
import com.orchestranetworks.service.LoggingCategory;

/**
 * REST API v1 of the Reference Data Hub, {@code /ebx-reference-data/rest/v1}. Authenticated like any EBX REST call;
 * every answer is JSON and every read applies the caller's EBX permissions. {@code ds} and {@code dataset} select a hub
 * other than ReferenceData/ReferenceDataHub. The contract is in {@code GET /v1/openapi.json}.
 */
@Path("/v1")
@Produces(MediaType.APPLICATION_JSON)
public final class RefDataResource
{
	/** The EBX kernel log, looked up on first use (keeps the class loadable without a running EBX, for the offline tests). */
	static LoggingCategory log()
	{
		return LoggingCategory.getKernel();
	}

	private final SessionContext sessionContext;
	private final HttpServletRequest request;
	private final ServletContext servletContext;

	public RefDataResource(@Context final SessionContext pSessionContext, @Context final HttpServletRequest pRequest,
		@Context final ServletContext pServletContext)
	{
		this.sessionContext = pSessionContext;
		this.request = pRequest;
		this.servletContext = pServletContext;
	}

	private RefDataService service(final String pDataspace, final String pDataset)
	{
		UsageFilter.caller(this.request, this.sessionContext.getSession());
		return new RefDataService(this.sessionContext.getRepository(), this.sessionContext.getSession(), this.sessionContext.getLocale(), pDataspace,
			pDataset);
	}

	/** Runs an operation: the answer as JSON, a refusal with its status, anything else as a 500 without details. */
	static Response answer(final Supplier<Object> pOperation)
	{
		try
		{
			return Response.ok(JsonOut.write(pOperation.get())).build();
		}
		catch (final HubData.Refused ex)
		{
			return RefDataResource.error(ex.status, ex.getMessage());
		}
		catch (final jakarta.ws.rs.WebApplicationException ex)
		{
			throw ex;
		}
		catch (final RuntimeException ex)
		{
			RefDataResource.log().error("[refdata] REST operation failed", ex);
			return RefDataResource.error(500, "Internal error; see the EBX log");
		}
	}

	static Response error(final int pStatus, final String pMessage)
	{
		final Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("error", pMessage);
		body.put("status", Integer.valueOf(pStatus));
		final Response.ResponseBuilder builder = Response.status(pStatus).entity(JsonOut.write(body));
		if (pStatus == 401)
		{
			builder.header("WWW-Authenticate", "Basic realm=\"EBX\"");
		}
		return builder.build();
	}

	// ---------------------------------------------------------------- endpoints

	@GET
	@Path("/status")
	public Response status(@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).status());
	}

	@GET
	@Path("/sources")
	public Response sources(@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).sources());
	}

	@GET
	@Path("/sources/{id}")
	public Response source(@PathParam("id") final String pId, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).source(pId));
	}

	/** Starts a refresh job: 202 with the job; poll {@code GET /v1/jobs/{jobId}}. {@code dryRun} defaults to true. */
	@POST
	@Path("/sources/{id}/refresh")
	public Response refresh(@PathParam("id") final String pId, @QueryParam("dryRun") @DefaultValue("true") final boolean pDryRun,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		final Response response = RefDataResource.answer(() -> this.service(pDs, pDataset).refresh(pId, pDryRun, this.credentials(), this.localBase(),
			this.seedKeys(pId)));
		return response.getStatus() == 200 ? Response.status(202).entity(response.getEntity()).build() : response;
	}

	// ---------------------------------------------------------------- governance

	@GET
	@Path("/whereused/{table}/{key}")
	public Response whereUsed(@PathParam("table") final String pTable, @PathParam("key") final String pKey, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).whereUsed(pTable, pKey));
	}

	/**
	 * Starts a change request. Body: {"action": "create|edit|retire|delete", "table": "Country", "key": "FR", "reason": "..."}.
	 * 201 with {processInstance, workItem, url}: the url opens the first work item (already allocated to the caller).
	 */
	@POST
	@Path("/changes")
	@jakarta.ws.rs.Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response requestChange(final java.io.InputStream pBody, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		final Map<String, Object> body;
		try
		{
			final byte[] bytes = RefDataMcpEndpoint.readBounded(pBody, 16 * 1024);
			if (bytes == null)
			{
				return RefDataResource.error(413, "Request larger than 16 KB");
			}
			body = MiniJson.object(MiniJson.parse(new String(bytes, "UTF-8")));
		}
		catch (final java.io.IOException | IllegalArgumentException ex)
		{
			return RefDataResource.error(400, "The body must be a JSON object");
		}
		final Response response = RefDataResource.answer(() -> this.service(pDs, pDataset).requestChange(MiniJson.text(body, "action"),
			MiniJson.text(body, "table"), MiniJson.text(body, "key"), MiniJson.text(body, "reason"), "/ebx/"));
		return response.getStatus() == 200 ? Response.status(201).entity(response.getEntity()).build() : response;
	}

	@GET
	@Path("/governance")
	public Response governance()
	{
		return RefDataResource.answer(() -> this.service(null, null).governance());
	}

	/** Creates the steward and requester roles (administrators only). */
	@POST
	@Path("/governance/setup")
	public Response governanceInstall()
	{
		return RefDataResource.answer(() -> this.service(null, null).governanceInstall());
	}

	/** Retires the records whose end of validity has passed (stewards); dryRun=true (default) only lists them. */
	@POST
	@Path("/governance/expire")
	public Response governanceExpire(@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset,
		@QueryParam("dryRun") @DefaultValue("true") final boolean pDryRun)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).governanceExpire(pDryRun));
	}

	/** Adds the NAICS 2017 and 2022 editions and the 2002-2022 crosswalk datasets when missing (administrators). */
	@POST
	@Path("/setup/naics-editions")
	public Response naicsEditions()
	{
		return RefDataResource.answer(() -> com.on.ebx.refdata.NaicsEditions.install(this.sessionContext.getRepository(), this.sessionContext.getSession()));
	}

	/** Recreates the hub's perspective from the packaged definition, with every icon (administrators; replaces changes made in EBX). */
	@POST
	@Path("/setup/perspective")
	public Response recreatePerspective()
	{
		return RefDataResource.answer(() -> com.on.ebx.refdata.PerspectiveInstaller.recreate(this.sessionContext.getRepository(), this.sessionContext.getSession(),
			com.orchestranetworks.service.LoggingCategory.getKernel()));
	}

	@GET
	@Path("/jobs")
	public Response jobs()
	{
		return RefDataResource.answer(() -> this.service(null, null).jobs());
	}

	@GET
	@Path("/jobs/{jobId}")
	public Response job(@PathParam("jobId") final String pJobId)
	{
		return RefDataResource.answer(() -> this.service(null, null).job(pJobId));
	}

	@GET
	@Path("/tables")
	public Response tables(@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).tables());
	}

	/** One page of a table, optionally filtered by text; {@code after} is the {@code next} cursor of the previous page. */
	@GET
	@Path("/tables/{table}/records")
	public Response records(@PathParam("table") final String pTable, @QueryParam("q") final String pText, @QueryParam("after") final String pAfter,
		@QueryParam("limit") final Integer pLimit, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).records(pTable, pText, pAfter, pLimit));
	}

	@GET
	@Path("/tables/{table}/records/{key}")
	public Response record(@PathParam("table") final String pTable, @PathParam("key") final String pKey, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).record(pTable, pKey));
	}

	@GET
	@Path("/lookup/{type}/{code}")
	public Response lookup(@PathParam("type") final String pType, @PathParam("code") final String pCode, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).lookup(pType, pCode));
	}

	@GET
	@Path("/validate/{type}")
	public Response validate(@PathParam("type") final String pType, @QueryParam("value") final String pValue, @QueryParam("ds") final String pDs,
		@QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).validate(pType, pValue));
	}

	@GET
	@Path("/hierarchy/{table}/{key}")
	public Response hierarchy(@PathParam("table") final String pTable, @PathParam("key") final String pKey, @QueryParam("children") final Integer pChildren,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).hierarchy(pTable, pKey, pChildren));
	}

	@GET
	@Path("/taxonomy")
	public Response taxonomy(@QueryParam("ontologyDataspace") final String pOds, @QueryParam("ontologyDataset") final String pOdset,
		@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).taxonomy(pOds, pOdset));
	}

	@POST
	@Path("/taxonomy/sync")
	@jakarta.ws.rs.Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response taxonomySync(final java.io.InputStream pBody, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		final Map<String, Object> body;
		try
		{
			final byte[] bytes = RefDataMcpEndpoint.readBounded(pBody, 16 * 1024);
			if (bytes == null)
			{
				return RefDataResource.error(413, "Request larger than 16 KB");
			}
			body = bytes.length == 0 ? new java.util.HashMap<String, Object>() : MiniJson.object(MiniJson.parse(new String(bytes, "UTF-8")));
		}
		catch (final java.io.IOException | IllegalArgumentException ex)
		{
			return RefDataResource.error(400, "The body must be a JSON object");
		}
		final java.util.List<String> domains = new java.util.ArrayList<String>();
		if (body.get("domains") instanceof java.util.List)
		{
			for (final Object o : (java.util.List<?>) body.get("domains"))
			{
				domains.add(o == null ? null : o.toString());
			}
		}
		final boolean dryRun = !Boolean.FALSE.equals(body.get("dryRun"));
		return RefDataResource.answer(() -> this.service(pDs, pDataset).taxonomySync(domains, MiniJson.text(body, "ontologyDataspace"),
			MiniJson.text(body, "ontologyDataset"), dryRun));
	}

	@GET
	@Path("/tree/{table}")
	public Response tree(@PathParam("table") final String pTable, @QueryParam("root") final String pRoot, @QueryParam("depth") final Integer pDepth,
		@QueryParam("q") final String pQuery, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).tree(pTable, pRoot, pDepth, pQuery));
	}

	@GET
	@Path("/fx/convert")
	public Response convert(@QueryParam("from") final String pFrom, @QueryParam("to") final String pTo, @QueryParam("amount") final String pAmount,
		@QueryParam("date") final String pDate, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).convert(pFrom, pTo, pAmount, pDate));
	}

	@GET
	@Path("/gs1/parse")
	public Response gs1(@QueryParam("data") final String pData, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).gs1(pData));
	}

	/** The OpenAPI 3 description of this API (authenticated like every route of the EBX REST Toolkit). */
	@GET
	@Path("/usage")
	public Response usage(@QueryParam("days") @DefaultValue("30") final int pDays, @QueryParam("by") @DefaultValue("target") final String pBy,
		@QueryParam("top") @DefaultValue("20") final int pTop, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).usage(pDays, pBy, pTop));
	}

	@POST
	@Path("/setup/insight/install")
	public Response insightInstall(@QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		return RefDataResource.answer(() -> this.service(pDs, pDataset).insightInstall());
	}

	@POST
	@Path("/setup/insight/run")
	@jakarta.ws.rs.Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response insightRun(final java.io.InputStream pBody, @QueryParam("ds") final String pDs, @QueryParam("dataset") final String pDataset)
	{
		final Map<String, Object> body;
		try
		{
			final byte[] bytes = RefDataMcpEndpoint.readBounded(pBody, 16 * 1024);
			if (bytes == null)
			{
				return RefDataResource.error(413, "Request larger than 16 KB");
			}
			body = MiniJson.object(MiniJson.parse(new String(bytes, "UTF-8")));
		}
		catch (final java.io.IOException | IllegalArgumentException ex)
		{
			return RefDataResource.error(400, "The body must be a JSON object");
		}
		final java.util.List<String> ids = new java.util.ArrayList<String>();
		final Object list = body.get("indicators");
		if (list instanceof java.util.List)
		{
			for (final Object o : (java.util.List<?>) list)
			{
				ids.add(o == null ? null : o.toString());
			}
		}
		return RefDataResource.answer(() -> this.service(pDs, pDataset).insightRun(ids));
	}

	@GET
	@Path("/openapi.json")
	public Response openapi()
	{
		try (InputStream input = RefDataResource.class.getResourceAsStream("/com/on/ebx/refdata/openapi.json"))
		{
			if (input == null)
			{
				return RefDataResource.error(404, "No OpenAPI description in this build");
			}
			return Response.ok(new String(RefDataResource.readAll(input), "UTF-8").replaceFirst("\"version\": \"[^\"]*\"", "\"version\": \"" + RefDataVersion.VERSION.replaceAll("[^0-9A-Za-z.+-]", "") + "\"")).build();
		}
		catch (final java.io.IOException ex)
		{
			return RefDataResource.error(500, "OpenAPI description unreadable");
		}
	}

	// ---------------------------------------------------------------- helpers

	/** The caller's credentials, forwarded to the connector accelerator by a refresh job (never logged, never stored). */
	RefreshJobs.Credentials credentials()
	{
		// The REST Toolkit masks the Authorization header it authenticated (a resource sees a placeholder), so a job
		// runs with the caller's Session through the connector accelerator's in-JVM bridge; the session cookie is the
		// fallback for a connector accelerator reachable over HTTP only.
		return new RefreshJobs.Credentials(null, this.request.getHeader("Cookie"), this.sessionContext.getSessionOrNull());
	}


	/**
	 * The connector accelerator is called on this server's own connector, by loopback address and local port: never on
	 * the Host header of the request, so a forged Host cannot point the job at another server.
	 */
	String localBase()
	{
		return this.request.getScheme() + "://127.0.0.1:" + this.request.getLocalPort();
	}

	List<String> seedKeys(final String pSourceId)
	{
		final String file = "SUBSTANCES".equals(pSourceId) ? "substances" : "NDC_PRODUCTS".equals(pSourceId) ? "products" : null;
		final List<String> out = new ArrayList<String>();
		if (file == null || this.servletContext == null)
		{
			return out;
		}
		try (InputStream input = this.servletContext.getResourceAsStream("/www/refhub/seed/keys/" + file + ".json"))
		{
			if (input != null)
			{
				for (final Object key : MiniJson.array(MiniJson.parse(new String(RefDataResource.readAll(input), "UTF-8"))))
				{
					if (key != null && String.valueOf(key).length() <= 200)
					{
						out.add(String.valueOf(key));
					}
				}
			}
		}
		catch (final Exception ex)
		{
			// no seed list: the table's own keys are used
		}
		return out;
	}

	static byte[] readAll(final InputStream pInput) throws java.io.IOException
	{
		final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		final byte[] buffer = new byte[8192];
		for (int n = pInput.read(buffer); n > 0; n = pInput.read(buffer))
		{
			out.write(buffer, 0, n);
		}
		return out.toByteArray();
	}
}
