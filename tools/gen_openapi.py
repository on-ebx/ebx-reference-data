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
          "properties": {"action": {"type": "string", "enum": ["create", "edit", "retire", "delete"]}, "table": {"type": "string"},
                         "key": {"type": "string"}, "reason": {"type": "string", "maxLength": 2000}}}}}},
      "responses": {"201": {"description": "Started: processInstance, workItem, url of the work item"},
                    "400": {"$ref": "#/components/responses/Error"}, "404": {"$ref": "#/components/responses/Error"},
                    "409": {"$ref": "#/components/responses/Error"}, "503": {"$ref": "#/components/responses/Error"}}}},
  "/v1/governance": {"get": op("Governance mode, steward role, change workflow publication, the caller's rights", tag="Governance")},
  "/v1/governance/setup": {"post": op("Create the steward role (administrators)", tag="Governance")},
  "/v1/governance/expire": {"post": op("Retire the records whose end of validity has passed (stewards)",
      [p("dryRun", "query", "true: only list them", schema={"type": "boolean", "default": True})], tag="Governance")},
  "/v1/openapi.json": {"get": op("This document", tag="Module")},
  "/mcp": {"post": {"summary": "MCP server (JSON-RPC 2.0 over streamable HTTP, protocol 2025-06-18)", "tags": ["MCP"],
      "requestBody": {"required": True, "content": {"application/json": {"schema": {"type": "object"}}}},
      "responses": {"200": {"description": "JSON-RPC answer"}, "202": {"description": "Notification accepted"},
                    "401": {"$ref": "#/components/responses/Error"}, "413": {"$ref": "#/components/responses/Error"}}}},
}
doc = {
  "openapi": "3.0.3",
  "info": {"title": "EBX Reference Data Hub API", "version": "1.3.0",
           "description": "Governed reference data in EBX: ISO 3166/4217/639, ECB rates, GLEIF legal forms, ICD-10-CM, UCUM, FDA, PubChem, GS1. "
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
