#!/usr/bin/env python3
"""Usage: python3 tools/crosswalk_xsd.py <ReferenceDataHub.xsd>
Inserts the Reference Data Crosswalk tables into ReferenceDataHub.xsd (idempotent), after the hub configuration tables.
Run tools/governance_xsd.py afterwards: it adds the toolbars, the crosswalk trigger and (except on the mapping tables) the lifecycle."""
import re, sys
X = sys.argv[1]
s = open(X, encoding="utf-8").read()
I = " " * 16
TABLES = ["XwCategory", "XwDomain", "XwReferenceValue", "XwValueLabel", "XwAttribute", "XwAttributeValue", "XwApplicationValue", "XwRegistration", "XwHierarchy", "XwHierarchyNode"]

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

def table(name, label, desc, pk, deflabel, fields, trigger=None):
    out = f'{I}<xs:element name="{name}" minOccurs="0" maxOccurs="unbounded">\n{I}    <xs:annotation>\n{I}        <xs:documentation xml:lang="en-US">\n'
    out += f'{I}            <osd:label>{esc(label)}</osd:label>\n{I}            <osd:description>{esc(desc)}</osd:description>\n{I}        </xs:documentation>\n'
    out += f'{I}        <xs:appinfo>\n{I}            <osd:table>\n{I}                <primaryKeys>{pk} </primaryKeys>\n{I}                <defaultLabel>{esc(deflabel)}</defaultLabel>\n{I}            </osd:table>\n' + (f'{I}            <osd:trigger class="{trigger}"/>\n' if trigger else '') + f'{I}        </xs:appinfo>\n{I}    </xs:annotation>\n'
    out += f'{I}    <xs:complexType>\n{I}        <xs:sequence>\n' + "".join(fields) + f'{I}        </xs:sequence>\n{I}    </xs:complexType>\n{I}</xs:element>\n'
    return out

SOURCE_FIELDS = lambda reg: [
    field("source", "Values from", "Where the values come from. Hub: a hub table. Subscription: a provider the organisation subscribes to, loaded by a connector feed. Linked: a table of another dataset (another module's list, read with the caller's permissions and indexed here: code, label and synonyms only). Typed: entered by stewards.", default="Typed", enum=["Hub", "Subscription", "Linked", "Typed"]),
    field("sourceDataspace", "Source dataspace", "Subscription or Linked: dataspace of the table the values are indexed from. Empty: the hub's."),
    field("sourceDataset", "Source dataset", "Subscription or Linked: dataset of that table. Empty: the hub."),
    field("feed", "Feed", "Subscription: the connector accelerator feed (label RefHub:...) that loads the list from the provider into the source table. The provider's key or password is kept by the connector, never here."),
    field("cadence", "Refresh", "Subscription: how often the feed runs.", enum=["DAILY", "WEEKLY", "MONTHLY", "QUARTERLY", "ON_DEMAND"]),
    field("licenceTerms", "Licence", "Subscription: the licence or contract, in words (who may see the list, what may be done with it)."),
    field("redistribution", "Sending to applications", "Subscription: Allowed: any application. Entitled: only the applications named. Internal: never sent to an application (read in EBX only).", enum=["Allowed", "Entitled", "Internal"]),
    field("entitledApplications", "Entitled applications", "Subscription with Entitled: the connector ids of the applications the licence covers, separated by commas."),
    field("licenceRenewal", "Renewal", "Subscription: when the licence ends or renews.", typ="xs:date"),
    field("costOwner", "Cost owner", "Subscription: who pays for the licence."),
    field("codePattern", "Code pattern", "Local and Hybrid domains: codes generated for new values when none is given, e.g. SEG-{0000} (digits padded) or {0} (plain number)."),
] + ([field("simulation", "Simulation", "Subscription: the dry run of the feed made when the request was submitted (records read, errors).")] if reg else [
    field("codeNext", "Next number", "The number the next generated code uses.", "xs:int"),
    field("lastSync", "Last indexed", "When the values were last read from the source table.", typ="xs:dateTime"),
    field("lastSyncResult", "Last indexing", "Created, updated and retired values of the last indexing, or why it failed.")])
