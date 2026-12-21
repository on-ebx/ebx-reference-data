package com.on.ebx.refdata.crosswalk;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.on.ebx.refdata.OfflineTests;

/** Offline tests of the crosswalk's matching (pure). */
public final class CrosswalkTestAccess
{
	private CrosswalkTestAccess()
	{
	}

	static String top(final String pCode, final String pLabel, final List<Matcher.Candidate> pCandidates, final Map<String, String> pApproved, final String pPolicy)
	{
		final List<Matcher.Hit> hits = Matcher.match(pCode, pLabel, pCandidates, pApproved, pPolicy);
		return hits.isEmpty() ? null : hits.get(0).code + "/" + hits.get(0).confidence + "/" + hits.get(0).method;
	}

	public static void run()
	{
		CrosswalkTestAccess.registrations();
		OfflineTests.eq("code pattern padded", "SEG-0007", CodePattern.format("SEG-{0000}", 7));
		OfflineTests.eq("code pattern plain", "12", CodePattern.format("{0}", 12));
		OfflineTests.eq("code pattern overflow", "A-12345", CodePattern.format("A-{000}", 12345));
		final java.util.List<String[]> gen = Registrations.values("Online\nX-9|Other\nRetail store", "CH-{000}");
		OfflineTests.eq("initial values: label alone gets a generated code", "CH-001 Online", gen.get(0)[0] + " " + gen.get(0)[1]);
		OfflineTests.eq("initial values: code|label keeps its code", "X-9 Other", gen.get(1)[0] + " " + gen.get(1)[1]);
		OfflineTests.eq("initial values: numbering skips given codes", "CH-002", gen.get(2)[0]);
		OfflineTests.eq("initial values without pattern: the line is the code", "Online", Registrations.values("Online", null).get(0)[0]);
		OfflineTests.eq("taxonomy concept id", "rh.CNTRY.DE", TaxonomySync.conceptId("CNTRY", "DE"));
		OfflineTests.eq("taxonomy concept id of a code with a space gets a hash", true, TaxonomySync.conceptId("DEMO", "Retail store").startsWith("rh.DEMO.Retail_store~"));
		OfflineTests.eq("taxonomy concept ids differ for codes that sanitise alike", false,
			TaxonomySync.conceptId("DEMO", "a b").equals(TaxonomySync.conceptId("DEMO", "a/b")));
		OfflineTests.eq("taxonomy concept id fits 120", true, TaxonomySync.conceptId("DEMO", new String(new char[200]).replace('\0', 'x')).length() <= 120);
		OfflineTests.eq("taxonomy scheme id", "rh_CNTRY", TaxonomySync.schemeId("CNTRY"));
		final TaxonomySync.Plan plan = new TaxonomySync.Plan();
		for (final String[] c : new String[][] { { "rh.D.c", "rh.D.b" }, { "rh.D.b", "rh.D.a" }, { "rh.D.a", "rh.D" }, { "rh.D", null } })
		{
			final java.util.Map<com.orchestranetworks.schema.Path, Object> m = new java.util.HashMap<com.orchestranetworks.schema.Path, Object>();
			m.put(TaxonomySync.BROADER, c[1]);
			plan.concepts.put(c[0], m);
		}
		OfflineTests.eq("taxonomy writes parents first", "[rh.D, rh.D.a, rh.D.b, rh.D.c]",
			TaxonomySync.parentsFirst(java.util.Arrays.asList("rh.D.c", "rh.D.b", "rh.D.a", "rh.D"), plan).toString());
		final java.util.Date today = new java.util.Date(1_800_000_000_000L);
		final long day = 24L * 60L * 60L * 1000L;
		OfflineTests.eq("renewal in 20 days warns", "Licence renews in 20 day(s): Data office to renew",
			Subscriptions.renewalWarning(new java.util.Date(today.getTime() + 20 * day), "Data office", today));
		OfflineTests.eq("renewal in 200 days: no warning", null, Subscriptions.renewalWarning(new java.util.Date(today.getTime() + 200 * day), "Data office", today));
		OfflineTests.eq("lapsed licence warns", true,
			Subscriptions.renewalWarning(new java.util.Date(today.getTime() - 3 * day), null, today).startsWith("Licence lapsed 3 day(s) ago"));
		OfflineTests.ok("code pattern valid", CodePattern.valid("PRI.{00}.X"));
		OfflineTests.ok("code pattern needs a number", !CodePattern.valid("SEG-"));
		OfflineTests.ok("code pattern one number", !CodePattern.valid("{0}-{0}"));
		OfflineTests.ok("code pattern no markup", !CodePattern.valid("<b>{0}"));
		OfflineTests.eq("norm accents", "cote divoire", Matcher.norm("Côte d'Ivoire"));
		OfflineTests.eq("norm dots", "usa", Matcher.norm("U.S.A."));
		OfflineTests.eq("norm ampersand", "bosnia and herzegovina", Matcher.norm("Bosnia & Herzegovina"));
		OfflineTests.eq("distance", Integer.valueOf(1), Integer.valueOf(Matcher.distance("france", "frence")));
		OfflineTests.eq("initials", "usa", Matcher.initials("United States of America"));
		OfflineTests.ok("codeLike digits", Matcher.codeLike("840"));
		OfflineTests.ok("codeLike name", !Matcher.codeLike("United States"));
		final List<Matcher.Candidate> countries = Arrays.asList(new Matcher.Candidate("US", "United States", "USA|840|United States of America"),
			new Matcher.Candidate("FR", "France", "FRA|250|République française"), new Matcher.Candidate("DE", "Germany", "DEU|276|Deutschland"),
			new Matcher.Candidate("GB", "United Kingdom", "GBR|826"), new Matcher.Candidate("UM", "United States Minor Outlying Islands", "UMI|581"));
		OfflineTests.eq("exact code", "US/100/exact code", CrosswalkTestAccess.top("US", null, countries, null, null));
		OfflineTests.eq("alpha-3", "US/98/exact code", CrosswalkTestAccess.top("USA", null, countries, null, null));
		OfflineTests.eq("numeric", "FR/98/exact code", CrosswalkTestAccess.top("250", null, countries, null, null));
		OfflineTests.eq("dotted alpha-3", "US/98/exact code", CrosswalkTestAccess.top("U.S.A.", null, countries, null, null));
		OfflineTests.eq("name", "US/97/exact name", CrosswalkTestAccess.top("United States", null, countries, null, null));
		OfflineTests.eq("official name", "US/97/exact name", CrosswalkTestAccess.top("UNITED STATES OF AMERICA", null, countries, null, null));
		OfflineTests.eq("native name", "DE/97/exact name", CrosswalkTestAccess.top("deutschland", null, countries, null, null));
		OfflineTests.eq("native accents", "FR/97/exact name", CrosswalkTestAccess.top("Republique Francaise", null, countries, null, null));
		OfflineTests.eq("prefix", "FR/80/abbreviation", CrosswalkTestAccess.top("FRAN", null, countries, null, null));
		OfflineTests.eq("prefix strict", null, CrosswalkTestAccess.top("FRAN", null, countries, null, "Strict"));
		OfflineTests.eq("spelling", "DE/77/close spelling", CrosswalkTestAccess.top("Germnay", null, countries, null, null));
		OfflineTests.eq("label wins over code", "GB/97/exact name", CrosswalkTestAccess.top("UK1", "United Kingdom", countries, null, null));
		final Map<String, String> approved = new HashMap<String, String>();
		approved.put("merica", "US");
		OfflineTests.eq("approved elsewhere", "US/99/approved elsewhere", CrosswalkTestAccess.top("MERICA", null, countries, approved, null));
		OfflineTests.eq("swapped letters", "IT/72/close spelling", CrosswalkTestAccess.top("C006", "Itlay", Arrays.asList(new Matcher.Candidate("IT", "Italy", "ITA|380")), null, null));
		final List<Matcher.Candidate> bilingual = Arrays.asList(new Matcher.Candidate("DE", "Germany", "DEU|276|Allemagne"),
			new Matcher.Candidate("ES", "Spain", "ESP|724|Espagne|España"));
		OfflineTests.eq("French label", "ES/97/exact name", CrosswalkTestAccess.top("C005", "Espagne", bilingual, null, null));
		OfflineTests.eq("French label, no accent", "DE/97/exact name", CrosswalkTestAccess.top("ALLEMAGNE", null, bilingual, null, null));
		OfflineTests.eq("French words contained", "US/85/exact name", CrosswalkTestAccess.top("C001", "États-Unis d'Amérique",
			Arrays.asList(new Matcher.Candidate("US", "United States", "USA|840|États-Unis")), null, null));
		OfflineTests.eq("French typo", "IT/75/close spelling", CrosswalkTestAccess.top("C006", "Itlaie", Arrays.asList(new Matcher.Candidate("IT", "Italy", "ITA|380|Italie")), null, null));
		OfflineTests.eq("languages", "[en, fr, fr-CA]", String.valueOf(Crosswalk.languages("en, fr,fr-CA,fr")));
		OfflineTests.ok("language pattern", "fr-CA".matches(CrosswalkTrigger.LANGUAGE) && !"French".matches(CrosswalkTrigger.LANGUAGE));
		OfflineTests.eq("nothing", null, CrosswalkTestAccess.top("ZZZZZZZ", null, countries, null, null));
		final List<Matcher.Candidate> gender = Arrays.asList(new Matcher.Candidate("male", "Male", "1|man"), new Matcher.Candidate("female", "Female", "2|woman"),
			new Matcher.Candidate("other", "Other", null), new Matcher.Candidate("unknown", "Unknown", "0|not known"),
			new Matcher.Candidate("not-applicable", "Not applicable", "9"));
		OfflineTests.eq("single letter", "male/75/abbreviation", CrosswalkTestAccess.top("M", null, gender, null, null));
		OfflineTests.eq("single letter F", "female/75/abbreviation", CrosswalkTestAccess.top("F", null, gender, null, null));
		OfflineTests.eq("ISO 5218", "female/98/exact code", CrosswalkTestAccess.top("2", null, gender, null, null));
		OfflineTests.eq("no X", null, CrosswalkTestAccess.top("X", null, gender, null, null));
		OfflineTests.ok("typed number", Crosswalk.typed("Number", "12.5") && !Crosswalk.typed("Number", "x"));
		OfflineTests.ok("typed date", Crosswalk.typed("Date", "2026-12-09") && !Crosswalk.typed("Date", "09/12/2026"));
	}

