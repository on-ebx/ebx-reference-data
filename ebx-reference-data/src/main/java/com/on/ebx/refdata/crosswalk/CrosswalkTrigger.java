package com.on.ebx.refdata.crosswalk;

import java.util.Date;

import com.on.ebx.refdata.governance.ReferenceGuardTrigger;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.PrimaryKey;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.ValueContext;
import com.orchestranetworks.service.ValueContextForUpdate;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.trigger.BeforeCreateOccurrenceContext;
import com.orchestranetworks.schema.trigger.BeforeModifyOccurrenceContext;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Session;

/**
 * The trigger of the crosswalk tables: the hub's governance (master lock, lifecycle, delete guard, inherited) plus the
 * crosswalk's own rules, whatever the channel (form, import, connector feed, REST, workflow):
 * <ul>
 * <li>a reference domain has no reference domain above it; an application domain has one, of kind Reference, and names its
 * application;</li>
 * <li>a reference value, a response attribute and an attribute value belong to a reference domain; an attribute value
 * answers an attribute declared for the domain, for an existing value, with the attribute's type;</li>
 * <li>an application value belongs to an application domain; its proposed and approved values are values of that
 * domain's reference domain; Mapped needs an approved value, and records who approved it and when.</li>
 * </ul>
 */
public class CrosswalkTrigger extends ReferenceGuardTrigger
{
	@Override
	public void handleBeforeCreate(final BeforeCreateOccurrenceContext pContext) throws OperationException
	{
		super.handleBeforeCreate(pContext);
		if (this.isEnabled())
		{
			CrosswalkTrigger.rules(pContext.getTable(), pContext.getOccurrenceContextForUpdate(), null, pContext.getSession());
		}
	}

	@Override
	public void handleBeforeModify(final BeforeModifyOccurrenceContext pContext) throws OperationException
	{
		super.handleBeforeModify(pContext);
		if (this.isEnabled())
		{
			CrosswalkTrigger.rules(pContext.getTable(), pContext.getOccurrenceContextForUpdate(), pContext.getAdaptationOccurrence(), pContext.getSession());
		}
	}

	/** ISO 639-1 (or -2), optionally with a region. */
	static final String LANGUAGE = "[a-z]{2,3}(-[A-Z]{2})?";

	/**
	 * In a governed master dataspace, a category with its own steward role restricts who decides the mappings of its
	 * domains (administrators always may). Without one, the hub's steward role decides everywhere: one steward group.
	 */
	static void categorySteward(final Adaptation pDataset, final Adaptation pDomain, final Session pSession) throws OperationException
	{
		if (pSession == null || pSession.isUserInRole(com.orchestranetworks.service.Profile.ADMINISTRATOR)
			|| !com.on.ebx.refdata.governance.Governance.enforced()
			|| !com.on.ebx.refdata.governance.Governance.masterDataspaces().contains(pDataset.getHome().getKey().getName()))
		{
			return;
		}
		String category = pDomain.getString(XwPaths.CATEGORY_FIELD);
		if (category == null)
		{
			final Adaptation reference = XwPaths.domain(pDataset, pDomain.getString(XwPaths.PARENT_DOMAIN));
			category = reference == null ? null : reference.getString(XwPaths.CATEGORY_FIELD);
		}
		if (category == null)
		{
			return;
		}
		final AdaptationTable categories = pDataset.getTable(XwPaths.table(XwPaths.CATEGORY));
		final Adaptation c = categories.lookupAdaptationByPrimaryKey(categories.computePrimaryKey(new Object[] { category }));
		final String role = c == null ? null : c.getString(XwPaths.STEWARD_ROLE);
		if (role != null && !role.trim().isEmpty() && !pSession.isUserInRole(com.orchestranetworks.service.Role.forSpecificRole(role.trim())))
		{
			throw CrosswalkTrigger.refuse("The mappings of category " + category + " are decided by role " + role.trim() + ": request a review instead.");
		}
	}

	/** The scope of a reference domain: declared, or for a domain created before scopes existed, Hybrid when a hub table backs it (its hand-added values stay valid), else Local. */
	static String effectiveScope(final Adaptation pDomain)
	{
		final String scope = pDomain.getString(XwPaths.SCOPE);
		if (scope != null && !scope.isEmpty())
		{
			return scope;
		}
		return pDomain.getString(XwPaths.HUB_TABLE) == null ? "Local" : "Hybrid"; // before 1.6: hub values plus any added by hand
	}