DOMAIN = lambda desc: field("domain", "Domain", desc, req=True, fk="/root/XwDomain")
T = []
T.append(table("XwCategory", "Crosswalk: categories", "Groups the crosswalk domains (Geography, Person, Finance…) for browsing and ownership.", "/id", "${./label}", [
    field("id", "Id", req=True), field("label", "Label", req=True), field("description", "Description"),
    field("owner", "Owner", "Team or steward who answers for the category."),
    field("stewardRole", "Steward role", "EBX role whose members decide the mappings of this category's domains in the master dataspace. Empty: the hub's steward role decides for every category (the default: one steward group)."),
    field("order", "Order", typ="xs:int")]))
T.append(table("XwDomain", "Crosswalk: domains", "A list of values. Reference: the enterprise list (its values in Crosswalk: reference values, or a hub table). Application: the same list as one application holds it, mapped to its reference domain.", "/id", "${./label} (${./kind})", [
    field("id", "Id", "Short code, e.g. CNTRY, or NWCRM_CNTRY for an application domain.", req=True), field("label", "Label", req=True),
    field("kind", "Kind", "Reference: the golden list. Application: one application's codes, mapped to a reference domain.", req=True, default="Reference", enum=["Reference", "Application"]),
    field("category", "Category", fk="/root/XwCategory"),
    field("description", "Description"),
    field("parentDomain", "Reference domain", "Application domains only: the reference domain its values map to.", fk="/root/XwDomain"),
    field("application", "Application", "Application domains only: the application, as the id of its connector in the connector catalog."),
    field("applicationDomainName", "Name in the application", "What the application calls the list, e.g. COUNTRY_CD."),
    field("inboundMapping", "Inbound mapping", "Connector mapping that loads the application's values into Crosswalk: application values."),
    field("outboundMapping", "Outbound operation", "Write operation of the application's connector that receives the approved crosswalk (Publish)."),
    field("hubTable", "Hub table", "Reference domains backed by a hub table (e.g. Country): its values are synchronised from it, never typed twice."),
    field("hubCodeField", "Hub code field", "Field of the hub table used as the reference code, e.g. alpha2."),
    field("hubLabelField", "Hub label field", "Field of the hub table used as the label, e.g. name."),
    field("hubAltFields", "Hub alternative fields", "Comma-separated fields whose values also identify a value (other code forms, native or official names), e.g. alpha3,numericCode,nativeName."),
    field("matchPolicy", "Match policy", "Strict: exact codes and names only. Standard: also close spelling and abbreviations. Loose: lower thresholds.", default="Standard", enum=["Strict", "Standard", "Loose"]),
    field("autoApproveAt", "Approve automatically from", "Confidence (0 to 100) from which a proposal is mapped without review; 101 sends everything to review. Sensitive domains are always reviewed.", "xs:int", default="100"),
    field("sensitive", "Sensitive", "The values describe people (gender, marital status…): shown only to those allowed to read the domain, never sent to AI agents' answers in full.", "xs:boolean", default="false"),
    field("standard", "Standard", "Standard the reference list follows, e.g. ISO 3166-1, ISO/IEC 5218, HL7 v3 MaritalStatus."),
    field("languages", "Languages", "Reference domain: the languages every golden value must have a label in, ISO 639-1 separated by commas (e.g. en,fr); the first is the language of the main label. Application domain: the language of the application's labels."),
    field("scope", "Scope", "Reference domains. Global: the list as an external authority publishes it (ISO, GS1, a regulator); its values come only from that publisher, never typed in. Hybrid: a global list plus your own additions (values of origin Local). Local: your organisation's own list, maintained by its stewards.", default="Local", enum=["Global", "Hybrid", "Local"]),
    field("publisher", "Publisher", "Global and Hybrid domains: who publishes the list, e.g. ISO, GLEIF, the European Central Bank."),
    field("sourceUrl", "Source", "Global and Hybrid domains: where the publisher's list is read from."),
    field("owner", "Owner", "Team or person who answers for the list."),
    field("glossaryTerm", "Glossary term", "The business glossary term of the Data Catalog that defines this domain (set on registration when the catalog is installed)."),
    field("registration", "Registration", "The registration request the domain was created by.", fk="/root/XwRegistration")] + SOURCE_FIELDS(False) + [
    field("order", "Order", typ="xs:int")]))
