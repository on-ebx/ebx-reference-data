#!/usr/bin/env python3
"""Adds the governance layer to the hub's data model, idempotently (run after every tools/export_config.py).

On every reference table (all tables of /root except the hub's own catalogue and configuration tables, EXEMPT below):
  - a "Lifecycle" group: status (Active / Retired), valid from, valid to, replaced by (a record of the same table), change note;
  - the delete guard trigger (com.on.ebx.refdata.governance.ReferenceGuardTrigger);
  - the governance toolbars (RefHubTableTop, RefHubRow, RefHubRecordTop), defined in ReferenceDataHub_toolbars.xml.
On the model: the schema extension that locks the master dataspace to stewards (com.on.ebx.refdata.governance.Governance).

Usage: python3 tools/governance_xsd.py [--check]      --check exits 1 when the model lacks something (used by test_local.sh)
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCHEMAS = os.path.join(ROOT, "ebx-reference-data/src/main/webapp/WEB-INF/ebx/schemas")
XSD = os.path.join(SCHEMAS, "ReferenceDataHub.xsd")
TOOLBARS = os.path.join(SCHEMAS, "ReferenceDataHub_toolbars.xml")
EXEMPT = {"ReferenceSource", "HubDomain", "HubView", "MapLayer", "ClassificationSystem", "ClassificationLevel"}
TRIGGER = "com.on.ebx.refdata.governance.ReferenceGuardTrigger"
XW_TRIGGER = "com.on.ebx.refdata.crosswalk.CrosswalkTrigger"
# crosswalk tables: their own trigger (governance + crosswalk rules); the mapping tables carry a status of their own, no lifecycle
XW_TABLES = {"XwCategory", "XwDomain", "XwReferenceValue", "XwAttribute", "XwAttributeValue", "XwApplicationValue"}
NO_LIFECYCLE = {"XwAttribute", "XwAttributeValue", "XwApplicationValue"}
EXTENSIONS = "com.on.ebx.refdata.governance.Governance"
MODULE = "ebx-reference-data"

TABLE_RE = re.compile(r'(?m)^( {16})<xs:element name="(\w+)" minOccurs="0" maxOccurs="unbounded">\n(.*?)^\1</xs:element>\n', re.S)


def lifecycle(table, ind):
    i = " " * ind

    def el(name, typ, label, desc, extra="", appinfo=""):
        return (f'{i}    <xs:element name="{name}"{(" type=" + chr(34) + typ + chr(34)) if typ else ""} minOccurs="0"{extra}>\n'
                f'{i}        <xs:annotation>\n{i}            <xs:documentation xml:lang="en-US">\n'
                f'{i}                <osd:label>{label}</osd:label>\n{i}                <osd:description>{desc}</osd:description>\n'
                f'{i}            </xs:documentation>\n{appinfo}{i}        </xs:annotation>\n')

    status = (el("status", None, "Status", "Active: in use. Retired: kept for the records that already use it, not to be used for new ones.",
                 ' default="Active"')
              + f'{i}        <xs:simpleType>\n{i}            <xs:restriction base="xs:string">\n'
              f'{i}                <xs:enumeration value="Active"/>\n{i}                <xs:enumeration value="Retired"/>\n'
              f'{i}            </xs:restriction>\n{i}        </xs:simpleType>\n{i}    </xs:element>\n')
    ref = (f'{i}            <xs:appinfo>\n{i}                <osd:otherFacets>\n{i}                    <osd:tableRef>\n'
           f'{i}                        <tablePath>/root/{table}</tablePath>\n{i}                    </osd:tableRef>\n'
           f'{i}                </osd:otherFacets>\n{i}            </xs:appinfo>\n')
    return (f'{i}<xs:element name="lifecycle" minOccurs="0" maxOccurs="1">\n{i}    <xs:annotation>\n'
            f'{i}        <xs:documentation xml:lang="en-US">\n{i}            <osd:label>Lifecycle</osd:label>\n'
            f'{i}            <osd:description>Governance of the record: whether it is still in use, since and until when, and what replaces it.</osd:description>\n'
            f'{i}        </xs:documentation>\n{i}    </xs:annotation>\n{i}    <xs:complexType>\n{i}        <xs:sequence>\n'
            + "".join("    " + line + "\n" for line in status.rstrip("\n").split("\n"))
            + "".join("    " + line + "\n" for line in (el("validFrom", "xs:date", "Valid from", "First day the code may be used.") + f"{i}    </xs:element>\n").rstrip("\n").split("\n"))
            + "".join("    " + line + "\n" for line in (el("validTo", "xs:date", "Valid to", "Last day the code may be used (set when it is retired).") + f"{i}    </xs:element>\n").rstrip("\n").split("\n"))
            + "".join("    " + line + "\n" for line in (el("replacedBy", "xs:string", "Replaced by", "The record to use instead, once this one is retired.", appinfo=ref) + f"{i}    </xs:element>\n").rstrip("\n").split("\n"))
            + "".join("    " + line + "\n" for line in (el("changeNote", "xs:string", "Change note", "Why the record was last changed, retired or replaced.") + f"{i}    </xs:element>\n").rstrip("\n").split("\n"))
            + f'{i}        </xs:sequence>\n{i}    </xs:complexType>\n{i}</xs:element>\n')


TOOLBAR_VIEW = ("                                <defaultView>\n                                    <toolbars>\n"
                "                                        <tabularViewTop>RefHubTableTop</tabularViewTop>\n"
                "                                        <tabularViewRow>RefHubRow</tabularViewRow>\n"
                "                                        <recordTop>RefHubRecordTop</recordTop>\n"
                "                                    </toolbars>\n                                </defaultView>\n")
def trigger_xml(cls):
    return (f'                            <osd:trigger class="{cls}">\n                                <enabled>true</enabled>\n'
            '                            </osd:trigger>\n')


def trigger_of(name):
    return XW_TRIGGER if name in XW_TABLES else TRIGGER


def transform(xsd):
    if EXTENSIONS not in xsd:
        xsd = xsd.replace("            <osd:validation/>\n", f'            <osd:validation/>\n            <osd:extensions class="{EXTENSIONS}"/>\n', 1)

    def one(m):
        ind, name, body = m.group(1), m.group(2), m.group(3)
        if name in EXEMPT:
            return m.group(0)
        if "<tabularViewTop>RefHubTableTop" not in body:
            if "<defaultView>" in body:
                toolbars = TOOLBAR_VIEW.split("<defaultView>\n", 1)[1].split("                                </defaultView>")[0]
                body = body.replace("<defaultView>\n", "<defaultView>\n" + toolbars, 1)
            else:
                body = body.replace("                            </osd:table>\n", TOOLBAR_VIEW + "                            </osd:table>\n", 1)
        if trigger_of(name) not in body:
            body = body.replace("                            </osd:table>\n", "                            </osd:table>\n" + trigger_xml(trigger_of(name)), 1)
        if '<xs:element name="lifecycle"' not in body and name not in NO_LIFECYCLE:
            closing = "                        </xs:sequence>\n                    </xs:complexType>\n"
            k = body.rfind(closing)
            if k < 0:
                raise SystemExit(f"governance_xsd: cannot find the field list of table {name}")
            body = body[:k] + lifecycle(name, 28) + body[k:]
        return f'{ind}<xs:element name="{name}" minOccurs="0" maxOccurs="unbounded">\n{body}{ind}</xs:element>\n'

    return TABLE_RE.sub(one, xsd)


# the names EBX 6.3 accepts (com.orchestranetworks.ui.toolbar.ToolbarLocation); any other fails the whole model
LOCATIONS = {"DATASPACE_VIEW_WORKSPACE", "DATASET_VIEW_NAVIGATION_PANE", "DATASET_VIEW_TOP", "DATASET_NODE", "TABLE_VIEW_TOP", "TABLE_VIEW_ROW",
             "TILE_VIEW", "RECORD_VIEW_TOP", "HIERARCHICAL_VIEW_TOP", "HIERARCHICAL_VIEW_NODE", "ASSOCIATION_TOP", "ASSOCIATION_ROW",
             "WIDGET_SPECIFIC", "PERSPECTIVE_MENU", "CUSTOM_LOCATION", "SIDEBAR"}


def check(xsd):
    missing = []
    for loc in re.findall(r"<location>(\w+)</location>", toolbars_xml()):
        if loc not in LOCATIONS:
            missing.append("toolbar location " + loc + " is not one EBX knows")
    if EXTENSIONS not in xsd:
        missing.append("schema extension " + EXTENSIONS)
    for m in TABLE_RE.finditer(xsd):
        name, body = m.group(2), m.group(3)
        if name in EXEMPT:
            continue
        for what, needle in (("trigger", trigger_of(name)), ("toolbars", "RefHubTableTop"), ("lifecycle", '<xs:element name="lifecycle"')):
            if what == "lifecycle" and name in NO_LIFECYCLE:
                continue
            if needle not in body:
                missing.append(f"{name}: {what}")
    return missing


# ------------------------------------------------------------------ toolbars

def doc(label):
    return ("            <documentation>\n                <localizedDocumentations>\n                    <locale>en_US</locale>\n"
            f"                    <label>{label}</label>\n                </localizedDocumentations>\n            </documentation>\n")


def node(nid, parent, typ, order, inner):
    p = f"        <parent>{parent}</parent>\n" if parent else ""
    o = f"        <ordering>{order}</ordering>\n" if order is not None else ""
    return f"    <toolbarNode>\n        <id>{nid}</id>\n{p}        <type>{typ}</type>\n{o}{inner}    </toolbarNode>\n"


def toolbar(nid, name, location):
    return node(nid, None, "TOOLBAR", None, f"        <toolbar>\n            <name>{name}</name>\n            <location>{location}</location>\n        </toolbar>\n")


def button(nid, parent, order, service, label, icon, layout="TEXT_AND_ICON_LEFT", highlighted=False):
    return node(nid, parent, "ACTION_BUTTON", order,
                "        <actionButton>\n            <service>\n"
                f"                <serviceKey>{service}</serviceKey>\n                <target>c</target>\n"
                "                <modalSize>l</modalSize>\n                <resizable>false</resizable>\n            </service>\n"
                + doc(label).replace("            ", "            ", 1)
                + f"            <display>\n                <layout>{layout}</layout>\n                <icon>\n"
                f"                    <type>css</type>\n                    <reference>{icon}</reference>\n                </icon>\n"
                f"                <highlightedButton>{'true' if highlighted else 'false'}</highlightedButton>\n            </display>\n"
                "        </actionButton>\n")


def separator(nid, parent, order):
    return node(nid, parent, "SEPARATOR", order, "        <separator>\n            <width>20</width>\n        </separator>\n")


def actions_menu(nid, parent, order):
    return (node(nid, parent, "MENU_BUTTON", order, "        <menuButton>\n" + doc("Actions")
                 + "            <display>\n                <layout>TEXT_ONLY</layout>\n                <highlightedButton>false</highlightedButton>\n"
                 "            </display>\n        </menuButton>\n")
            + node(nid + 1, nid, "GROUP_MENU_ITEM", 0,
                   "        <menuGroup>\n            <documentation/>\n            <type>MENU_BUILDER</type>\n            <menuBuilder>\n"
                   "                <menuBuilderKey>@actions_menu_with_separator</menuBuilderKey>\n"
                   "                <filteringPolicy>SMART_FILTERING</filteringPolicy>\n            </menuBuilder>\n        </menuGroup>\n"))


def toolbars_xml():
    m = MODULE
    parts = ["<?xml version='1.0' encoding='UTF-8'?>\n",
             "<!-- Governance toolbars of the Reference Data Hub, generated by tools/governance_xsd.py: do not edit by hand.\n"
             "     A toolbar replaces EBX's default one, so the table and record toolbars re-declare the standard Create and Actions.\n"
             "     The built-in Create (+) shows only to those allowed to write (stewards in the master dataspace); everybody else\n"
             "     uses Request a new record. -->\n<root>\n"]
    # table view: + (direct, stewards), Request a new record, Actions
    parts.append(toolbar(1, "RefHubTableTop", "TABLE_VIEW_TOP"))
    parts.append(button(2, 1, 1000, "@creation", "Create", "ebx_Add", "ICON_ONLY"))
    parts.append(separator(3, 1, 2000))
    parts.append(button(4, 1, 3000, f"{m}@ChangeCreate", "Request a new record", "fa-plus-circle", highlighted=True))
    parts.append(separator(5, 1, 4000))
    parts.append(actions_menu(6, 1, 5000))
    # row: change, where used
    parts.append(toolbar(10, "RefHubRow", "TABLE_VIEW_ROW"))
    parts.append(button(11, 10, 1000, f"{m}@ChangeEdit", "Request a change", "fa-pencil", "ICON_ONLY"))
    parts.append(separator(12, 10, 2000))
    parts.append(button(13, 10, 3000, f"{m}@WhereUsed", "Where used", "fa-sitemap", "ICON_ONLY"))
    # record form: change, retire, delete, where used, Actions
    parts.append(toolbar(20, "RefHubRecordTop", "RECORD_VIEW_TOP"))
    parts.append(button(21, 20, 1000, f"{m}@ChangeEdit", "Request a change", "fa-pencil", highlighted=True))
    parts.append(separator(22, 20, 2000))
    parts.append(button(23, 20, 3000, f"{m}@ChangeRetire", "Retire", "fa-archive"))
    parts.append(separator(24, 20, 4000))
    parts.append(button(25, 20, 5000, f"{m}@ChangeDelete", "Request deletion", "fa-trash"))
    parts.append(separator(26, 20, 6000))
    parts.append(button(27, 20, 7000, f"{m}@WhereUsed", "Where used", "fa-sitemap"))
    parts.append(separator(28, 20, 8000))
    parts.append(actions_menu(29, 20, 9000))
    parts.append("</root>\n")
    return "".join(parts)


def main():
    xsd = open(XSD, encoding="utf-8").read()
    if "--check" in sys.argv:
        missing = check(xsd)
        current = open(TOOLBARS, encoding="utf-8").read() if os.path.exists(TOOLBARS) else ""
        if current != toolbars_xml():
            missing.append("ReferenceDataHub_toolbars.xml is missing or out of date")
        if missing:
            print("governance_xsd: the model lacks: " + "; ".join(missing[:12]) + ("…" if len(missing) > 12 else "")
                  + ". Run python3 tools/governance_xsd.py", file=sys.stderr)
            sys.exit(1)
        print("governance_xsd: model governed")
        return
    new = transform(xsd)
    if new != xsd:
        open(XSD, "w", encoding="utf-8").write(new)
    open(TOOLBARS, "w", encoding="utf-8").write(toolbars_xml())
    left = check(new)
    if left:
        sys.exit("governance_xsd: still missing: " + "; ".join(left))
    tables = len([m for m in TABLE_RE.finditer(new) if m.group(2) not in EXEMPT])
    print(f"governance_xsd: {tables} tables governed ({'changed' if new != xsd else 'already up to date'}); toolbars written")


if __name__ == "__main__":
    main()
