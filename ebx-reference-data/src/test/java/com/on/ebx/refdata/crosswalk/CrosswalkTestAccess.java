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
}
