#!/usr/bin/env python3
"""Usage: python3 tools/config_xsd.py <ReferenceDataHub.xsd>
Inserts the hub configuration tables into ReferenceDataHub.xsd (idempotent) and the domain field on ReferenceSource."""
import re, sys
X = sys.argv[1]
s = open(X, encoding="utf-8").read()
I = " " * 16

def esc(t): return t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

def field(name, label, desc=None, typ="xs:string", req=False, default=None, enum=None, fk=None, ind=28):
    i = " " * ind
    t = "" if enum else f' type="{typ}"'
    d = f' default="{default}"' if default is not None else ""
    out = f'{i}<xs:element name="{name}"{t} minOccurs="{1 if req else 0}" maxOccurs="1"{d}>\n'
    out += f'{i}    <xs:annotation>\n{i}        <xs:documentation xml:lang="en-US">\n{i}            <osd:label>{esc(label)}</osd:label>\n'
    if desc: out += f'{i}            <osd:description>{esc(desc)}</osd:description>\n'
    out += f'{i}        </xs:documentation>\n'
    if fk: out += f'{i}        <xs:appinfo>\n{i}            <osd:otherFacets>\n{i}                <osd:tableRef>\n{i}                    <tablePath>{fk}</tablePath>\n{i}                </osd:tableRef>\n{i}            </osd:otherFacets>\n{i}        </xs:appinfo>\n'
    out += f'{i}    </xs:annotation>\n'
    if enum:
        out += f'{i}    <xs:simpleType>\n{i}        <xs:restriction base="xs:string">\n'
        out += "".join(f'{i}            <xs:enumeration value="{e}"/>\n' for e in enum)
        out += f'{i}        </xs:restriction>\n{i}    </xs:simpleType>\n'
    return out + f'{i}</xs:element>\n'

def table(name, label, desc, pk, deflabel, fields):
    out = f'{I}<xs:element name="{name}" minOccurs="0" maxOccurs="unbounded">\n{I}    <xs:annotation>\n{I}        <xs:documentation xml:lang="en-US">\n'
    out += f'{I}            <osd:label>{esc(label)}</osd:label>\n{I}            <osd:description>{esc(desc)}</osd:description>\n{I}        </xs:documentation>\n'
    out += f'{I}        <xs:appinfo>\n{I}            <osd:table>\n{I}                <primaryKeys>{pk} </primaryKeys>\n{I}                <defaultLabel>{deflabel}</defaultLabel>\n{I}            </osd:table>\n{I}        </xs:appinfo>\n{I}    </xs:annotation>\n'
    out += f'{I}    <xs:complexType>\n{I}        <xs:sequence>\n' + "".join(fields) + f'{I}        </xs:sequence>\n{I}    </xs:complexType>\n{I}</xs:element>\n'
    return out

ACTIVE = lambda what: field("active", "Shown", f"Clear to hide this {what} without deleting it.", "xs:boolean", default="true")
ORDER = field("order", "Order", "Position, smallest first.", "xs:int")
T = []
T.append(table("HubDomain", "Hub configuration: domains", "Domains that group the sources on the hub page (filter chips, tile colour, Setup list). A source joins a domain through its Domain field.", "/id", "${./label}", [
    field("id", "Id", req=True), field("label", "Label", req=True),
    field("colour", "Colour", "Accent colour of the domain's tiles, as #RRGGBB."), ORDER, ACTIVE("domain")]))
T.append(table("HubView", "Hub configuration: views", "The tabs of the hub page: which are shown, in which order and under which name. The charts of each view are part of the module.", "/id", "${./label}", [
    field("id", "View", req=True, enum=["sources", "map", "cur", "fx", "lang", "cls", "ls", "xw", "setup"]),
    field("label", "Label", "Tab name.", req=True), ORDER, ACTIVE("tab (Setup is always shown)")]))
