package com.on.ebx.refdata;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Names shared by the installer, the services and the hub page. */
public final class RefDataPaths
{
	public static final String MODULE = "ebx-reference-data";
	/** Dataspace (child of Reference) and dataset that hold the hub. */
	public static final String DATASPACE = "ReferenceData";
	public static final String DATASET = "ReferenceDataHub";
	/** Usage statistics: a dataspace and dataset of their own, apart from the governed master. */
	public static final String USAGE_DATASPACE = "RefDataUsage";
	public static final String USAGE_DATASET = "RefHubUsage";
	public static final String USAGE_MODEL_PATH = "/WEB-INF/ebx/schemas/RefHubUsage.xsd";
	/** The data model of a fresh installation, packaged in this module. */
	public static final String MODEL_PATH = "/WEB-INF/ebx/schemas/ReferenceDataHub.xsd";
	/** The table that marks a dataset as a Reference Data Hub (services are offered only there). */
	public static final String SOURCE_TABLE = "/root/ReferenceSource";
	/** The hub page's configuration tables (domains, views, map layers, classification systems): not reference data, so
	 * they are left out of the API's table list and of the reference-data governance. */
	public static final Set<String> CONFIG_TABLES = Collections.unmodifiableSet(new HashSet<String>(
		Arrays.asList("HubDomain", "HubView", "MapLayer", "ClassificationSystem", "ClassificationLevel")));
	/** Where the hub page is served from, relative to the server root. */
	public static final String HUB_PAGE = "/" + RefDataPaths.MODULE + "/www/refhub/index.html";

	private RefDataPaths()
	{
	}
}
