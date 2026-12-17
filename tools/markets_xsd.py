#!/usr/bin/env python3
"""Usage: python3 tools/markets_xsd.py <ReferenceDataHub.xsd>
Inserts the 'Financial markets' tables into ReferenceDataHub.xsd (idempotent), at the end of the root:
ISO 10383 MIC (MarketIdentifier) and ISO 10962 CFI (CfiCode). They were first added on a server by the Financial
Services accelerator (tools/model/refhub_patch.py there); declaring them in the module keeps them when the hub model is
re-imported from the module. Same field names, types, keys, patterns and foreign keys as that patch.
Run tools/governance_xsd.py afterwards (lifecycle, delete guard, toolbars, key lengths)."""
import re, sys
X = sys.argv[1]
s = open(X, encoding="utf-8").read()
I = " " * 16
TABLES = ["MarketIdentifier", "CfiCode"]

def esc(t): return t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

def field(name, label, desc=None, typ="xs:string", req=False, enum=None, pattern=None, fk=None, ind=28):
    i = " " * ind
    simple = enum or pattern
    t = "" if simple else f' type="{typ}"'
    out = f'{i}<xs:element name="{name}"{t} minOccurs="{1 if req else 0}" maxOccurs="1">\n'
    out += f'{i}    <xs:annotation>\n{i}        <xs:documentation xml:lang="en-US">\n{i}            <osd:label>{esc(label)}</osd:label>\n'
    if desc: out += f'{i}            <osd:description>{esc(desc)}</osd:description>\n'
    out += f'{i}        </xs:documentation>\n'
    if fk: out += f'{i}        <xs:appinfo>\n{i}            <osd:otherFacets>\n{i}                <osd:tableRef>\n{i}                    <tablePath>{fk}</tablePath>\n{i}                </osd:tableRef>\n{i}            </osd:otherFacets>\n{i}        </xs:appinfo>\n'
    out += f'{i}    </xs:annotation>\n'
    if simple:
        out += f'{i}    <xs:simpleType>\n{i}        <xs:restriction base="xs:string">\n'
        if pattern: out += f'{i}            <xs:pattern value="{esc(pattern)}"/>\n'
        out += "".join(f'{i}            <xs:enumeration value="{e}"/>\n' for e in (enum or []))
        out += f'{i}        </xs:restriction>\n{i}    </xs:simpleType>\n'
    return out + f'{i}</xs:element>\n'

def stewardship():
    i = " " * 28
    out = f'{i}<xs:element name="Stewardship" minOccurs="0">\n{i}    <xs:annotation>\n{i}        <xs:documentation xml:lang="en-US">\n{i}            <osd:label>Stewardship &amp; lineage</osd:label>\n{i}        </xs:documentation>\n{i}    </xs:annotation>\n{i}    <xs:complexType>\n{i}        <xs:sequence>\n'
    for n, t, l in [("source", "xs:string", "Source"), ("refreshedAt", "xs:dateTime", "Last refreshed"), ("runId", "xs:string", "Refresh run"),
                    ("status", "xs:string", "Status"), ("stewardNote", "osd:text", "Steward note")]:
        j = " " * 40
        out += f'{j}<xs:element name="{n}" type="{t}" minOccurs="0">\n{j}    <xs:annotation>\n{j}        <xs:documentation xml:lang="en-US">\n{j}            <osd:label>{l}</osd:label>\n{j}        </xs:documentation>\n{j}    </xs:annotation>\n{j}</xs:element>\n'
    return out + f'{i}        </xs:sequence>\n{i}    </xs:complexType>\n{i}</xs:element>\n'

def table(name, label, desc, pk, deflabel, fields):
    out = f'{I}<xs:element name="{name}" minOccurs="0" maxOccurs="unbounded">\n{I}    <xs:annotation>\n{I}        <xs:documentation xml:lang="en-US">\n'
    out += f'{I}            <osd:label>{esc(label)}</osd:label>\n{I}            <osd:description>{esc(desc)}</osd:description>\n{I}        </xs:documentation>\n'
    out += f'{I}        <xs:appinfo>\n{I}            <osd:table>\n{I}                <primaryKeys>{pk} </primaryKeys>\n{I}                <defaultLabel>{esc(deflabel)}</defaultLabel>\n{I}            </osd:table>\n{I}        </xs:appinfo>\n{I}    </xs:annotation>\n'
    return out + f'{I}    <xs:complexType>\n{I}        <xs:sequence>\n' + "".join(fields) + stewardship() + f'{I}        </xs:sequence>\n{I}    </xs:complexType>\n{I}</xs:element>\n'

T = [
    table("MarketIdentifier", "Markets (ISO 10383 MIC)",
          "Exchanges, MTFs, OTFs, SIs and other trading venues with their operating MIC and LEI (source: ISO 10383 MIC list, SWIFT as registration authority).",
          "/mic", "${./mic} ${./marketName}", [
        field("mic", "MIC", "Four-character market identifier code.", req=True, pattern="[A-Z0-9]{4}"),
        field("operatingMic", "Operating MIC", "The operating MIC this market segment belongs to (equal to the MIC for an operating MIC).", fk="/root/MarketIdentifier"),
        field("operationType", "Operation type", "OPRT: operating MIC; SGMT: market segment MIC.", enum=["OPRT", "SGMT"]),
        field("marketName", "Market name"), field("legalEntityName", "Legal entity name"),
        field("lei", "LEI", pattern="[0-9A-Z]{18}[0-9]{2}"),
        field("marketCategory", "Market category", "ISO 10383 market category code (RMKT, MLTF, OTFS, SINT, APPA, ATSS, DCMS, IDQS, NSPD, OTHR...)."),
        field("acronym", "Acronym"), field("country", "Country", fk="/root/Country"), field("city", "City"),
        field("websiteUrl", "Website", typ="xs:anyURI"),
        field("status", "Status", "ACTIVE, UPDATED or EXPIRED in the ISO list.", enum=["ACTIVE", "UPDATED", "EXPIRED"]),
        field("creationDate", "Created in ISO list", typ="xs:date"), field("lastUpdateDate", "Last updated in ISO list", typ="xs:date"),
        field("expiryDate", "Expiry date", typ="xs:date")]),
    table("CfiCode", "Instrument classifications (ISO 10962 CFI)",
          "CFI categories, groups and the six-letter codes in use, with their attributes (source: ISO 10962; codes in use from the instrument feeds).",
          "/code", "${./code} ${./name}", [
        field("code", "CFI code", "One letter (category), two letters (group) or the full six-letter code.", req=True, pattern="[A-Z]{1,2}|[A-Z]{6}"),
        field("name", "Name"), field("level", "Level", "CATEGORY, GROUP or CODE.", enum=["CATEGORY", "GROUP", "CODE"]),
        field("categoryLetter", "Category"), field("groupLetter", "Group"),
        field("attributes", "Attributes (letters 3-6)", "Meaning of attribute letters 3 to 6."),
        field("parentCode", "Parent", fk="/root/CfiCode"), field("assetClass", "Asset class (indicative)"),
        field("description", "Description", typ="osd:text")]),
]
for n in TABLES:
    s = re.sub(r'(?ms)^ {16}<xs:element name="%s" minOccurs="0" maxOccurs="unbounded">\n.*?^ {16}</xs:element>\n' % n, "", s)
end = s.index("            </xs:sequence>\n        </xs:complexType>\n    </xs:element>")
s = s[:end] + "".join(T) + s[end:]
open(X, "w", encoding="utf-8").write(s)
print("ok")