	/**
	 * Global: the publisher's list (a hub table it is synchronised from, or at least the publisher named). Hybrid: a global
	 * list synchronised from a hub table, plus local additions. Local: the organisation's own list, never backed by a hub table.
	 */
	static void scope(final String pId, final String pScope, final String pHub, final String pPublisher) throws OperationException
	{
		CrosswalkTrigger.scope(pId, pScope, pHub, pPublisher, false);
	}

	/** As above; a Local domain may be indexed from a table of another dataset (Linked: another module's own list). */
	static void scope(final String pId, final String pScope, final String pHub, final String pPublisher, final boolean pLinked) throws OperationException
	{
		if (pScope == null)
		{
			return; // created before scopes: read as Hybrid when hub-backed, else Local
		}
		if ("Local".equals(pScope) && pHub != null && !pLinked)
		{
			throw CrosswalkTrigger.refuse("Reference domain " + pId + " is Local, your own list: it cannot be synchronised from hub table " + pHub
				+ ". Make it Hybrid to add your values to a global list, or Global to follow the publisher only.");
		}
		if ("Hybrid".equals(pScope) && pHub == null)
		{
			throw CrosswalkTrigger.refuse("Reference domain " + pId + " is Hybrid: name the hub table its global values come from (your own values are added as origin Local).");
		}
		if ("Global".equals(pScope) && pHub == null && pPublisher == null)
		{
			throw CrosswalkTrigger.refuse("Reference domain " + pId + " is Global: name its publisher, and the hub table it is synchronised from when there is one.");
		}
	}

	/** A value from a hub record is of origin Global (Local for a Linked Local domain); a Global domain holds only Global values. */
	static void origin(final Adaptation pDomain, final ValueContextForUpdate pValues) throws OperationException
	{
		if (CrosswalkTrigger.text(pValues, XwPaths.HUB_KEY) != null)
		{
			pValues.setValue("Local".equals(CrosswalkTrigger.effectiveScope(pDomain)) ? "Local" : "Global", XwPaths.ORIGIN);
		}
		final String origin = CrosswalkTrigger.text(pValues, XwPaths.ORIGIN);
		if ("Global".equals(CrosswalkTrigger.effectiveScope(pDomain)) && !"Global".equals(origin))
		{
			final String publisher = pDomain.getString(XwPaths.PUBLISHER);
			throw CrosswalkTrigger.refuse(pDomain.getString(XwPaths.ID) + " is a Global domain: its values come only from "
				+ (publisher == null ? "its publisher" : publisher) + ". To add your own values, register a Hybrid domain on the same list.");
		}
	}

	static OperationException refuse(final String pMessage)
	{
		return OperationException.createError(UserMessage.createError(pMessage));
	}

	static String text(final ValueContext pValues, final Path pPath)
	{
		final Object v = pValues.getValue(pPath);
		return v == null || String.valueOf(v).trim().isEmpty() ? null : String.valueOf(v).trim();
	}

