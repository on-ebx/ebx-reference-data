package com.on.ebx.refdata;

/** Names shared by the installer, the services and the hub page. */
public final class RefDataPaths
{
	public static final String MODULE = "ebx-reference-data";
	/** Dataspace (child of Reference) and dataset that hold the hub. */
	public static final String DATASPACE = "ReferenceData";
	public static final String DATASET = "ReferenceDataHub";
	/** The data model of a fresh installation, packaged in this module. */
	public static final String MODEL_PATH = "/WEB-INF/ebx/schemas/ReferenceDataHub.xsd";
	/** The table that marks a dataset as a Reference Data Hub (services are offered only there). */
	public static final String SOURCE_TABLE = "/root/ReferenceSource";
	/** Where the hub page is served from, relative to the server root. */
	public static final String HUB_PAGE = "/" + RefDataPaths.MODULE + "/www/refhub/index.html";

	private RefDataPaths()
	{
	}
}
