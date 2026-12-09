#!/usr/bin/env python3
"""
Exports the Reference Data Hub configuration of a running EBX into this module's source tree, so it can be
committed and installed elsewhere. Run it after you change the hub in EBX (data model, feeds, workflow, seeds).

    python3 tools/export_config.py                 # EBX at http://localhost:8100, account admin/admin
    EBX_URL=http://localhost:8080 EBX_USER=me EBX_PASSWORD=... python3 tools/export_config.py

Writes (paths relative to the module folder):
    src/main/webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd      data model (Data Model Assistant export, via MCP)
    src/main/webapp/www/refhub/seed/connectors.json               connectors + RefHub mappings (connector accelerator format, no secrets)
    src/main/webapp/www/refhub/seed/sources.json                  ReferenceSource rows, feeds named by label (ids differ between servers)
    src/main/webapp/www/refhub/seed/config.json                   hub page configuration: domains, views, map layers, classification systems
    src/main/webapp/www/refhub/seed/tables/<Table>.json           static seeds: ICD-10-CM chapters and categories, internal hierarchy, GS1 tables
    src/main/webapp/www/refhub/seed/keys/*.json                   key lists for one-call-per-key feeds (PubChem names, NDC products)
    src/main/webapp/www/refhub/seed/dama.json                     digital-asset drives and components used by the hub
    src/main/webapp/www/refhub/seed/workflow-RefDataHubRefresh.json  refresh workflow, feeds named by label
    src/main/webapp/www/refhub/seed/manifest.json                 what was exported, when, from where

Python 3.8+, standard library only. The account needs read access to the hub, the Connectors dataset, the DAMA
configuration, and the EBX assistant MCP endpoints (data-model, workflow-modeling).
"""
import base64
import io
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

BASE = os.environ.get("EBX_URL", "http://localhost:8100").rstrip("/")
USER = os.environ.get("EBX_USER", "admin")
PASSWORD = os.environ.get("EBX_PASSWORD", "admin")
DATASPACE = os.environ.get("REFDATA_DATASPACE", "ReferenceData")
DATASET = os.environ.get("REFDATA_DATASET", "ReferenceDataHub")
MODEL = os.environ.get("REFDATA_MODEL", "ReferenceDataHub")

# the module folder of the repository (tools/ sits next to it)
MODULE = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "ebx-reference-data")
SEED = os.path.join(MODULE, "src", "main", "webapp", "www", "refhub", "seed")
SCHEMAS = os.path.join(MODULE, "src", "main", "webapp", "WEB-INF", "ebx", "schemas")

AUTH = "Basic " + base64.b64encode(("%s:%s" % (USER, PASSWORD)).encode()).decode()
DATA = "/ebx-dataservices/rest/data/v1"

# static tables: (table, Data Services filter or None, fields never exported)
STATIC_TABLES = [
    ("Icd10Cm", "./level!='Code'", []),          # chapters and categories; the codes come from the NLM feed
    ("TherapeuticArea", None, []),
    ("Brand", None, []),
    ("Indication", None, []),
    ("Gs1Prefix", None, []),
    ("BarcodeSymbology", None, ["sample"]),
]
MEDIA_HINTS = ("attachment",)
DAMA_DRIVES = ("SubstanceStructures", "ProductLabels", "Barcodes")


def http(method, path, body=None, accept="application/json", ctype="application/json"):
    url = path if path.startswith("http") else BASE + path
    data = None if body is None else (body if isinstance(body, bytes) else json.dumps(body).encode())
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Authorization", AUTH)
    req.add_header("Accept", accept)
    if data is not None:
        req.add_header("Content-Type", ctype)
    try:
        with urllib.request.urlopen(req, timeout=180) as res:
            return res.read()
    except urllib.error.HTTPError as ex:
        raise SystemExit("HTTP %s on %s %s: %s" % (ex.code, method, path, ex.read()[:300].decode(errors="replace")))
    except urllib.error.URLError as ex:
        raise SystemExit("Cannot reach %s (%s). Is EBX running? Set EBX_URL." % (BASE, ex.reason))


def get_json(path):
    return json.loads(http("GET", path))


