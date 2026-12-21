package com.on.ebx.refdata.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.Request;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaNode;

/**
 * A compact tree of a large classification table (ICD-10-CM: about 77,000 codes) for the hub page's sunburst: one pass
 * over the table with the caller's session builds code, name, parent, level and leaf counts; a call then answers one
 * node with its children and grandchildren (the two rings the sunburst shows), or a search with the path to each hit.
 *
 * <p>
 * The index is kept per table, dataspace and user (so record-level permissions stay the caller's) for five minutes,
 * at most eight indexes at a time.
 * </p>
 */
public final class TreeIndex
{
	static final long TTL_MS = 5L * 60L * 1000L;
	static final int MAX_INDEXES = 8;
	static final int MAX_NODES = 6000;

	/** One node: code, name, parent code, level name, leaf codes below (1 for a leaf), billable, chapter range. */
	static final class Node
	{
		final String code;
		final String name;
		final String level;
		final String desc;
		String parent;
		int leaves;
		final List<Node> children = new ArrayList<Node>(2);

		Node(final String pCode, final String pName, final String pLevel, final String pDesc)
		{
			this.code = pCode;
			this.name = pName;
			this.level = pLevel;
			this.desc = pDesc;
		}
	}

	private static final class Index
	{
		final long built;
		final Node root;
		final Map<String, Node> byCode;
		final int[] perDepth;

		Index(final Node pRoot, final Map<String, Node> pByCode, final int[] pPerDepth)
		{
			this.built = System.currentTimeMillis();
			this.root = pRoot;
			this.byCode = pByCode;
			this.perDepth = pPerDepth;
		}
	}

	private static final Map<String, Index> CACHE = new LinkedHashMap<String, Index>(16, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(final Map.Entry<String, Index> pEldest)
		{
			return this.size() > TreeIndex.MAX_INDEXES;
		}
	};

	private TreeIndex()
	{
	}

	/**
	 * The node {@code pRoot} (empty: the top) with {@code pDepth} levels below it (1 or 2), or the hits of {@code pQuery}
	 * (code prefix or words of the name) with the path of codes to each.
	 */
	public static Map<String, Object> answer(final HubData pHub, final String pTable, final String pRoot, final Integer pDepth, final String pQuery,
		final Locale pLocale)
	{
		final AdaptationTable table = pHub.table(pTable);
		final Index index = TreeIndex.index(pHub, table, pTable);
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("table", pTable);
		if (pQuery != null && !pQuery.trim().isEmpty())
		{
			out.put("hits", TreeIndex.search(index, pQuery.trim(), 20));
			return out;
		}
		final Node root = pRoot == null || pRoot.isEmpty() ? index.root : index.byCode.get(pRoot);
		if (root == null)
		{
			throw new HubData.Refused(404, "No code " + pRoot + " in " + pTable);
		}
		final int depth = pDepth == null ? 2 : Math.max(1, Math.min(2, pDepth.intValue()));
		final List<Map<String, Object>> path = new ArrayList<Map<String, Object>>();
		for (Node a = root.parent == null ? null : index.byCode.get(root.parent); a != null && a != index.root; a = a.parent == null ? null
			: index.byCode.get(a.parent))
		{
			path.add(0, TreeIndex.brief(a));
		}
		out.put("ancestors", path);
		out.put("node", TreeIndex.json(root, depth, new int[] { 0 }));
		final List<Integer> levels = new ArrayList<Integer>();
		for (final int n : index.perDepth)
		{
			levels.add(Integer.valueOf(n));
		}
		out.put("perLevel", levels);
		out.put("total", Integer.valueOf(index.root.leaves));
		return out;
	}

