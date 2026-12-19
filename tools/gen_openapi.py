#!/usr/bin/env python3
"""Writes ebx-reference-data/src/main/resources/com/on/ebx/refdata/openapi.json (OpenAPI 3.0) for the REST API."""
import json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "ebx-reference-data/src/main/resources/com/on/ebx/refdata/openapi.json")
LOOKUP = ["country", "subdivision", "continent", "currency", "language", "legalform", "registrationauthority", "icd10", "ucum",
          "dosageform", "route", "substance", "product", "package", "gtin", "gs1ai"]
VALIDATE = ["country", "subdivision", "currency", "language", "icd10", "ucum", "gtin", "lei", "ndc", "legalform"]

def p(name, where, desc, required=False, schema=None):
    return {"name": name, "in": where, "required": required or where == "path", "description": desc, "schema": schema or {"type": "string"}}

def op(summary, params=(), tag="Data", ok="OK", extra=None, method_desc=None):
    o = {"summary": summary, "tags": [tag], "parameters": list(params),
         "responses": {"200": {"description": ok, "content": {"application/json": {"schema": {"type": "object"}}}},
                       "400": {"$ref": "#/components/responses/Error"}, "401": {"$ref": "#/components/responses/Error"},
                       "403": {"$ref": "#/components/responses/Error"}, "404": {"$ref": "#/components/responses/Error"}}}
    if method_desc: o["description"] = method_desc
    if extra: o["responses"].update(extra)
    return o

