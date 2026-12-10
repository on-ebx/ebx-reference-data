package com.on.ebx.refdata.crosswalk;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Proposes the reference value an application code stands for. Pure: no EBX type, tested offline.
 * <p>
 * Five rules, the strongest wins:
 * <ol>
 * <li><b>approved elsewhere</b> (99): another application of the same reference domain already has this code or label
 * mapped by a steward;</li>
 * <li><b>exact code</b> (100): the reference code itself, or (98) one of its other code forms (alpha-3, numeric…);</li>
 * <li><b>exact name</b> (97): the label, its translations, a native or official name, a synonym; (85) every word of one of
 * those names is in the application's label ("United States of America" for United States, "États-Unis d'Amérique" for
 * États-Unis);</li>
 * <li><b>close spelling</b> (up to 90, Standard and Loose policies): at most one edit in five letters (a swap of two letters is one edit);</li>
 * <li><b>abbreviation</b> (85 initials "USA", 80 a prefix "FRAN", 75 a single first letter unique in the domain "M", 70 the
 * letters in order), Standard and Loose policies.</li>
 * </ol>
 * Normalisation before comparing: accents removed, lower case, "&amp;" read as "and", dots and apostrophes dropped,
 * any other punctuation a space ("U.S.A." = "usa", "Côte d'Ivoire" = "cote divoire").
 */
public final class Matcher
{
	/** A reference value as matching sees it. */
	public static final class Candidate
	{
		final String code;
		final String label;
		final List<String> synonyms;

		public Candidate(final String pCode, final String pLabel, final String pSynonyms)
		{
			this.code = pCode;
			this.label = pLabel == null ? "" : pLabel;
			final List<String> list = new ArrayList<String>();
			if (pSynonyms != null)
			{
				for (final String s : pSynonyms.split("\\|"))
				{
					if (!s.trim().isEmpty())
					{
						list.add(s.trim());
					}
				}
			}
			this.synonyms = list;
		}
	}

	/** One proposal: the reference code, how sure, and why. */
	public static final class Hit implements Comparable<Hit>
	{
		public final String code;
		public final int confidence;
		public final String method;

		Hit(final String pCode, final int pConfidence, final String pMethod)
		{
			this.code = pCode;
			this.confidence = pConfidence;
			this.method = pMethod;
		}

		@Override
		public int compareTo(final Hit pOther)
		{
			return pOther.confidence != this.confidence ? pOther.confidence - this.confidence : this.code.compareTo(pOther.code);
		}

		@Override
		public String toString()
		{
			return this.code + " (" + this.confidence + ", " + this.method + ")";
		}
	}

	private static final Set<String> STOP = new HashSet<String>(Arrays.asList("of", "the", "and", "de", "la", "le", "des", "du", "et", "da", "do"));

	private Matcher()
	{
	}