	private static Index index(final HubData pHub, final AdaptationTable pTable, final String pName)
	{
		final String key = pHub.dataset().getHome().getKey().format() + "|" + pHub.dataset().getAdaptationName().getStringName() + "|" + pName + "|"
			+ pHub.session().getUserReference().format();
		synchronized (TreeIndex.CACHE)
		{
			final Index e = TreeIndex.CACHE.get(key);
			if (e != null && System.currentTimeMillis() - e.built < TreeIndex.TTL_MS)
			{
				return e;
			}
		}
		final Index built = TreeIndex.build(pHub, pTable);
		synchronized (TreeIndex.CACHE)
		{
			TreeIndex.CACHE.put(key, built);
		}
		return built;
	}

	static Index build(final HubData pHub, final AdaptationTable pTable)
	{
		final SchemaNode t = pTable.getTableOccurrenceRootNode();
		final Path code = TreeIndex.field(t, "code"), name = TreeIndex.field(t, "name"), parent = TreeIndex.field(t, "parent"),
			level = TreeIndex.field(t, "level"), chapter = TreeIndex.field(t, "chapter"), range = TreeIndex.field(t, "codeRange"),
			billable = TreeIndex.field(t, "billable");
		if (code == null || parent == null)
		{
			throw new HubData.Refused(400, "Table has no code and parent fields: no tree");
		}
		final Node root = new Node("*", "", null, null);
		final Map<String, Node> byCode = new HashMap<String, Node>(131072);
		final Map<Node, String> chapters = new HashMap<Node, String>(131072);
		final Request request = pTable.createRequest();
		request.setSession(pHub.session());
		final RequestResult rows = request.execute();
		try
		{
			for (Adaptation r; (r = rows.nextAdaptation()) != null;)
			{
				final String c = TreeIndex.text(r, code);
				if (c == null)
				{
					continue;
				}
				final String lv = TreeIndex.text(r, level);
				final String desc = "Chapter".equals(lv) && range != null && TreeIndex.text(r, range) != null ? "Codes " + TreeIndex.text(r, range)
					: billable != null && Boolean.TRUE.equals(r.get(billable)) ? "Billable code" : null;
				final Node n = new Node(c, TreeIndex.text(r, name), lv, desc);
				n.parent = TreeIndex.text(r, parent);
				byCode.put(c, n);
				if (chapter != null)
				{
					chapters.put(n, TreeIndex.text(r, chapter));
				}
			}
		}
		finally
		{
			rows.close();
		}
		// parents as the page drew them: the parent code, else a chapter at the top, else its chapter (CH<n>), else the top
		for (final Node n : byCode.values())
		{
			Node p = n.parent != null && !n.parent.equals(n.code) ? byCode.get(n.parent) : null;
			if (p == null && !"Chapter".equals(n.level) && chapters.get(n) != null)
			{
				p = byCode.get("CH" + chapters.get(n));
			}
			if (p == null)
			{
				p = root;
			}
			n.parent = p == root ? null : p.code;
			p.children.add(n);
		}
		TreeIndex.sort(root);
		final int[] perDepth = new int[8];
		TreeIndex.count(root, 0, perDepth);
		int last = perDepth.length;
		while (last > 0 && perDepth[last - 1] == 0)
		{
			last--;
		}
		final int[] trimmed = new int[last];
		System.arraycopy(perDepth, 0, trimmed, 0, last);
		return new Index(root, byCode, trimmed);
	}

	private static void sort(final Node pNode)
	{
		final java.util.ArrayDeque<Node> stack = new java.util.ArrayDeque<Node>();
		stack.push(pNode);
		while (!stack.isEmpty())
		{
			final Node n = stack.pop();
			n.children.sort((a, b) -> a.code.compareTo(b.code));
			for (final Node c : n.children)
			{
				stack.push(c);
			}
		}
	}