paths = {
  "/v1/status": {"get": op("Module version, build and installation state", tag="Module")},
  "/v1/sources": {"get": op("Data sources with publisher, licence, cadence, record count and last refresh", tag="Sources")},
  "/v1/sources/{id}": {"get": op("One data source", [p("id", "path", "Source id, e.g. ICD10CM")], tag="Sources")},
  "/v1/sources/{id}/refresh": {"post": op("Refresh a source from its publisher (background job)",
      [p("id", "path", "Source id"), p("dryRun", "query", "true: read the source, write nothing", schema={"type": "boolean", "default": False})],
      tag="Sources", extra={"202": {"description": "Job accepted", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/Job"}}}},
                            "409": {"$ref": "#/components/responses/Error"}, "503": {"$ref": "#/components/responses/Error"}},
      method_desc="Runs through the EBX connector accelerator with the caller's credentials. Needs write permission on the target table. "
                  "State-changing: send an X-Requested-With header from a browser, or an Authorization header from a program.")},
  "/v1/jobs": {"get": op("Refresh jobs of the caller (all jobs for an administrator)", tag="Sources")},
  "/v1/jobs/{jobId}": {"get": op("One refresh job", [p("jobId", "path", "Job id")], tag="Sources")},
  "/v1/tables": {"get": op("Tables of the hub with their primary keys")},
  "/v1/tables/{table}/records": {"get": op("Search or page through a table",
      [p("table", "path", "Table name"), p("q", "query", "Text contained in the key or the label fields (1-100 chars)"),
       p("after", "query", "The 'next' cursor of the previous page"),
       p("limit", "query", "1-200", schema={"type": "integer", "default": 50, "minimum": 1, "maximum": 200})])},
  "/v1/tables/{table}/records/{key}": {"get": op("One record, with labels of the records it references",
      [p("table", "path", "Table name"), p("key", "path", "Primary key, formatted as EBX formats it (a|b for composite keys)")])},
  "/v1/lookup/{type}/{code}": {"get": op("Resolve a code to its record",
      [p("type", "path", "Lookup type", schema={"type": "string", "enum": LOOKUP}), p("code", "path", "The code")], tag="Lookups")},
  "/v1/validate/{type}": {"get": op("Check a value's format and, where the hub holds the list, its existence",
      [p("type", "path", "Value type", schema={"type": "string", "enum": VALIDATE}), p("value", "query", "The value", True)], tag="Lookups")},
  "/v1/hierarchy/{table}/{key}": {"get": op("Ancestors and children of a code",
      [p("table", "path", "Table with a 'parent' field, e.g. Icd10Cm"), p("key", "path", "Code"),
       p("children", "query", "Children to list (1-200)", schema={"type": "integer", "default": 100})], tag="Lookups")},
  "/v1/fx/convert": {"get": op("Convert an amount with ECB reference rates",
      [p("from", "query", "ISO 4217", True), p("to", "query", "ISO 4217", True), p("amount", "query", "Decimal, default 1"),
       p("date", "query", "yyyy-MM-dd; latest rate on or before it", schema={"type": "string", "format": "date"})], tag="Lookups")},
  "/v1/gs1/parse": {"get": op("Parse and check a GS1 element string; find the package",
      [p("data", "query", "(01)…(17)…(10)… or raw with GS separators", True)], tag="Lookups")},
  "/v1/whereused/{table}/{key}": {"get": op("Every record that uses this one, in the hub and in other data models",
      [p("table", "path", "Table name"), p("key", "path", "Primary key")], tag="Governance")},
  "/v1/changes": {"post": {"summary": "Start a change request (create, edit, retire, delete), approved by a steward", "tags": ["Governance"],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object", "required": ["action", "table", "reason"],
          "properties": {"action": {"type": "string", "enum": ["create", "edit", "retire", "delete", "review"]}, "table": {"type": "string"},
                         "key": {"type": "string"}, "reason": {"type": "string", "maxLength": 2000}}}}}},
      "responses": {"201": {"description": "Started: processInstance, workItem, url of the work item"},
                    "400": {"$ref": "#/components/responses/Error"}, "404": {"$ref": "#/components/responses/Error"},
                    "409": {"$ref": "#/components/responses/Error"}, "503": {"$ref": "#/components/responses/Error"}}}},
  "/v1/governance": {"get": op("Governance mode, steward role, change workflow publication, the caller's rights", tag="Governance")},
  "/v1/governance/setup": {"post": op("Create the steward role (administrators)", tag="Governance")},
  "/v1/governance/expire": {"post": op("Retire the records whose end of validity has passed (stewards)",
      [p("dryRun", "query", "true: only list them", schema={"type": "boolean", "default": True})], tag="Governance")},
  "/v1/setup/perspective": {"post": op("Delete the Reference Data Hub perspective and install the one packaged with this release (administrators; manual menu changes are lost)", tag="Module")},
  "/v1/setup/naics-editions": {"post": op("Add the NAICS 2017 and 2022 editions and the 2002-2022 crosswalk datasets when missing (administrators)", tag="Module")},
  "/v1/crosswalk": {"get": op("Crosswalk overview: totals, categories, and one page of reference domains with their applications, mapping coverage and missing translations",
      [p("category", "query", "Only this category"), p("q", "query", "Text in the domain id, label or standard"),
       p("offset", "query", "First domain", schema={"type": "integer", "default": 0}), p("limit", "query", "1-200", schema={"type": "integer", "default": 25})], tag="Crosswalk")},
  "/v1/crosswalk/queue": {"get": op("Application codes waiting for a steward: proposals first, then codes without a match",
      [p("domain", "query", "Application domain (default: all)"), p("limit", "query", "1-500", schema={"type": "integer", "default": 100})], tag="Crosswalk")},
  "/v1/crosswalk/domains/{domain}": {"get": op("Values of a domain: reference values with their attributes, or application values with their mapping",
      [p("domain", "path", "Domain id"), p("status", "query", "Application domains: Mapped, Proposed, Unmapped or Rejected")], tag="Crosswalk")},
  "/v1/crosswalk/domains/{domain}/sync": {"post": op("Synchronise a hub-backed reference domain from its hub table", [p("domain", "path", "Reference domain id")], tag="Crosswalk")},
  "/v1/crosswalk/domains/{domain}/load": {"post": {"summary": "Load an application's codes, then match them", "tags": ["Crosswalk"],
      "parameters": [p("domain", "path", "Application domain id")],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object", "required": ["values"], "properties": {
          "values": {"type": "array", "maxItems": 10000, "items": {"type": "object", "required": ["code"], "properties": {"code": {"type": "string"}, "label": {"type": "string"}}}},
          "propose": {"type": "boolean", "default": True}}}}}},
      "responses": {"200": {"description": "Received, created, seen again, and the matching result"}, "400": {"$ref": "#/components/responses/Error"},
                    "403": {"$ref": "#/components/responses/Error"}, "413": {"$ref": "#/components/responses/Error"}}}},
  "/v1/crosswalk/domains/{domain}/connector": {"post": op("Load the application's codes through its connector's inbound mapping, then match every domain that mapping loads",
      [p("domain", "path", "Application domain id"), p("dryRun", "query", "Read only", schema={"type": "boolean", "default": False})], tag="Crosswalk",
      extra={"502": {"$ref": "#/components/responses/Error"}, "503": {"$ref": "#/components/responses/Error"}})},
  "/v1/crosswalk/domains/{domain}/propose": {"post": op("Match the codes not mapped yet",
      [p("domain", "path", "Application domain id"), p("rematch", "query", "Also match pending proposals again", schema={"type": "boolean", "default": False})], tag="Crosswalk")},
  "/v1/crosswalk/domains/{domain}/decide": {"post": {"summary": "A steward's decision on one application code: approve, map, reject or reset", "tags": ["Crosswalk"],
      "parameters": [p("domain", "path", "Application domain id")],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object", "required": ["code", "decision"], "properties": {
          "code": {"type": "string"}, "decision": {"type": "string", "enum": ["approve", "map", "reject", "reset"]}, "value": {"type": "string"},
          "note": {"type": "string", "maxLength": 2000}}}}}},
      "responses": {"200": {"description": "The application value after the decision"}, "400": {"$ref": "#/components/responses/Error"},
                    "403": {"$ref": "#/components/responses/Error"}, "404": {"$ref": "#/components/responses/Error"}, "409": {"$ref": "#/components/responses/Error"}}}},
  "/v1/crosswalk/domains/{domain}/review": {"post": op("Start a change request reviewing the domain's pending proposals", [p("domain", "path", "Application domain id")],
      tag="Crosswalk", extra={"201": {"description": "Started: processInstance, workItem, url"}, "409": {"$ref": "#/components/responses/Error"}})},
  "/v1/crosswalk/domains/{domain}/publish": {"post": op("The approved crosswalk sent back to the application through its connector",
      [p("domain", "path", "Application domain id"), p("dryRun", "query", "Only build the document", schema={"type": "boolean", "default": True})], tag="Crosswalk")},
  "/v1/crosswalk/domains/{domain}/list": {"get": op("A reference list as it is distributed: values with labels, synonyms, origin (Global or Local), status and response attributes",
      [p("domain", "path", "Reference domain id"), p("retired", "query", "Include retired values", schema={"type": "boolean", "default": False}), p("lang", "query", "Language of the main labels")], tag="Crosswalk")},
  "/v1/crosswalk/domains/{domain}/distribute": {"post": op("Send a reference list to any target: a write operation of any connector; the catalog's quality gate is checked first (BLOCK refuses)",
      [p("domain", "path", "Reference domain id"), p("connector", "query", "Target connector id", True), p("operation", "query", "Write operation of that connector", True),
       p("retired", "query", "Include retired values", schema={"type": "boolean", "default": False}), p("dryRun", "query", "Build the document only", schema={"type": "boolean", "default": True})],
      tag="Crosswalk", extra={"409": {"$ref": "#/components/responses/Error"}, "502": {"$ref": "#/components/responses/Error"}})},
  "/v1/crosswalk/resolve/{domain}/{code}": {"get": op("What a code means: the approved value for an application code, or the matched value for any text in a reference domain, with its response attributes",
      [p("domain", "path", "Domain id"), p("code", "path", "Code or text"), p("lang", "query", "Language of the labels (ISO 639-1, e.g. fr, fr-CA); default the main label")], tag="Crosswalk")},
  "/v1/crosswalk/translate": {"get": op("One application's code in another application's terms, through the approved crosswalk",
      [p("from", "query", "Domain of the code", True), p("code", "query", "The code", True), p("to", "query", "Target domain", True),
       p("lang", "query", "Language of the labels")], tag="Crosswalk")},
  "/v1/crosswalk/lineage/{domain}/{code}": {"get": op("Where a reference value comes from and which application codes stand for it",
      [p("domain", "path", "Reference domain id"), p("code", "path", "Reference code")], tag="Crosswalk")},
  "/v1/crosswalk/export/{domain}": {"get": op("The approved crosswalk of one application, with the response attributes", [p("domain", "path", "Application domain id")], tag="Crosswalk")},
  "/v1/registrations": {
    "post": {"summary": "Ask to register a new reference domain: Global (the publisher's list), Hybrid (a global list plus your own values) or Local (your own list); a steward other than you approves it", "tags": ["Governance"],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object", "required": ["domainId", "label", "scope"], "properties": {
          "domainId": {"type": "string", "pattern": "^[A-Za-z][A-Za-z0-9_.\\-]{1,63}$"}, "label": {"type": "string", "maxLength": 200},
          "scope": {"type": "string", "enum": ["Global", "Hybrid", "Local"]}, "description": {"type": "string", "maxLength": 4000}, "category": {"type": "string"},
          "standard": {"type": "string"}, "publisher": {"type": "string"}, "sourceUrl": {"type": "string", "format": "uri"},
          "hubTable": {"type": "string"}, "hubCodeField": {"type": "string"}, "hubLabelField": {"type": "string"}, "hubAltFields": {"type": "string"},
          "languages": {"type": "string", "example": "en,fr"}, "owner": {"type": "string"}, "sensitive": {"type": "boolean"},
          "initialValues": {"oneOf": [{"type": "string", "description": "code|label|synonyms per line"}, {"type": "array", "items": {"type": "object", "properties": {
              "code": {"type": "string"}, "label": {"type": "string"}, "synonyms": {"type": "string"}}}}]},
          "reason": {"type": "string", "maxLength": 4000}, "channel": {"type": "string", "enum": ["Hub page", "REST API"]}}}}}},
      "responses": {"201": {"description": "Submitted: the registration, its status and what happens next"}, "400": {"$ref": "#/components/responses/Error"},
                    "403": {"$ref": "#/components/responses/Error"}, "409": {"$ref": "#/components/responses/Error"}, "503": {"$ref": "#/components/responses/Error"}}},
    "get": op("Registrations, most recent first, with whether you may decide or withdraw each",
      [p("status", "query", "Submitted, Registered, Rejected or Blocked"), p("limit", "query", "1-200", schema={"type": "integer", "default": 50})], tag="Governance")},
  "/v1/registrations/{id}": {"get": op("One registration", [p("id", "path", "Registration id (REG-…)")], tag="Governance")},
  "/v1/registrations/{id}/decision": {"post": {"summary": "A steward's decision on a submitted registration (four eyes: not the requester; the requester may reject to withdraw)", "tags": ["Governance"],
      "parameters": [p("id", "path", "Registration id (REG-…)")],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object", "required": ["decision"], "properties": {
          "decision": {"type": "string", "enum": ["approve", "reject"]}, "note": {"type": "string", "maxLength": 2000, "description": "Required to reject"}}}}}},
      "responses": {"200": {"description": "The registration after the decision"}, "400": {"$ref": "#/components/responses/Error"},
                    "403": {"$ref": "#/components/responses/Error"}, "404": {"$ref": "#/components/responses/Error"}, "409": {"$ref": "#/components/responses/Error"}}}},
  "/v1/catalog": {"get": op("The hub in the Data Catalog: source, assets, glossary terms, domains without a term", tag="Governance")},
  "/v1/catalog/gate/{table}": {"get": op("The Data Catalog's quality gate for one hub table: PASS, WARN, BLOCK or NONE, with the reasons", [p("table", "path", "Hub table, e.g. Country")], tag="Governance")},
  "/v1/catalog/sync": {"post": op("Publish the hub to the Data Catalog (stewards): an asset per reference table, an approved glossary term per reference domain",
      [p("dryRun", "query", "Count only", schema={"type": "boolean", "default": False})], tag="Governance", extra={"403": {"$ref": "#/components/responses/Error"}, "404": {"$ref": "#/components/responses/Error"}})},
  "/v1/usage": {"get": op("Usage statistics (stewards): calls to the hub over the last days, grouped by reference data, consumer, application, channel, operation or day; the reference domains nobody called",
      [p("days", "query", "1-366", schema={"type": "integer", "default": 30}), p("by", "query", "target, consumer, application, channel, operation or day", schema={"type": "string", "default": "target"}),
       p("top", "query", "1-200", schema={"type": "integer", "default": 20})], tag="Module")},
  "/v1/setup/insight/install": {"post": {"summary": "Installs the Insight dashboard 'Reference Data Hub usage' (assets, 7 indicators, sections, tiles) and computes it once; administrators", "tags": ["Module"],
      "responses": {"200": {"description": "What was written, and one execution per indicator"}, "403": {"$ref": "#/components/responses/Error"}, "409": {"$ref": "#/components/responses/Error"}}}},
  "/v1/setup/insight/run": {"post": {"summary": "Runs Insight indicators now (after Setup installs the usage dashboard); stewards", "tags": ["Module"],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object", "required": ["indicators"], "properties": {"indicators": {"type": "array", "items": {"type": "string"}, "maxItems": 20}}}}}},
      "responses": {"200": {"description": "One execution per indicator"}, "400": {"$ref": "#/components/responses/Error"}, "403": {"$ref": "#/components/responses/Error"}}}},
  "/v1/registrations/simulate": {"post": {"summary": "Dry run of a subscription's connector feed (nothing written): what a registration with source Subscription must pass (0 errors)", "tags": ["Governance"],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object", "required": ["feed"], "properties": {"feed": {"type": "string", "description": "Label of the connector accelerator feed"}}}}}},
      "responses": {"200": {"description": "Records read, new, to update, errors, canSubmit"}, "404": {"$ref": "#/components/responses/Error"}, "503": {"$ref": "#/components/responses/Error"}}}},
  "/v1/crosswalk/domains/{domain}/values": {"post": {"summary": "Adds a value to a Local or Hybrid reference domain (stewards in the master); without a code, the domain's code pattern generates one", "tags": ["Crosswalk"],
      "parameters": [p("domain", "path", "Reference domain id")],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object", "required": ["label"], "properties": {"label": {"type": "string"}, "code": {"type": "string"}, "parentCode": {"type": "string"}, "synonyms": {"type": "string"}}}}}},
      "responses": {"200": {"description": "The value created, with its code"}, "400": {"$ref": "#/components/responses/Error"}, "403": {"$ref": "#/components/responses/Error"}, "409": {"$ref": "#/components/responses/Error"}}}},
  "/v1/openapi.json": {"get": op("This document", tag="Module")},
  "/mcp": {"post": {"summary": "MCP server (JSON-RPC 2.0 over streamable HTTP, protocol 2025-06-18)", "tags": ["MCP"],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object"}}}},
      "responses": {"200": {"description": "JSON-RPC answer"}, "202": {"description": "Notification accepted"},
                    "401": {"$ref": "#/components/responses/Error"}, "413": {"$ref": "#/components/responses/Error"}}}},
}
doc = {
  "openapi": "3.0.3",
  "info": {"title": "EBX Reference Data Hub API", "version": "1.7.0",
           "description": "Governed reference data in EBX: ISO 3166/4217/639, ECB rates, GLEIF legal forms, ICD-10-CM, UCUM, FDA, PubChem, GS1, "
                          "and the Reference Data Crosswalk that maps every application's code lists to them. "
                          "Every call runs with the caller's EBX permissions.",
           "license": {"name": "Apache-2.0", "url": "https://www.apache.org/licenses/LICENSE-2.0"}},
  "servers": [{"url": "/ebx-reference-data/rest"}],
  "security": [{"basic": []}, {"bearer": []}, {"ebxSession": []}],
  "paths": paths,
  "components": {
    "securitySchemes": {"basic": {"type": "http", "scheme": "basic"}, "bearer": {"type": "http", "scheme": "bearer"},
                        "ebxSession": {"type": "apiKey", "in": "cookie", "name": "JSESSIONID"}},
    "schemas": {"Error": {"type": "object", "properties": {"error": {"type": "string"}, "status": {"type": "integer"}}},
                "Job": {"type": "object", "properties": {"jobId": {"type": "string"}, "source": {"type": "string"}, "status": {"type": "string",
                        "enum": ["QUEUED", "RUNNING", "OK", "PARTIAL", "FAILED"]}, "dryRun": {"type": "boolean"}}}},
    "responses": {"Error": {"description": "Error", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/Error"}}}}}},
}
if len(sys.argv) > 1: doc["info"]["version"] = sys.argv[1]
os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, "w") as f: json.dump(doc, f, indent=1, ensure_ascii=False); f.write("\n")
print(OUT, len(paths), "paths")