T.append(table("XwReferenceValue", "Crosswalk: reference values", "The golden values of a reference domain, with their language and their place in a hierarchy. Hub-backed domains are synchronised from the hub table.", "/domain /code", "${./code} ${./label}", [
    DOMAIN("A reference domain."), field("code", "Code", req=True), field("label", "Label", req=True),
    field("language", "Language", "Language of the label, ISO 639-1.", default="en"),
    field("golden", "Golden", "The value applications should use. Clear for an alternative that is kept for history.", "xs:boolean", default="true"),
    field("parentCode", "Parent", "Code of the broader value in the same domain (e.g. Common law under Married)."),
    field("synonyms", "Synonyms", "Other names and code forms that mean this value, separated by |. Used by matching."),
    field("hubKey", "Hub record", "Key of the hub record the value comes from (hub-backed domains)."),
    field("origin", "Origin", "Global: from the publisher of the list (synchronised from the hub table or loaded from the publisher). Local: added by your organisation. A Global domain holds only Global values; a Local domain only Local ones.", default="Local", enum=["Global", "Local"]),
    field("order", "Order", typ="xs:int")]))
T.append(table("XwValueLabel", "Crosswalk: value labels", "The label of a reference value in another language (the main label is on the value), with its own synonyms. Used to answer in the caller's language and by matching.", "/domain /code /language", "${./code} ${./language} ${./label}", [
    DOMAIN("The reference domain."), field("code", "Code", "Code of the reference value.", req=True),
    field("language", "Language", "ISO 639-1, optionally with a region: fr, fr-CA.", req=True),
    field("label", "Label", req=True), field("description", "Description"),
    field("synonyms", "Synonyms", "Other names in this language, separated by |. Used by matching.")]))
T.append(table("XwAttribute", "Crosswalk: response attributes", "The attributes a reference value answers with when an application resolves it (Country Code, Status, Province…).", "/domain /name", "${./domain} ${./label}", [
    DOMAIN("A reference domain."), field("name", "Name", "Identifier, e.g. countryCode.", req=True), field("label", "Label", req=True),
    field("type", "Type", default="Text", enum=["Text", "Number", "Date", "Boolean", "Code"]),
    field("required", "Required", "Every golden value must answer it.", "xs:boolean", default="false"),
    field("hubField", "Hub field", "Hub-backed domains: field of the hub table the value is read from, instead of typing it."),
    field("order", "Order", typ="xs:int")]))
T.append(table("XwAttributeValue", "Crosswalk: attribute values", "The answer of one reference value for one response attribute.", "/domain /code /attribute", "${./domain} ${./code} ${./attribute}", [
    DOMAIN("The reference domain."), field("code", "Code", "Code of the reference value.", req=True),
    field("attribute", "Attribute", "Name of the response attribute.", req=True), field("value", "Value")]))
T.append(table("XwApplicationValue", "Crosswalk: application values", "Each code an application holds, as loaded from it, and the reference value it maps to: proposed by matching, approved by a steward.", "/domain /sourceCode", "${./domain} ${./sourceCode}", [
    DOMAIN("The application domain."), field("sourceCode", "Code in the application", req=True),
    field("sourceLabel", "Label in the application"),
    field("status", "Status", "Unmapped: no proposal yet. Proposed: matching found a value, waiting for review. Mapped: approved. Rejected: not to be mapped.", req=True, default="Unmapped", enum=["Unmapped", "Proposed", "Mapped", "Rejected"]),
    field("referenceValue", "Reference value", "The approved value (status Mapped).", fk="/root/XwReferenceValue"),
    field("proposedValue", "Proposed value", "The value matching found.", fk="/root/XwReferenceValue"),
    field("method", "Method", "How the value was found: approved elsewhere, exact code, exact name, close spelling, abbreviation, manual."),
    field("confidence", "Confidence", "0 to 100.", "xs:int"),
    field("candidates", "Other candidates", "Other values matching found, best first: code (confidence)."),
    field("approvedBy", "Approved by"), field("approvedAt", "Approved at", typ="xs:dateTime"),
    field("firstSeen", "First seen", typ="xs:dateTime"), field("lastSeen", "Last seen", typ="xs:dateTime"),
    field("occurrences", "Loads", "How many loads carried the code.", "xs:int"),
    field("note", "Note")]))
