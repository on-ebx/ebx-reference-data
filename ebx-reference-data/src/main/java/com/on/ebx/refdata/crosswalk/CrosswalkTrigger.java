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
				if (hub != null && (!hub.matches("[A-Za-z_][A-Za-z0-9_]*") || dataset.getSchemaNode().getNode(Path.parse("/root/" + hub)) == null))
				{
					throw CrosswalkTrigger.refuse("Reference domain " + id + ": the hub has no table " + hub + ".");
				}
				if (hub != null && CrosswalkTrigger.text(pValues, XwPaths.HUB_CODE) == null)
				{
					throw CrosswalkTrigger.refuse("Reference domain " + id + ": name the field of " + hub + " that holds the code.");
				}
			}
			final Object auto = pValues.getValue(XwPaths.AUTO_APPROVE);
			if (auto instanceof Integer && (((Integer) auto).intValue() < 0 || ((Integer) auto).intValue() > 101))
			{
				throw CrosswalkTrigger.refuse("Approve automatically from: a confidence between 0 and 101.");
			}
			return;
		}
		case XwPaths.REFERENCE_VALUE:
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
				final String parent = CrosswalkTrigger.text(pValues, XwPaths.PARENT_CODE);
				final String code = CrosswalkTrigger.text(pValues, XwPaths.CODE);
				if (parent != null && (parent.equals(code) || XwPaths.value(dataset, id, parent) == null))
				{
					throw CrosswalkTrigger.refuse("Parent " + parent + ": not another value of " + id + ".");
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
					final String by = CrosswalkTrigger.text(pValues, XwPaths.APPROVED_BY);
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