	/** Lower case, no accents, "&amp;" as "and", dots and apostrophes dropped, other punctuation a single space. */
	public static String norm(final String pText)
	{
		if (pText == null)
		{
			return "";
		}
		String s = Normalizer.normalize(pText, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
		s = s.replace("&", " and ").replaceAll("[.'’`]", "").replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
		return s;
	}

	static String compact(final String pText)
	{
		return Matcher.norm(pText).replace(" ", "");
	}

	/** A synonym reads as a code form (alpha-3, numeric…) rather than a name: digits only, or 4 characters at most without a space. */
	static boolean codeLike(final String pText)
	{
		final String t = pText.trim();
		return t.matches("[0-9]+") || (t.length() <= 4 && !t.contains(" "));
	}

	/** Edit distance where swapping two neighbouring letters counts as one edit (optimal string alignment). */
	static int distance(final String pA, final String pB)
	{
		final int[][] d = new int[pA.length() + 1][pB.length() + 1];
		for (int i = 0; i <= pA.length(); i++)
		{
			d[i][0] = i;
		}
		for (int j = 0; j <= pB.length(); j++)
		{
			d[0][j] = j;
		}
		for (int i = 1; i <= pA.length(); i++)
		{
			for (int j = 1; j <= pB.length(); j++)
			{
				final int cost = pA.charAt(i - 1) == pB.charAt(j - 1) ? 0 : 1;
				d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
				if (i > 1 && j > 1 && pA.charAt(i - 1) == pB.charAt(j - 2) && pA.charAt(i - 2) == pB.charAt(j - 1))
				{
					d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
				}
			}
		}
		return d[pA.length()][pB.length()];
	}

	/** 1 for the same text, 0 for nothing in common. */
	static double similarity(final String pA, final String pB)
	{
		final int max = Math.max(pA.length(), pB.length());
		return max == 0 ? 1 : 1.0 - (double) Matcher.distance(pA, pB) / max;
	}

	static String initials(final String pLabel)
	{
		final StringBuilder out = new StringBuilder();
		for (final String w : Matcher.norm(pLabel).split(" "))
		{
			if (!w.isEmpty() && !Matcher.STOP.contains(w))
			{
				out.append(w.charAt(0));
			}
		}
		return out.toString();
	}

	static boolean inOrder(final String pShort, final String pLong)
	{
		if (pShort.isEmpty() || pLong.isEmpty() || pShort.charAt(0) != pLong.charAt(0))
		{
			return false;
		}
		int k = 0;
		for (int i = 0; i < pLong.length() && k < pShort.length(); i++)
		{
			if (pLong.charAt(i) == pShort.charAt(k))
			{
				k++;
			}
		}
		return k == pShort.length();
	}

	/**
	 * The proposals for one application value, best first, one per reference code.
	 *
	 * @param pApproved texts already mapped by a steward in another application (compact form → reference code)
	 * @param pPolicy Strict, Standard (default) or Loose
	 */
	public static List<Hit> match(final String pSourceCode, final String pSourceLabel, final List<Candidate> pCandidates, final Map<String, String> pApproved,
		final String pPolicy)
	{
		final String policy = pPolicy == null ? "Standard" : pPolicy;
		final boolean fuzzy = !"Strict".equals(policy);
		final double threshold = "Loose".equals(policy) ? 0.7 : 0.8;
		final Map<String, Hit> best = new LinkedHashMap<String, Hit>();
		final List<String> inputs = new ArrayList<String>();
		for (final String in : new String[] { pSourceCode, pSourceLabel })
		{
			if (in != null && !Matcher.compact(in).isEmpty() && !inputs.contains(in))
			{
				inputs.add(in);
			}
		}
		// first letters, to know when a single letter is unambiguous
		final Map<Character, Integer> firstLetters = new LinkedHashMap<Character, Integer>();
		for (final Candidate c : pCandidates)
		{
			final String l = Matcher.compact(c.label);
			if (!l.isEmpty())
			{
				firstLetters.merge(Character.valueOf(l.charAt(0)), Integer.valueOf(1), Integer::sum);
			}
		}
		for (final String in : inputs)
		{
			final String key = Matcher.compact(in);
			if (pApproved != null && pApproved.containsKey(key))
			{
				Matcher.keep(best, new Hit(pApproved.get(key), 99, "approved elsewhere"));
			}
			final String words = Matcher.norm(in);
			for (final Candidate c : pCandidates)
			{
				if (key.equals(Matcher.compact(c.code)))
				{
					Matcher.keep(best, new Hit(c.code, 100, "exact code"));
					continue;
				}
				final String label = Matcher.compact(c.label);
				if (key.equals(label))
				{
					Matcher.keep(best, new Hit(c.code, 97, "exact name"));
					continue;
				}
				boolean found = false;
				for (final String s : c.synonyms)
				{
					if (key.equals(Matcher.compact(s)))
					{
						Matcher.keep(best, Matcher.codeLike(s) ? new Hit(c.code, 98, "exact code") : new Hit(c.code, 97, "exact name"));
						found = true;
						break;
					}
				}
				if (found)
				{
					continue;
				}
				// every word of the label, or of a name in another language (two words at least), in the application's label
				final List<String> names = new ArrayList<String>();
				names.add(c.label);
				for (final String syn : c.synonyms)
				{
					if (!Matcher.codeLike(syn))
					{
						names.add(syn);
					}
				}
				for (final String name : names)
				{
					final List<String> labelWords = new ArrayList<String>(Arrays.asList(Matcher.norm(name).split(" ")));
					labelWords.removeAll(Matcher.STOP);
					if (labelWords.size() >= 2 && Arrays.asList(words.split(" ")).containsAll(labelWords))
					{
						Matcher.keep(best, new Hit(c.code, 85, "exact name"));
						break;
					}
				}
				if (!fuzzy)
				{
					continue;
				}
				// close spelling, on the label and on the name-like synonyms
				if (key.length() >= 4)
				{
					double sim = Matcher.similarity(key, label);
					for (final String s : c.synonyms)
					{
						if (!Matcher.codeLike(s))
						{
							sim = Math.max(sim, Matcher.similarity(key, Matcher.compact(s)));
						}
					}
					if (sim >= threshold)
					{
						Matcher.keep(best, new Hit(c.code, (int) Math.round(sim * 90), "close spelling"));
					}
				}
				// abbreviations
				if (key.length() >= 2 && key.length() <= 6 && key.equals(Matcher.initials(c.label)) && Matcher.initials(c.label).length() >= 2)
				{
					Matcher.keep(best, new Hit(c.code, 85, "abbreviation"));
				}
				else if (key.length() >= 3 && label.length() > key.length() && label.startsWith(key))
				{
					Matcher.keep(best, new Hit(c.code, 80, "abbreviation"));
				}
				else if (key.length() == 1 && !label.isEmpty() && label.charAt(0) == key.charAt(0)
					&& Integer.valueOf(1).equals(firstLetters.get(Character.valueOf(key.charAt(0)))))
				{
					Matcher.keep(best, new Hit(c.code, 75, "abbreviation"));
				}
				else if (key.length() >= 3 && key.length() <= 6 && Matcher.inOrder(key, label))
				{
					Matcher.keep(best, new Hit(c.code, 70, "abbreviation"));
				}
			}
		}
		final List<Hit> out = new ArrayList<Hit>(best.values());
		Collections.sort(out);
		return out;
	}

	private static void keep(final Map<String, Hit> pBest, final Hit pHit)
	{
		final Hit current = pBest.get(pHit.code);
		if (current == null || current.confidence < pHit.confidence)
		{
			pBest.put(pHit.code, pHit);
		}
	}
}