T.append(table("MapLayer", "Hub configuration: map layers", "Colour options of the world map besides continents: a count per country of any hub table that has a country field.", "/id", "${./label}", [
    field("id", "Id", req=True), field("label", "Label", "Button label, e.g. Legal forms.", req=True),
    field("unit", "Unit", "What is counted, plural, e.g. legal forms.", req=True),
    field("table", "Table", "Table of the hub dataset, e.g. LegalForm.", req=True),
    field("countryField", "Country field", "Field of that table holding the ISO 3166-1 alpha-2 country.", default="country"), ORDER, ACTIVE("layer")]))
T.append(table("ClassificationSystem", "Hub configuration: classification systems", "Systems shown in the classification explorer. Levels: one table per level (see Classification levels). Parent and child: one table with a parent column. Built in: a view packaged with the module.", "/id", "${./label}", [
    field("id", "Id", req=True), field("label", "Label", req=True), field("description", "Source", "Shown under the explorer: publisher and edition."),
    field("shape", "Shape", req=True, default="Levels", enum=["Levels", "ParentChild", "BuiltIn"]),
    field("builtIn", "Built-in view", "For shape Built in.", enum=["ICD10CM", "NUCC", "NAICS_CHANGES"]),
    field("dataspace", "Dataspace", "Where the classification is stored. Empty: the hub's dataspace."),
    field("dataset", "Dataset", "Empty: the hub dataset."),
    field("levelLabels", "Level names", "Comma-separated, top level first, for shapes Parent and child and Built in. Levels take theirs from Classification levels."),
    field("table", "Table", "Parent and child: the table."),
    field("codeField", "Code field", "Parent and child: the code (also the record key)."),
    field("nameField", "Name field", "Parent and child: the name."),
    field("parentField", "Parent field", "Parent and child: the parent's code; empty on top-level rows."),
    field("descriptionField", "Description field", "Parent and child: optional description."),
    field("levelField", "Level field", "Parent and child: optional field naming the level, e.g. Type."),
    field("levelOrder", "Level values", "Parent and child: values of the level field, top first, comma-separated."),
    ORDER, ACTIVE("system")]))
T.append(table("ClassificationLevel", "Hub configuration: classification levels", "For classification systems of shape Levels: one row per level, top first.", "/system /position", "${./label}", [
    field("system", "System", req=True, fk="/root/ClassificationSystem"), field("position", "Position", "1 for the top level.", "xs:int", req=True),
    field("label", "Level name", req=True), field("table", "Table", req=True),
    field("codeField", "Code field", "Code shown for each node; several fields comma-separated: the first not empty.", req=True),
    field("nameField", "Name field", req=True),
    field("parentField", "Parent field", "Code of the parent node in the level above. Empty for the top level."),
    field("descriptionField", "Description field", "Optional; several fields comma-separated are joined with ·."),
    field("keyField", "Key field", "Primary key used to open the record. Empty: the code field.")]))
block = "".join(T)
for n in ["HubDomain", "HubView", "MapLayer", "ClassificationSystem", "ClassificationLevel"]:
    s = re.sub(r'(?ms)^ {16}<xs:element name="%s" minOccurs="0" maxOccurs="unbounded">\n.*?^ {16}</xs:element>\n' % n, "", s)
m = re.search(r'(?ms)^ {16}<xs:element name="ReferenceSource" minOccurs="0" maxOccurs="unbounded">\n.*?^ {16}</xs:element>\n', s)
s = s[:m.end()] + block + s[m.end():]
if '<xs:element name="domain"' not in s[m.start():m.end()]:
    seg = s[m.start():m.end()]
    k = seg.index('<xs:element name="standard"'); k = seg.index('</xs:element>\n', k) + len('</xs:element>\n')
    seg = seg[:k] + field("domain", "Domain", "Hub domain of this source (Hub configuration: domains).", fk="/root/HubDomain") + seg[k:]
    s = s[:m.start()] + seg + s[m.end():]
open(X, "w", encoding="utf-8").write(s)
print("ok")