	/** Leaf counts bottom-up and nodes per depth (depth 0 = the top's children), without recursion. */
	private static void count(final Node pRoot, final int pDepth, final int[] pPerDepth)
	{
		final List<Node> order = new ArrayList<Node>();
		final java.util.ArrayDeque<Object[]> stack = new java.util.ArrayDeque<Object[]>();
		stack.push(new Object[] { pRoot, Integer.valueOf(-1) });
		while (!stack.isEmpty())
		{
			final Object[] e = stack.pop();
			final Node n = (Node) e[0];
			final int d = ((Integer) e[1]).intValue();
			order.add(n);
			if (d >= 0 && d < pPerDepth.length)
			{
				pPerDepth[d]++;
			}
			for (final Node c : n.children)
			{
				stack.push(new Object[] { c, Integer.valueOf(d + 1) });
			}
		}
		for (int i = order.size() - 1; i >= 0; i--)
		{
			final Node n = order.get(i);
			if (n.children.isEmpty())
			{
				n.leaves = 1;
			}
			else
			{
				int s = 0;
				for (final Node c : n.children)
				{
					s += c.leaves;
				}
				n.leaves = s;
			}
		}
	}

	static List<Map<String, Object>> search(final Index pIndex, final String pQuery, final int pMax)
	{
		final String q = pQuery.toLowerCase(Locale.ROOT);
		final List<Map<String, Object>> hits = new ArrayList<Map<String, Object>>();
		final List<Node> prefix = new ArrayList<Node>(), words = new ArrayList<Node>();
		for (final Node n : pIndex.byCode.values())
		{
			if (n.code.toLowerCase(Locale.ROOT).startsWith(q))
			{
				prefix.add(n);
			}
			else if (q.length() >= 3 && n.name != null && n.name.toLowerCase(Locale.ROOT).contains(q))
			{
				words.add(n);
			}
		}
		prefix.sort((a, b) -> a.code.length() != b.code.length() ? a.code.length() - b.code.length() : a.code.compareTo(b.code));
		words.sort((a, b) -> a.code.compareTo(b.code));
		prefix.addAll(words);
		for (final Node n : prefix)
		{
			if (hits.size() >= pMax)
			{
				break;
			}
			final Map<String, Object> m = TreeIndex.brief(n);
			final List<String> path = new ArrayList<String>();
			for (Node a = n.parent == null ? null : pIndex.byCode.get(n.parent); a != null; a = a.parent == null ? null : pIndex.byCode.get(a.parent))
			{
				path.add(0, a.code);
			}
			m.put("path", path);
			hits.add(m);
		}
		return hits;
	}

	private static Map<String, Object> json(final Node pNode, final int pDepth, final int[] pBudget)
	{
		final Map<String, Object> m = TreeIndex.brief(pNode);
		m.put("leaves", Integer.valueOf(pNode.leaves));
		m.put("below", Integer.valueOf(pNode.children.size()));
		if (pDepth > 0 && !pNode.children.isEmpty())
		{
			final List<Map<String, Object>> kids = new ArrayList<Map<String, Object>>(pNode.children.size());
			for (final Node c : pNode.children)
			{
				// past the budget a child still comes, without its own children: the ring stays whole, its leaf count sizes it
				kids.add(TreeIndex.json(c, ++pBudget[0] > TreeIndex.MAX_NODES ? 0 : pDepth - 1, pBudget));
			}
			m.put("children", kids);
		}
		return m;
	}

	private static Map<String, Object> brief(final Node pNode)
	{
		final Map<String, Object> m = new LinkedHashMap<String, Object>();
		m.put("code", pNode.code);
		m.put("name", pNode.name);
		if (pNode.level != null)
		{
			m.put("level", pNode.level);
		}
		if (pNode.desc != null)
		{
			m.put("desc", pNode.desc);
		}
		return m;
	}

	private static Path field(final SchemaNode pTable, final String pName)
	{
		final SchemaNode n = pTable.getNode(Path.parse("./" + pName));
		return n == null ? null : Path.parse("./" + pName);
	}

	private static String text(final Adaptation pRecord, final Path pPath)
	{
		if (pPath == null)
		{
			return null;
		}
		final Object v = pRecord.get(pPath);
		if (v == null)
		{
			return null;
		}
		final String s = v.toString().trim();
		return s.isEmpty() ? null : s;
	}
}