T.append(table("XwRegistration", "Crosswalk: registrations", "Requests to register a new reference domain (Global, Hybrid or Local), from the hub page, the REST API or an AI agent through MCP. A reference data steward other than the requester approves or rejects each one in the workflow RefDataRegistration; approval creates the domain. Written by the module only: this table is the audit trail.", "/id", "${./id} ${./domainId}", [
    field("id", "Request", "REG- followed by the date, time and a sequence number.", req=True),
    field("domainId", "Domain id", "Id of the domain to create, e.g. INCOTERMS.", req=True),
    field("label", "Label", req=True),
    field("scope", "Scope", "Global, Hybrid or Local (see Crosswalk: domains).", req=True, enum=["Global", "Hybrid", "Local"]),
    field("category", "Category", fk="/root/XwCategory"),
    field("description", "Description", "What the list is for, in business words (becomes the glossary definition)."),
    field("standard", "Standard", "The standard the list follows, e.g. Incoterms 2020."),
    field("publisher", "Publisher"), field("sourceUrl", "Source"),
    field("hubTable", "Hub table", "Global or Hybrid: the hub table the global values are synchronised from."),
    field("hubCodeField", "Hub code field"), field("hubLabelField", "Hub label field"), field("hubAltFields", "Hub alternative fields"),
    field("languages", "Languages", "ISO 639-1, separated by commas; the first is the language of the main label.", default="en"),
    field("owner", "Owner"),
    field("sensitive", "Sensitive", "The values describe people.", "xs:boolean", default="false"),
    field("initialValues", "Initial values", "Local or Hybrid: values to create with the domain, one per line: code|label|synonyms (synonyms separated by commas)."),
    field("reason", "Reason", "Why the list is needed."),
    field("status", "Status", "Submitted: waiting for a steward. Registered: approved and created. Rejected: refused or withdrawn by the requester. Blocked: could not be created (the reason is in Outcome).", req=True, default="Submitted", enum=["Submitted", "Registered", "Rejected", "Blocked"]),
    field("requester", "Requested by"), field("channel", "Channel", "Hub page, REST API or MCP (AI agent).", enum=["Hub page", "REST API", "MCP"]),
    field("submittedAt", "Submitted at", typ="xs:dateTime"),
    field("decidedBy", "Decided by"), field("decidedAt", "Decided at", typ="xs:dateTime"), field("decisionNote", "Decision note"),
    field("processInstance", "Workflow", "Id of the RefDataRegistration process instance."),
    field("outcome", "Outcome", "What approval created, or why the request was blocked.")] + SOURCE_FIELDS(True), trigger="com.on.ebx.refdata.crosswalk.RegistrationTrigger"))
T.append(table("XwHierarchy", "Crosswalk: hierarchies", "Alternative hierarchies of a reference domain (the default one is the Parent of each value): sales regions over countries, reporting groups over cost categories. Edited by stewards in the hub page or through the API.", "/domain /id", "${./domain} ${./label}", [
    DOMAIN("The reference domain the hierarchy arranges."), field("id", "Id", "Short code, e.g. SALES_REGIONS.", req=True), field("label", "Label", req=True),
    field("description", "Description"), field("owner", "Owner"), field("order", "Order", typ="xs:int")]))
T.append(table("XwHierarchyNode", "Crosswalk: hierarchy nodes", "The place of a value in an alternative hierarchy: its parent there and its order among its siblings. A node can be a value of the domain or a grouping that exists only in the hierarchy (e.g. EMEA).", "/domain /hierarchy /code", "${./hierarchy} ${./code}", [
    DOMAIN("The reference domain."), field("hierarchy", "Hierarchy", "Id of the hierarchy.", req=True), field("code", "Code", "A code of the domain, or of a grouping node.", req=True),
    field("label", "Label", "Grouping nodes: their label (values show their own)."), field("parentCode", "Parent", "Code of the parent node; empty at the top."),
    field("order", "Order", typ="xs:int")]))
block = "".join(T)
for n in TABLES:
    s = re.sub(r'(?ms)^ {16}<xs:element name="%s" minOccurs="0" maxOccurs="unbounded">\n.*?^ {16}</xs:element>\n' % n, "", s)
m = re.search(r'(?ms)^ {16}<xs:element name="ClassificationLevel" minOccurs="0" maxOccurs="unbounded">\n.*?^ {16}</xs:element>\n', s)
s = s[:m.end()] + block + s[m.end():]
open(X, "w", encoding="utf-8").write(s)
print("ok")
