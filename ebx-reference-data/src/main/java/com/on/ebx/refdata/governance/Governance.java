package com.on.ebx.refdata.governance;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaExtensions;
import com.orchestranetworks.schema.SchemaExtensionsContext;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.service.AccessPermission;
import com.orchestranetworks.service.AccessRule;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.Role;
import com.orchestranetworks.service.Session;

/**
 * The governance settings of the hub and the master lock.
 * <p>
 * <b>Master lock</b> (schema extension of the hub's model): in a master dataspace of the hub ({@code ReferenceData} by
 * default), records can be created, changed or deleted only by an administrator or a reference data steward; everybody
 * else reads them and proposes changes through a change request, which works in a child dataspace and is merged after a
 * steward approved it. Child dataspaces are not locked. The rule is evaluated once per record and per table (never per
 * field), and its answer is cached per session.
 * <p>
 * JVM properties: {@code ebx.refdata.governance} = {@code enforced} (default) or {@code open} (no lock: anybody with EBX
 * write permissions edits the master directly); {@code ebx.refdata.governance.masterDataspaces} (comma-separated, default
 * {@code ReferenceData}); {@code ebx.refdata.stewardRole} (default {@code ReferenceDataSteward}). Anybody who may read the
 * hub may start a change request; approval is the control.
 */
public final class Governance implements SchemaExtensions
{
	public static final String CHANGE_WORKFLOW = "RefDataChangeRequest";
	/** Set by the change request's merge step around its merge: an approved change is never refused by the lock. */
	static final ThreadLocal<Boolean> MERGING = new ThreadLocal<Boolean>();
	private static final Map<Session, Boolean> STEWARDS = Collections.synchronizedMap(new WeakHashMap<Session, Boolean>());

	static final UserMessage LOCKED = UserMessage.createInfo(
		"Reference data in the master dataspace changes through a change request (Request a change / Request a new record), approved by a reference data steward.");

	@Override
	public void defineExtensions(final SchemaExtensionsContext pContext)
	{
		final SchemaNode root = pContext.getSchemaNode().getNode(Path.parse("/root"));
		if (root == null)
		{
			return;
		}
		for (final SchemaNode node : root.getNodeChildren())
		{
			if (node.isTableNode())
			{
				// read-only records for non-stewards in a master dataspace; creation, change and deletion are also refused by
				// ReferenceGuardTrigger, whatever the channel (EBX only takes create-time rules on fields, not on a table)
				pContext.setAccessRuleOnNode(node.getPathInSchema(), Governance.RECORD_RULE, Governance.LOCKED);
			}
		}
	}

	/** The settings, read from the JVM properties at most once a minute (the access rule runs for every record read). */
	private static final class Settings
	{
		final boolean enforced = !"open".equalsIgnoreCase(System.getProperty("ebx.refdata.governance", "enforced").trim());
		final Set<String> masters = Collections.unmodifiableSet(new LinkedHashSet<String>(
			Arrays.asList(System.getProperty("ebx.refdata.governance.masterDataspaces", "ReferenceData").trim().split("\\s*,\\s*"))));
		final String steward = System.getProperty("ebx.refdata.stewardRole", "ReferenceDataSteward").trim();
		final long readAt = System.currentTimeMillis();
	}

	private static volatile Settings settings = new Settings();

	private static Settings settings()
	{
		Settings current = Governance.settings;
		if (System.currentTimeMillis() - current.readAt > 60_000L)
		{
			current = new Settings();
			Governance.settings = current;
		}
		return current;
	}

	public static boolean enforced()
	{
		return Governance.settings().enforced;
	}

	public static Set<String> masterDataspaces()
	{
		return Governance.settings().masters;
	}

	public static String stewardRole()
	{
		return Governance.settings().steward;
	}

	/** An administrator or a member of the steward role. */
	public static boolean isSteward(final Session pSession)
	{
		if (pSession == null)
		{
			return true; // system procedures (installer, merges with all privileges)
		}
		Boolean known = Governance.STEWARDS.get(pSession);
		if (known == null)
		{
			boolean steward = pSession.isUserInRole(Profile.ADMINISTRATOR);
			if (!steward)
			{
				try
				{
					steward = pSession.isUserInRole(Role.forSpecificRole(Governance.stewardRole()));
				}
				catch (final RuntimeException ex)
				{
					steward = false;
				}
			}
			known = Boolean.valueOf(steward);
			Governance.STEWARDS.put(pSession, known);
		}
		return known.booleanValue();
	}

	/** True when this dataspace is a master of the hub and the session may not write it directly. */
	public static boolean locked(final AdaptationHome pHome, final Session pSession)
	{
		if (pHome == null)
		{
			return false;
		}
		final Settings current = Governance.settings();
		// cheapest test first: most reads are by stewards or outside a master dataspace
		return current.enforced && current.masters.contains(pHome.getKey().getName()) && !Governance.isSteward(pSession)
			&& !Boolean.TRUE.equals(Governance.MERGING.get());
	}

	/** Whether the current thread does the module's work on a steward's decision (see {@link #asModule}). */
	public static boolean isModuleWork()
	{
		return Boolean.TRUE.equals(Governance.MERGING.get());
	}

	/** Work the module does on a steward's decision (a registration's catalog link): never refused by the master lock. */
	public static void asModule(final Runnable pWork)
	{
		final Boolean before = Governance.MERGING.get();
		Governance.MERGING.set(Boolean.TRUE);
		try
		{
			pWork.run();
		}
		finally
		{
			if (before == null)
			{
				Governance.MERGING.remove();
			}
			else
			{
				Governance.MERGING.set(before);
			}
		}
	}

	static final AccessRule RECORD_RULE = new AccessRule()
	{
		@Override
		public AccessPermission getPermission(final Adaptation pRecord, final Session pSession, final SchemaNode pNode)
		{
			return pRecord != null && Governance.locked(pRecord.getHome(), pSession) ? AccessPermission.getReadOnly() : AccessPermission.getReadWrite();
		}
	};

}