	/** Registration of new reference data: the parts that need no EBX server. */
	static void registrations()
	{
		final List<String[]> v = Registrations.values("EXW|Ex Works|ex-works,EXW 2020\n\n FCA | Free Carrier \nDAP");
		OfflineTests.eq("reg values count", Integer.valueOf(3), Integer.valueOf(v.size()));
		OfflineTests.eq("reg value trimmed", "FCA/Free Carrier/", v.get(1)[0] + "/" + v.get(1)[1] + "/" + v.get(1)[2]);
		OfflineTests.eq("reg value label defaults to code", "DAP", v.get(2)[1]);
		OfflineTests.eq("reg value synonyms", "ex-works,EXW 2020", v.get(0)[2]);
		OfflineTests.ok("reg id ok", Registrations.ID.matcher("INCOTERMS").matches());
		OfflineTests.ok("reg id with dot", Registrations.ID.matcher("CUST.SEGMENT").matches());
		OfflineTests.ok("reg id refuses quote", !Registrations.ID.matcher("A'B").matches());
		OfflineTests.ok("reg id refuses one char", !Registrations.ID.matcher("A").matches());
		OfflineTests.ok("reg value code refuses pipe", !Registrations.VALUE_CODE.matcher("A|B").matches());
		OfflineTests.ok("reg hub field path", Registrations.FIELD.matcher("names/en").matches());
		OfflineTests.ok("reg hub field refuses xpath", !Registrations.FIELD.matcher("../x").matches());
		final Map<String, Object> body = new HashMap<String, Object>();
		body.put("domainId", " INCOTERMS ");
		body.put("scope", "Local");
		body.put("label", "Incoterms");
		final Map<String, Object> one = new HashMap<String, Object>();
		one.put("code", "EXW");
		one.put("label", "Ex Works");
		body.put("initialValues", Arrays.asList(one, "FCA|Free Carrier"));
		final Map<String, String> p = Registrations.proposal(body);
		OfflineTests.eq("reg proposal trims id", "INCOTERMS", p.get("domainId"));
		OfflineTests.eq("reg proposal array values", "EXW|Ex Works|\nFCA|Free Carrier", p.get("initialValues"));
		OfflineTests.eq("reg proposal sensitive default", "false", p.get("sensitive"));
		OfflineTests.eq("reg scopes", Arrays.asList("Global", "Hybrid", "Local"), Registrations.SCOPES);
		OfflineTests.eq("catalog term code", "RD_CUST_SEGMENT", CatalogLinks.termCode("cust.segment"));
		OfflineTests.eq("catalog term code length", Integer.valueOf(60), Integer.valueOf(CatalogLinks.termCode("XXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXX").length()));
	}
}
