package com.on.ebx.refdata;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationReference;
import com.onwbp.adaptation.AdaptationTable;
import com.on.ebx.refdata.core.MiniJson;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Procedure;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * Installs the packaged "Reference Data Hub" advanced perspective ({@code ReferenceDataHub.perspective.json}) at
 * repository startup when no perspective with that key exists. An existing perspective is never modified, so the
 * menu can be edited in Administration without being overwritten at the next restart.
 *
 * <p>A perspective is a child dataset of the {@code ebx-manager} root dataset; creating it has no REST or EBX Script
 * API, only {@link ProcedureContext#doCreateChild}. Same approach as the connector accelerator's own installer. When
 * {@code ebx-manager} is not available yet, installation is retried a few times in the background.
 *
 * <p>Item format: {@code type} (section, group, action), {@code labelEn}, {@code labelFr}, {@code iconCss} or
 * {@code iconUrl}, {@code default} (the item opened first), {@code children}; an action has either a
 * {@code serviceKey} with {@code parameters} [{name, value}], or the table shorthand {@code dataspace},
 * {@code dataset}, {@code xpath} ("Access data" on that table).
 *
 * <p>{@code -Debx.refdata.perspective=false} disables the installation.
 */
public final class PerspectiveInstaller
{
	static final String RESOURCE = "ReferenceDataHub.perspective.json";

	private static final HomeKey EBX_MANAGER_HOME = HomeKey.forBranchName("ebx-manager");
	private static final AdaptationName EBX_MANAGER_ROOT = AdaptationName.forName("ebx-manager");
	private static final Path MENU_ITEM_TABLE = Path.parse("/domain/menuItem");
	private static final Path PROPERTIES_ACTIVATED = Path.parse("/domain/properties/activated");
	private static final Path ATLAS_ICON = Path.parse("/domain/customCSS/customCSS_atlasIconUrl");
	private static final Path PROPERTIES_DEFAULT_SELECTION = Path.parse("/domain/properties/defaultSelection");
	private static final Path MI_ID = Path.parse("id");
	private static final Path MI_TYPE = Path.parse("type");
	private static final Path MI_PARENT = Path.parse("parent");
	private static final Path MI_ORDER = Path.parse("order");
	private static final Path MI_HAS_TOP_SEPARATOR = Path.parse("hasTopSeparator");
	private static final Path MI_ICON_TYPE = Path.parse("icon/type");
	private static final Path MI_ICON_REFERENCE = Path.parse("icon/reference");
	private static final Path MI_ACTION_TYPE = Path.parse("action/type");
	private static final Path MI_ACTION_SERVICE_KEY = Path.parse("action/serviceKey");
	private static final Path MI_ACTION_SERVICE_PARAMETERS = Path.parse("action/serviceParameters");
	private static final Path MI_LABEL_DOCS = Path.parse("label/localizedDocumentations");

	private static final int ATTEMPTS = 10;
	/** The repository of the installation in progress: optional items are kept only when their dataset exists. */
	private static final ThreadLocal<Repository> REPOSITORY = new ThreadLocal<Repository>();
	private static final long RETRY_SECONDS = 30L;

	private PerspectiveInstaller()
	{
	}

	public static void install(final Repository pRepository, final Session pSession, final LoggingCategory pLog)
	{
		if ("false".equalsIgnoreCase(System.getProperty("ebx.refdata.perspective", "true").trim()))
		{
			pLog.info("[refdata] perspective installation disabled (ebx.refdata.perspective=false)");
			return;
		}
		final Map<String, Object> definition;
		try
		{
			definition = PerspectiveInstaller.definition();
		}
		catch (final Exception ex)
		{
			pLog.error("[refdata] packaged perspective unreadable: " + ex);
			return;
		}
		if (PerspectiveInstaller.attempt(pRepository, pSession, pLog, definition, false))
		{
			return;
		}
		final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(pRunnable -> {
			final Thread thread = new Thread(pRunnable, "ebx-reference-data-perspective");
			thread.setDaemon(true);
			return thread;
		});
		executor.schedule(new Runnable()
		{
			private int attempt = 1;

			@Override
			public void run()
			{
				this.attempt++;
				final boolean last = this.attempt >= PerspectiveInstaller.ATTEMPTS;
				if (PerspectiveInstaller.attempt(pRepository, pSession, pLog, definition, last) || last)
				{
					executor.shutdown();
					return;
				}
				executor.schedule(this, PerspectiveInstaller.RETRY_SECONDS, TimeUnit.SECONDS);
			}
		}, PerspectiveInstaller.RETRY_SECONDS, TimeUnit.SECONDS);
	}

	static Map<String, Object> definition() throws java.io.IOException
	{
		try (InputStream input = PerspectiveInstaller.class.getResourceAsStream(PerspectiveInstaller.RESOURCE))
		{
			if (input == null)
			{
				throw new java.io.FileNotFoundException(PerspectiveInstaller.RESOURCE);
			}
			final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
			final byte[] buffer = new byte[8192];
			for (int n = input.read(buffer); n > 0; n = input.read(buffer))
			{
				bytes.write(buffer, 0, n);
			}
			return MiniJson.object(MiniJson.parse(new String(bytes.toByteArray(), "UTF-8")));
		}
	}

	/** @return true when nothing is left to do (installed, already present, or failed for good). */
	private static boolean attempt(final Repository pRepository, final Session pSession, final LoggingCategory pLog, final Map<String, Object> pDefinition,
		final boolean pLastAttempt)
	{
		final String key = MiniJson.text(pDefinition, "key");
		try
		{
			final AdaptationHome home = pRepository.lookupHome(PerspectiveInstaller.EBX_MANAGER_HOME);
			final Adaptation parent = home == null ? null : home.findAdaptationOrNull(PerspectiveInstaller.EBX_MANAGER_ROOT);
			if (parent == null)
			{
				if (pLastAttempt)
				{
					pLog.warn("[refdata] perspective " + key + " not installed: the ebx-manager dataset is unavailable");
				}
				return false;
			}
			if (home.findAdaptationOrNull(AdaptationName.forName(key)) != null)
			{
				pLog.info("[refdata] perspective " + key + " already present, left unchanged");
				return true;
			}
			final int[] count = { 0 };
			final String[] defaultId = { null };
			final ProcedureResult result = ProgrammaticService.createForSession(pSession, home).execute(new Procedure()
			{
				@Override
				public void execute(final ProcedureContext pContext) throws Exception
				{
					pContext.setAllPrivileges(true);
					final Adaptation child = pContext.doCreateChild(parent.getAdaptationName(), AdaptationReference.forPersistentName(key),
						Profile.ADMINISTRATOR);
					pContext.setInstanceLabel(child, UserMessage.createInfo(MiniJson.text(pDefinition, "labelEn") != null ? MiniJson.text(pDefinition, "labelEn") : key));
					final AdaptationTable menuItems = child.getTable(PerspectiveInstaller.MENU_ITEM_TABLE);
					PerspectiveInstaller.REPOSITORY.set(pRepository);
					try
					{
						count[0] = PerspectiveInstaller.createNodes(pContext, menuItems, MiniJson.array(pDefinition.get("items")), null, defaultId);
					}
					finally
					{
						PerspectiveInstaller.REPOSITORY.remove();
					}
					final ValueContextForUpdate properties = pContext.getContext(child.getAdaptationName());
					properties.setValue(Boolean.valueOf(MiniJson.bool(pDefinition, "activated", true)), PerspectiveInstaller.PROPERTIES_ACTIVATED);
					if (defaultId[0] != null)
					{
						properties.setValue(defaultId[0], PerspectiveInstaller.PROPERTIES_DEFAULT_SELECTION);
					}
					// the perspective's icon in Atlas (EBX 6.3 and later: the node is absent before)
					final String atlas = MiniJson.text(pDefinition, "atlasIconUrl");
					final SchemaNode atlasNode = atlas == null ? null : child.getSchemaNode().getNode(PerspectiveInstaller.ATLAS_ICON);
					if (atlasNode != null)
					{
						// the node is not a plain string (a URL/resource type): parse it with its own type
						properties.setValue(atlasNode.parseXsString(atlas), PerspectiveInstaller.ATLAS_ICON);
					}
					pContext.doModifyContent(child, properties);
				}
			});
			if (result.hasFailed())
			{
				pLog.error("[refdata] perspective " + key + " not installed: " + result.getExceptionFullMessage(Locale.ENGLISH));
				return true;
			}
			pLog.info("[refdata] perspective " + key + " installed (" + count[0] + " menu items)");
			return true;
		}
		catch (final RuntimeException ex)
		{
			if (pLastAttempt)
			{
				pLog.error("[refdata] perspective " + key + " not installed: " + ex);
			}
			return false;
		}
	}

	private static int createNodes(final ProcedureContext pContext, final AdaptationTable pMenuItems, final List<Object> pNodes, final String pParentId,
		final String[] pDefaultId) throws Exception
	{
		int count = 0;
		int order = 1000;
		for (final Object item : pNodes)
		{
			final Map<String, Object> node = MiniJson.object(item);
			if (!PerspectiveInstaller.available(node))
			{
				continue;
			}
			final int id = PerspectiveInstaller.createNode(pContext, pMenuItems, node, pParentId, order);
			if (MiniJson.bool(node, "default", false))
			{
				pDefaultId[0] = String.valueOf(id);
			}
			count += 1 + PerspectiveInstaller.createNodes(pContext, pMenuItems, MiniJson.array(node.get("children")), String.valueOf(id), pDefaultId);
			order += 1000;
		}
		return count;
	}

	/**
	 * An item marked "optional" is kept only when its dataspace and dataset exist (NAICS editions, for example); a group
	 * or section is kept only when one of its items is.
	 */
	static boolean available(final Map<String, Object> pNode)
	{
		final List<Object> children = MiniJson.array(pNode.get("children"));
		if (!children.isEmpty())
		{
			for (final Object c : children)
			{
				if (PerspectiveInstaller.available(MiniJson.object(c)))
				{
					return true;
				}
			}
			return false;
		}
		if (!MiniJson.bool(pNode, "optional", false))
		{
			return true;
		}
		final Repository repository = PerspectiveInstaller.REPOSITORY.get();
		final String dataspace = PerspectiveInstaller.text(pNode, "dataspace");
		final String dataset = PerspectiveInstaller.text(pNode, "dataset");
		if (repository == null || dataspace == null || dataset == null)
		{
			return repository == null;
		}
		final AdaptationHome home = repository.lookupHome(HomeKey.forBranchName(dataspace));
		return home != null && home.findAdaptationOrNull(AdaptationName.forName(dataset)) != null;
	}

	/**
	 * Recreates the perspective from the packaged definition (administrators): the current one is deleted, with every
	 * change made to it in EBX, then the packaged menu is installed with its icons.
	 */
	public static Map<String, Object> recreate(final Repository pRepository, final Session pSession, final LoggingCategory pLog)
	{
		if (!pSession.isUserInRole(Profile.ADMINISTRATOR))
		{
			throw new com.on.ebx.refdata.core.HubData.Refused(403, "Only an administrator recreates the perspective");
		}
		final Map<String, Object> definition;
		try
		{
			definition = PerspectiveInstaller.definition();
		}
		catch (final java.io.IOException ex)
		{
			throw new com.on.ebx.refdata.core.HubData.Refused(500, "Packaged perspective unreadable: " + ex.getMessage());
		}
		final String key = MiniJson.text(definition, "key");
		final AdaptationHome home = pRepository.lookupHome(PerspectiveInstaller.EBX_MANAGER_HOME);
		final Adaptation existing = home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(key));
		final Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
		out.put("perspective", key);
		out.put("replaced", Boolean.valueOf(existing != null));
		if (existing != null)
		{
			final ProcedureResult deleted = ProgrammaticService.createForSession(pSession, home).execute(pContext -> {
				pContext.setAllPrivileges(true);
				pContext.doDelete(existing.getAdaptationName(), false);
			});
			if (deleted.hasFailed())
			{
				throw new com.on.ebx.refdata.core.HubData.Refused(500, "The perspective could not be removed: " + deleted.getExceptionFullMessage(Locale.ENGLISH));
			}
		}
		PerspectiveInstaller.attempt(pRepository, pSession, pLog, definition, true);
		final Adaptation created = home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(key));
		if (created == null)
		{
			throw new com.on.ebx.refdata.core.HubData.Refused(500, "The perspective was not recreated: see the EBX log");
		}
		final Adaptation items = created;
		out.put("menuItems", Integer.valueOf(items.getTable(PerspectiveInstaller.MENU_ITEM_TABLE).createRequest().execute().getSize()));
		return out;
	}

	private static int createNode(final ProcedureContext pContext, final AdaptationTable pMenuItems, final Map<String, Object> pNode, final String pParentId,
		final int pOrder) throws Exception
	{
		final String type = MiniJson.text(pNode, "type");
		final ValueContextForUpdate row = pContext.getContextForNewOccurrence(pMenuItems);
		row.setValue(type, PerspectiveInstaller.MI_TYPE);
		if (pParentId != null)
		{
			row.setValue(pParentId, PerspectiveInstaller.MI_PARENT);
		}
		row.setValue(Integer.valueOf(pOrder), PerspectiveInstaller.MI_ORDER);
		row.setValue(Boolean.valueOf(MiniJson.bool(pNode, "hasTopSeparator", false)), PerspectiveInstaller.MI_HAS_TOP_SEPARATOR);

		final String iconCss = PerspectiveInstaller.text(pNode, "iconCss");
		final String iconUrl = PerspectiveInstaller.text(pNode, "iconUrl");
		if (iconCss != null || iconUrl != null)
		{
			row.setValue(iconCss != null ? "css" : "url", PerspectiveInstaller.MI_ICON_TYPE);
			row.setValue(iconCss != null ? iconCss : iconUrl, PerspectiveInstaller.MI_ICON_REFERENCE);
		}
		final String labelEn = PerspectiveInstaller.text(pNode, "labelEn");
		final String labelFr = PerspectiveInstaller.text(pNode, "labelFr");
		if (labelEn != null || labelFr != null)
		{
			final SchemaNode docsNode = row.getNode(PerspectiveInstaller.MI_LABEL_DOCS);
			final SchemaNode localeNode = docsNode.getNode(Path.parse("locale"));
			final SchemaNode labelNode = docsNode.getNode(Path.parse("label"));
			final List<Object> docs = new ArrayList<Object>();
			// the locale field maps to java.util.Locale, not String
			docs.add(PerspectiveInstaller.occurrence(docsNode, localeNode, Locale.forLanguageTag("en-US"), labelNode, labelEn));
			docs.add(PerspectiveInstaller.occurrence(docsNode, localeNode, Locale.forLanguageTag("fr-FR"), labelNode, labelFr != null ? labelFr : labelEn));
			row.setValue(docs, PerspectiveInstaller.MI_LABEL_DOCS);
		}
		if ("action".equals(type))
		{
			row.setValue("S", PerspectiveInstaller.MI_ACTION_TYPE);
			final SchemaNode paramsNode = row.getNode(PerspectiveInstaller.MI_ACTION_SERVICE_PARAMETERS);
			final SchemaNode nameNode = paramsNode.getNode(Path.parse("name"));
			final SchemaNode valueNode = paramsNode.getNode(Path.parse("value"));
			final List<Object> params = new ArrayList<Object>();
			final String serviceKey = PerspectiveInstaller.text(pNode, "serviceKey");
			if (serviceKey != null)
			{
				row.setValue(serviceKey, PerspectiveInstaller.MI_ACTION_SERVICE_KEY);
				for (final Object item : MiniJson.array(pNode.get("parameters")))
				{
					final Map<String, Object> param = MiniJson.object(item);
					params.add(PerspectiveInstaller.occurrence(paramsNode, nameNode, MiniJson.text(param, "name"), valueNode,
						MiniJson.text(param, "value")));
				}
			}
			else
			{
				// table shorthand: "Access data" on dataspace / dataset / xpath, labelled by the table itself
				row.setValue("ebx-root-1.0@default", PerspectiveInstaller.MI_ACTION_SERVICE_KEY);
				params.add(PerspectiveInstaller.occurrence(paramsNode, nameNode, "service", valueNode, "@default"));
				params.add(PerspectiveInstaller.occurrence(paramsNode, nameNode, "branch", valueNode, PerspectiveInstaller.text(pNode, "dataspace")));
				params.add(PerspectiveInstaller.occurrence(paramsNode, nameNode, "instance", valueNode, PerspectiveInstaller.text(pNode, "dataset")));
				params.add(PerspectiveInstaller.occurrence(paramsNode, nameNode, "xpath", valueNode, PerspectiveInstaller.text(pNode, "xpath")));
			}
			row.setValue(params, PerspectiveInstaller.MI_ACTION_SERVICE_PARAMETERS);
		}
		final Adaptation created = pContext.doCreateOccurrence(row, pMenuItems);
		return ((Number) created.get(PerspectiveInstaller.MI_ID)).intValue();
	}

	private static Object occurrence(final SchemaNode pGroupNode, final SchemaNode pFirstNode, final Object pFirstValue, final SchemaNode pSecondNode,
		final Object pSecondValue)
	{
		final Object occurrence = pGroupNode.createNewOccurrence();
		pFirstNode.executeWrite(pFirstValue, occurrence);
		if (pSecondValue != null)
		{
			pSecondNode.executeWrite(pSecondValue, occurrence);
		}
		return occurrence;
	}

	private static String text(final Map<String, Object> pNode, final String pField)
	{
		return MiniJson.text(pNode, pField);
	}
}