	static void rules(final AdaptationTable pTable, final ValueContextForUpdate pValues, final Adaptation pBefore, final Session pSession)
		throws OperationException
	{
		final String table = pTable.getTablePath().getLastStep().format();
		final Adaptation dataset = pTable.getContainerAdaptation();
		switch (table)
		{
		case XwPaths.DOMAIN:
		{
			final String kind = CrosswalkTrigger.text(pValues, XwPaths.KIND);
			final String parent = CrosswalkTrigger.text(pValues, XwPaths.PARENT_DOMAIN);
			final String id = CrosswalkTrigger.text(pValues, XwPaths.ID);
			if ("Application".equals(kind))
			{
				if (parent == null)
				{
					throw CrosswalkTrigger.refuse("Application domain " + id + ": name the reference domain its values map to.");
				}
				final Adaptation p = XwPaths.domain(dataset, parent);
				if (p == null || !"Reference".equals(p.getString(XwPaths.KIND)))
				{
					throw CrosswalkTrigger.refuse("Application domain " + id + ": " + parent + " is not a reference domain.");
				}
				if (CrosswalkTrigger.text(pValues, XwPaths.APPLICATION) == null)
				{
					throw CrosswalkTrigger.refuse("Application domain " + id + ": name its application (the id of its connector).");
				}
				if (CrosswalkTrigger.text(pValues, XwPaths.HUB_TABLE) != null)
				{
					throw CrosswalkTrigger.refuse("Application domain " + id + ": only a reference domain can be backed by a hub table.");
				}
			}
			else
			{
				if (parent != null)
				{
					throw CrosswalkTrigger.refuse("Reference domain " + id + " is the top of its crosswalk: it has no reference domain above it.");
				}
				final String hub = CrosswalkTrigger.text(pValues, XwPaths.HUB_TABLE);
				final String linkedDataset = CrosswalkTrigger.text(pValues, XwPaths.SOURCE_DATASET);
				final boolean linked = linkedDataset != null && !linkedDataset.equals(dataset.getAdaptationName().getStringName());
				if (hub != null && !linked && (!hub.matches("[A-Za-z_][A-Za-z0-9_]*") || dataset.getSchemaNode().getNode(Path.parse("/root/" + hub)) == null))
				{
					throw CrosswalkTrigger.refuse("Reference domain " + id + ": the hub has no table " + hub + ".");
				}
				if (hub != null && linked && !hub.matches("[A-Za-z_][A-Za-z0-9_]*(/[A-Za-z_][A-Za-z0-9_]*){0,3}"))
				{
					throw CrosswalkTrigger.refuse("Reference domain " + id + ": " + hub + " is not a table path (e.g. Segment or Groups/Segment).");
				}
				if ("Subscription".equals(CrosswalkTrigger.text(pValues, XwPaths.SOURCE)) && CrosswalkTrigger.text(pValues, XwPaths.FEED) == null)
				{
					throw CrosswalkTrigger.refuse("Reference domain " + id + " comes from a subscription: name the connector feed (RefHub:...) that loads it.");
				}
				if ("Entitled".equals(CrosswalkTrigger.text(pValues, XwPaths.REDISTRIBUTION)) && CrosswalkTrigger.text(pValues, XwPaths.ENTITLED) == null)
				{
					throw CrosswalkTrigger.refuse("Reference domain " + id + ": name the applications the licence covers (Entitled applications).");
				}
				final String pattern = CrosswalkTrigger.text(pValues, XwPaths.CODE_PATTERN);
				if (pattern != null && !CodePattern.valid(pattern))
				{
					throw CrosswalkTrigger.refuse("Code pattern " + pattern + ": letters, digits, - _ . and one {0}, {00}, {000}... for the number, e.g. SEG-{0000}.");
				}
				if (hub != null && CrosswalkTrigger.text(pValues, XwPaths.HUB_CODE) == null)
				{
					throw CrosswalkTrigger.refuse("Reference domain " + id + ": name the field of " + hub + " that holds the code.");
				}
				CrosswalkTrigger.scope(id, CrosswalkTrigger.text(pValues, XwPaths.SCOPE), hub, CrosswalkTrigger.text(pValues, XwPaths.PUBLISHER), linked);
			}
			final String languages = CrosswalkTrigger.text(pValues, XwPaths.LANGUAGES);
			if (languages != null && !languages.replace(" ", "").matches(CrosswalkTrigger.LANGUAGE + "(," + CrosswalkTrigger.LANGUAGE + ")*"))
			{
				throw CrosswalkTrigger.refuse("Languages: ISO 639-1 codes separated by commas, e.g. en,fr.");
			}
			final Object auto = pValues.getValue(XwPaths.AUTO_APPROVE);
			if (auto instanceof Integer && (((Integer) auto).intValue() < 0 || ((Integer) auto).intValue() > 101))
			{
				throw CrosswalkTrigger.refuse("Approve automatically from: a confidence between 0 and 101.");
			}
			return;
		}
		case XwPaths.REFERENCE_VALUE:
		case XwPaths.VALUE_LABEL:
		case XwPaths.ATTRIBUTE:
		case XwPaths.ATTRIBUTE_VALUE:
		{
			final String id = CrosswalkTrigger.text(pValues, XwPaths.DOMAIN_FIELD);
			final Adaptation d = XwPaths.domain(dataset, id);
			if (d == null || !"Reference".equals(d.getString(XwPaths.KIND)))
			{
				throw CrosswalkTrigger.refuse(id + " is not a reference domain: reference values and their attributes belong to a reference domain.");
			}
			if (XwPaths.REFERENCE_VALUE.equals(table))
			{
				CrosswalkTrigger.origin(d, pValues);
				final String parent = CrosswalkTrigger.text(pValues, XwPaths.PARENT_CODE);
				final String code = CrosswalkTrigger.text(pValues, XwPaths.CODE);
				if (parent != null && (parent.equals(code) || XwPaths.value(dataset, id, parent) == null))
				{
					throw CrosswalkTrigger.refuse("Parent " + parent + ": not another value of " + id + ".");
				}
			}
			if (XwPaths.VALUE_LABEL.equals(table))
			{
				final String code = CrosswalkTrigger.text(pValues, XwPaths.CODE);
				final String language = CrosswalkTrigger.text(pValues, XwPaths.LANGUAGE);
				if (XwPaths.value(dataset, id, code) == null)
				{
					throw CrosswalkTrigger.refuse(id + " has no value " + code + ".");
				}
				if (language == null || !language.matches(CrosswalkTrigger.LANGUAGE))
				{
					throw CrosswalkTrigger.refuse("Language: an ISO 639-1 code, optionally with a region (fr, fr-CA).");
				}
			}
			if (XwPaths.ATTRIBUTE_VALUE.equals(table))
			{
				final String code = CrosswalkTrigger.text(pValues, XwPaths.CODE);
				if (XwPaths.value(dataset, id, code) == null)
				{
					throw CrosswalkTrigger.refuse(id + " has no value " + code + ".");
				}
				final String name = CrosswalkTrigger.text(pValues, XwPaths.ATTRIBUTE_FIELD);
				final AdaptationTable at = dataset.getTable(XwPaths.table(XwPaths.ATTRIBUTE));
				final Adaptation attribute = at.lookupAdaptationByPrimaryKey(at.computePrimaryKey(new Object[] { id, name }));
				if (attribute == null)
				{
					throw CrosswalkTrigger.refuse(id + " answers no attribute " + name + ": declare it in Crosswalk: response attributes first.");
				}
				final String value = CrosswalkTrigger.text(pValues, XwPaths.VALUE);
				final String type = attribute.getString(XwPaths.TYPE);
				if (value != null && !Crosswalk.typed(type, value))
				{
					throw CrosswalkTrigger.refuse(name + " is a " + type + ": " + value + " is not one.");
				}
			}
			return;
		}
		case XwPaths.HIERARCHY:
		case XwPaths.HIERARCHY_NODE:
		{
			final String id = CrosswalkTrigger.text(pValues, XwPaths.DOMAIN_FIELD);
			final Adaptation d = XwPaths.domain(dataset, id);
			if (d == null || !"Reference".equals(d.getString(XwPaths.KIND)))
			{
				throw CrosswalkTrigger.refuse(id + " is not a reference domain: hierarchies arrange the values of a reference domain.");
			}
			if (XwPaths.HIERARCHY_NODE.equals(table))
			{
				final String hierarchy = CrosswalkTrigger.text(pValues, XwPaths.HIERARCHY_FIELD);
				final AdaptationTable ht = dataset.getTable(XwPaths.table(XwPaths.HIERARCHY));
				if (ht.lookupAdaptationByPrimaryKey(ht.computePrimaryKey(new Object[] { id, hierarchy })) == null)
				{
					throw CrosswalkTrigger.refuse(id + " has no hierarchy " + hierarchy + ".");
				}
				final String code = CrosswalkTrigger.text(pValues, XwPaths.CODE);
				if (XwPaths.value(dataset, id, code) == null && CrosswalkTrigger.text(pValues, XwPaths.LABEL) == null)
				{
					throw CrosswalkTrigger.refuse(code + " is not a value of " + id + ": a grouping node needs a label.");
				}
				final AdaptationTable nt = dataset.getTable(XwPaths.table(XwPaths.HIERARCHY_NODE));
				String parent = CrosswalkTrigger.text(pValues, XwPaths.PARENT_CODE);
				for (int depth = 0; parent != null; depth++)
				{
					if (parent.equals(code) || depth > 64)
					{
						throw CrosswalkTrigger.refuse("Parent " + CrosswalkTrigger.text(pValues, XwPaths.PARENT_CODE) + ": " + code + " would be its own ancestor.");
					}
					final Adaptation node = nt.lookupAdaptationByPrimaryKey(nt.computePrimaryKey(new Object[] { id, hierarchy, parent }));
					if (node == null)
					{
						throw CrosswalkTrigger.refuse("Parent " + parent + " is not a node of hierarchy " + hierarchy + ".");
					}
					parent = node.getString(XwPaths.PARENT_CODE);
				}
			}
			return;
		}
		case XwPaths.APPLICATION_VALUE:
		{
			final String id = CrosswalkTrigger.text(pValues, XwPaths.DOMAIN_FIELD);
			final Adaptation d = XwPaths.domain(dataset, id);
			if (d == null || !"Application".equals(d.getString(XwPaths.KIND)))
			{
				throw CrosswalkTrigger.refuse(id + " is not an application domain.");
			}
			final String reference = d.getString(XwPaths.PARENT_DOMAIN);
			for (final Path p : new Path[] { XwPaths.REFERENCE_VALUE_FIELD, XwPaths.PROPOSED_VALUE })
			{
				final String v = CrosswalkTrigger.text(pValues, p);
				if (v != null)
				{
					final PrimaryKey key = PrimaryKey.parseString(v);
					final AdaptationTable rv = dataset.getTable(XwPaths.table(XwPaths.REFERENCE_VALUE));
					final Adaptation target = rv.lookupAdaptationByPrimaryKey(key);
					if (target == null || !String.valueOf(reference).equals(target.getString(XwPaths.DOMAIN_FIELD)))
					{
						throw CrosswalkTrigger.refuse(id + " maps to " + reference + ": " + v.replace('|', ' ') + " is not one of its values.");
					}
				}
			}
			final String status = CrosswalkTrigger.text(pValues, XwPaths.STATUS);
			final boolean decided = ("Mapped".equals(status) || "Rejected".equals(status))
				&& (pBefore == null || !status.equals(pBefore.getString(XwPaths.STATUS))
					|| !String.valueOf(pValues.getValue(XwPaths.REFERENCE_VALUE_FIELD)).equals(String.valueOf(pBefore.get(XwPaths.REFERENCE_VALUE_FIELD))));
			final String by = CrosswalkTrigger.text(pValues, XwPaths.APPROVED_BY);
			if (decided && (by == null || !by.startsWith("matching")))
			{
				CrosswalkTrigger.categorySteward(dataset, d, pSession);
			}
			if ("Mapped".equals(status))
			{
				if (CrosswalkTrigger.text(pValues, XwPaths.REFERENCE_VALUE_FIELD) == null)
				{
					throw CrosswalkTrigger.refuse("Mapped needs the reference value it maps to.");
				}
				final boolean newlyMapped = pBefore == null || !"Mapped".equals(pBefore.getString(XwPaths.STATUS))
					|| !String.valueOf(pValues.getValue(XwPaths.REFERENCE_VALUE_FIELD)).equals(String.valueOf(pBefore.get(XwPaths.REFERENCE_VALUE_FIELD)));
				if (newlyMapped)
				{
					if (by == null || pBefore != null && by.equals(pBefore.getString(XwPaths.APPROVED_BY)))
					{
						pValues.setValue(pSession == null ? "system" : pSession.getUserReference().getUserId(), XwPaths.APPROVED_BY);
					}
					pValues.setValue(new Date(), XwPaths.APPROVED_AT);
					if (CrosswalkTrigger.text(pValues, XwPaths.METHOD) == null)
					{
						pValues.setValue("manual", XwPaths.METHOD);
					}
				}
			}
			else if (pBefore != null && "Mapped".equals(pBefore.getString(XwPaths.STATUS)))
			{
				pValues.setValue(null, XwPaths.APPROVED_BY);
				pValues.setValue(null, XwPaths.APPROVED_AT);
			}
			return;
		}
		default:
			return;
		}
	}
}