def rows(path, flt=None):
    """Every row of a Data Services table, following the pages."""
    out, url = [], path + ("?pageSize=500" + ("&filter=" + urllib.parse.quote(flt) if flt else ""))
    while url:
        page = get_json(url)
        out.extend(page.get("rows", []))
        nxt = (page.get("pagination") or {}).get("nextPage")
        url = nxt.get("href") if isinstance(nxt, dict) else nxt
    return out


def clean(node):
    """Data Services row content -> the same shape without links, labels and selectors (re-importable as is)."""
    if isinstance(node, dict):
        if "content" not in node:
            return None  # an association or a link: not data
        value = node["content"]
        if isinstance(value, dict):
            inner = {k: clean(v) for k, v in value.items()}
            inner = {k: v for k, v in inner.items() if v is not None}
            return {"content": inner}
        if isinstance(value, list):
            return {"content": [clean(x) if isinstance(x, dict) else x for x in value]}
        return {"content": value}
    return node


def strip_fields(content, names):
    for name in names:
        content.pop(name, None)
    for key in list(content):
        value = content[key]
        if isinstance(value, dict) and isinstance(value.get("content"), dict) and any(h in value["content"] for h in MEDIA_HINTS):
            content.pop(key)  # digital asset: files are not exported
    return content


def mcp(server, tool, arguments):
    body = {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": tool, "arguments": arguments}}
    raw = http("POST", "/ebx-assistant/mcp/v1/" + server, body, accept="application/json, text/event-stream").decode()
    if raw.lstrip().startswith("event:") or raw.lstrip().startswith("data:"):
        raw = "\n".join(line[5:].strip() for line in raw.splitlines() if line.startswith("data:"))
    answer = json.loads(raw)
    if "error" in answer:
        raise SystemExit("MCP %s/%s failed: %s" % (server, tool, answer["error"]))
    result = answer["result"]
    if result.get("structuredContent"):
        return result["structuredContent"]
    text = "".join(part.get("text", "") for part in result.get("content", []))
    return json.loads(text)


def write(path, value):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as out:
        json.dump(value, out, ensure_ascii=False, indent=1)
        out.write("\n")
    print("  wrote %s" % os.path.relpath(path, MODULE))


def main():
    print("Exporting the Reference Data Hub from %s (dataspace %s, dataset %s)" % (BASE, DATASPACE, DATASET))
    hub = "%s/B%s/%s/root/" % (DATA, DATASPACE, DATASET)
    manifest = {"exportedAt": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "from": BASE, "dataspace": DATASPACE, "dataset": DATASET,
                "files": {}}

    # 1. data model
    print("Data model %s" % MODEL)
    exported = mcp("data-model", "execute_operation", {"data_model_name": MODEL, "operation": "export_data_model"})
    archive = zipfile.ZipFile(io.BytesIO(http("GET", exported["url"], accept="*/*")))
    xsd = [n for n in archive.namelist() if n.endswith(".xsd")]
    if not xsd:
        raise SystemExit("The data model export has no XSD: %s" % archive.namelist())
    os.makedirs(SCHEMAS, exist_ok=True)
    with open(os.path.join(SCHEMAS, "ReferenceDataHub.xsd"), "wb") as out:
        out.write(archive.read(xsd[0]))
    print("  wrote %s" % os.path.relpath(os.path.join(SCHEMAS, "ReferenceDataHub.xsd"), MODULE))
    # the governance layer (lifecycle, triggers, toolbars, master lock) is re-applied on every export: a model edited in the
    # Data Model Assistant keeps it, whether or not the DMA copy carried it
    import subprocess
    tools = os.path.dirname(os.path.abspath(__file__))
    subprocess.run([sys.executable, "-I", os.path.join(tools, "config_xsd.py"), os.path.join(SCHEMAS, "ReferenceDataHub.xsd")], check=True)
    subprocess.run([sys.executable, "-I", os.path.join(tools, "governance_xsd.py")], check=True)

    # 2. connectors and mappings (connector accelerator transfer format; secrets are never exported)
    print("Connectors and feeds")
    config = get_json("/ebx-connectors/rest/v1/config")
    mappings = [m for m in config.get("mappings", []) if str(m.get("label", "")).startswith("RefHub")]
    used = {m.get("connector") for m in mappings}
    connectors = [c for c in config.get("connectors", []) if c.get("id") in used]
    labels = {str(m["id"]): m["label"] for m in get_json("/ebx-connectors/rest/v1/mappings")["mappings"]}
    write(os.path.join(SEED, "connectors.json"), dict(config, connectors=connectors, mappings=mappings))
    manifest["files"]["connectors.json"] = {"connectors": len(connectors), "mappings": len(mappings)}

    # 3. sources, feeds named by label
    sources = []
    for row in rows(hub + "ReferenceSource"):
        content = clean(row)["content"]
        mapping_id = str((content.pop("mappingId", None) or {}).get("content") or "")
        content["mappingLabel"] = {"content": labels.get(mapping_id)}
        sources.append({"content": content})
    write(os.path.join(SEED, "sources.json"), sources)
    manifest["files"]["sources.json"] = len(sources)

    # 3b. the hub page's configuration (domains, views, map layers, classification systems and levels)
    config = {"_about": "Default hub configuration. Setup adds the records that are missing and never changes an existing one."}
    for table in ("HubDomain", "HubView", "MapLayer", "ClassificationSystem", "ClassificationLevel"):
        try:
            config[table] = [{"content": clean(r)["content"]} for r in rows(hub + table)]
        except Exception as e:  # a hub on a model older than 1.3 has no configuration tables
            print("  %s not exported: %s" % (table, e))
    if any(config.get(t) for t in ("HubDomain", "ClassificationSystem")):
        write(os.path.join(SEED, "config.json"), config)
        manifest["files"]["config.json"] = {t: len(v) for t, v in config.items() if isinstance(v, list)}

    # 4. static tables
    for table, flt, drop in STATIC_TABLES:
        data = [{"content": strip_fields(clean(r)["content"], drop)} for r in rows(hub + table, flt)]
        write(os.path.join(SEED, "tables", table + ".json"), data)
        manifest["files"]["tables/" + table + ".json"] = len(data)

    # 5. key lists of the one-call-per-key feeds
    names = sorted({r["content"]["name"]["content"] for r in rows(hub + "Substance")})
    ndcs = sorted({r["content"]["productNdc"]["content"] for r in rows(hub + "Product")})
    write(os.path.join(SEED, "keys", "substances.json"), names)
    write(os.path.join(SEED, "keys", "products.json"), ndcs)
    manifest["files"]["keys"] = {"substances": len(names), "products": len(ndcs)}

    # 6. digital-asset drives and components (paths are relative to the server's working folder: check them on install)
    dama_root = DATA + "/Bebx-addon-dama/ebx-addon-dama/root/"
    value = lambda r, f: str((r["content"].get(f) or {}).get("content") or "")
    # a drive is recognised by its folder (its name is a localized label), a component by its code
    drives = [{"content": strip_fields(clean(r)["content"], ["physicalUsedSpace", "physicalFreeSpace", "maxUsableSpace"])}
              for r in rows(dama_root + "driveGroup/drive") if value(r, "physicalRootPath").rstrip("/").split("/")[-1] in DAMA_DRIVES]
    # the seed carries a neutral folder (refhub-assets/<drive>), not the exporting server's own layout
    for d in drives:
        d["content"]["physicalRootPath"]["content"] = "refhub-assets/" + d["content"]["physicalRootPath"]["content"].rstrip("/").split("/")[-1]
    components = [clean(r) for r in rows(dama_root + "digitalAssetComponentGroup/digitalAssetComponent") if value(r, "code").startswith("RefHub")]
    write(os.path.join(SEED, "dama.json"), {"drives": drives, "components": components})
    manifest["files"]["dama.json"] = {"drives": len(drives), "components": len(components)}

    # 7. refresh workflow, feeds named by label
    model = mcp("workflow-modeling", "workflow_model_get", {"modelName": "RefDataHubRefresh"})
    model = model.get("data", model)
    for node in model.get("nodes", []):
        for param in node.get("beanParams", []):
            if param.get("name") == "mappings" and param.get("value"):
                param["value"] = ",".join(labels.get(t.strip(), t.strip()) for t in param["value"].split(","))
    write(os.path.join(SEED, "workflow-RefDataHubRefresh.json"), model)

    write(os.path.join(SEED, "manifest.json"), manifest)
    print("Done. Review the diff, then ./build.sh")


if __name__ == "__main__":
    sys.exit(main())
