#!/usr/bin/env python3
"""Writes the Reference Data Crosswalk demo seed: ebx-reference-data/src/main/webapp/www/refhub/seed/crosswalk.json.

Demo data only: four fictional applications (Northwind CRM, Tailspin ERP, Contoso Billing, Fabrikam HR), each a
sample-file connector of the connector accelerator holding the codes it uses, loaded by one inbound mapping per
application into Crosswalk: application values. Reference lists: countries and currencies (synchronised from the hub's
ISO tables), gender (HL7 FHIR AdministrativeGender with the ISO/IEC 5218 codes), marital status (HL7 v3 MaritalStatus),
identity document types. Run it after changing the demo; Setup › Crosswalk demo installs the file.
"""
import base64, gettext, json, os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "ebx-reference-data/src/main/webapp/www/refhub/seed/crosswalk.json")


def row(**kw):
    return {"content": {k: {"content": v} for k, v in kw.items() if v is not None}}


CATEGORIES = [row(id="GEO", label="Geography", description="Countries and places", owner="Reference data team", order=1),
              row(id="FIN", label="Finance", description="Currencies and money", owner="Finance data office", order=2),
              row(id="PERSON", label="Person", description="Attributes of people: handled as sensitive", owner="HR data office", order=3),
              row(id="IDENT", label="Identity", description="Identity documents", owner="Compliance", order=4)]

REF = [
    row(id="CNTRY", label="Country", kind="Reference", category="GEO", standard="ISO 3166-1", hubTable="Country", hubCodeField="alpha2",
        hubLabelField="name", hubAltFields="alpha3,numericCode,nativeName", matchPolicy="Standard", autoApproveAt=100, sensitive=False, order=1, languages="en,fr",
        description="The enterprise country list: the hub's ISO 3166-1 table, never typed twice."),
    row(id="CUR", label="Currency", kind="Reference", category="FIN", standard="ISO 4217", hubTable="Currency", hubCodeField="code",
        hubLabelField="name", hubAltFields="numericCode", matchPolicy="Standard", autoApproveAt=100, sensitive=False, order=2, languages="en,fr",
        description="The enterprise currency list: the hub's ISO 4217 table."),
    row(id="GENDER", label="Administrative gender", kind="Reference", category="PERSON", standard="HL7 FHIR AdministrativeGender; ISO/IEC 5218 codes",
        matchPolicy="Standard", autoApproveAt=101, sensitive=True, order=3, languages="en,fr",
        description="Administrative gender for records about people. Every mapping is reviewed by a steward."),
    row(id="MARITAL", label="Marital status", kind="Reference", category="PERSON", standard="HL7 v3 MaritalStatus", matchPolicy="Standard",
        autoApproveAt=101, sensitive=True, order=4, languages="en,fr", description="Marital status for records about people. Every mapping is reviewed by a steward."),
    row(id="IDDOC", label="Identity document type", kind="Reference", category="IDENT", standard="Enterprise list", matchPolicy="Standard",
        autoApproveAt=100, sensitive=False, order=5, languages="en,fr", description="Types of identity documents accepted by the enterprise."),
]

VALUES = {
    "GENDER": [("male", "Male", "1|man", None), ("female", "Female", "2|woman", None), ("other", "Other", None, None),
               ("unknown", "Unknown", "0|not known", None), ("not-applicable", "Not applicable", "9", None)],
    "MARITAL": [("A", "Annulled", None, None), ("D", "Divorced", "Div", None), ("I", "Interlocutory", None, None),
                ("L", "Legally Separated", "Separated", None), ("M", "Married", None, None), ("C", "Common Law", None, "M"),
                ("P", "Polygamous", None, "M"), ("T", "Domestic partner", "Civil partnership|Registered partner", None),
                ("U", "unmarried", "Not married", None), ("S", "Never Married", "Single", "U"), ("W", "Widowed", "Widow|Widower", None)],
    "IDDOC": [("PPT", "Passport", None, None), ("NID", "National identity card", "National ID|Identity card|ID card", None),
              ("DL", "Driving licence", "Driving license|Driver's license|Driver licence", None), ("RP", "Residence permit", None, None),
              ("BC", "Birth certificate", None, None)],
}
REF_VALUES = [row(domain=d, code=c, label=l, language="en", golden=True, parentCode=p, synonyms=s, order=i + 1)
              for d, vals in VALUES.items() for i, (c, l, s, p) in enumerate(vals)]

# French labels: hand-written for the typed lists; for countries and currencies the iso-codes translations (pycountry,
# LGPL-2.1), installed only for the codes the hub holds.
FR = {
    "GENDER": [("male", "Masculin", "homme"), ("female", "Féminin", "femme"), ("other", "Autre", None), ("unknown", "Inconnu", "non connu"),
               ("not-applicable", "Sans objet", "non applicable")],
    "MARITAL": [("A", "Annulé", None), ("D", "Divorcé", "Divorcée"), ("I", "Interlocutoire", None), ("L", "Séparé légalement", "Séparé|Séparée"),
                ("M", "Marié", "Mariée"), ("C", "Union libre", "Concubinage"), ("P", "Polygame", None), ("T", "Partenaire domestique", "PACS|Pacsé|Union civile"),
                ("U", "Non marié", None), ("S", "Célibataire", "Jamais marié"), ("W", "Veuf", "Veuve")],
    "IDDOC": [("PPT", "Passeport", None), ("NID", "Carte nationale d'identité", "Carte d'identité|CNI"), ("DL", "Permis de conduire", None),
              ("RP", "Titre de séjour", "Carte de séjour|Permis de séjour"), ("BC", "Acte de naissance", None)],
}
VALUE_LABELS = [row(domain=d, code=c, language="fr", label=l, synonyms=syn) for d, vals in FR.items() for c, l, syn in vals]
try:
    import pycountry
    t = gettext.translation("iso3166-1", pycountry.LOCALES_DIR, languages=["fr"])
    VALUE_LABELS += [row(domain="CNTRY", code=c.alpha_2, language="fr", label=t.gettext(c.name)) for c in pycountry.countries]
    t = gettext.translation("iso4217", pycountry.LOCALES_DIR, languages=["fr"])
    VALUE_LABELS += [row(domain="CUR", code=c.alpha_3, language="fr", label=t.gettext(c.name)) for c in pycountry.currencies]
except ImportError:
    raise SystemExit("pip install pycountry (French country and currency names)")

ATTRS = [
    row(domain="CNTRY", name="countryCode3", label="Country code (alpha-3)", type="Code", required=True, hubField="alpha3", order=1),
    row(domain="CNTRY", name="numeric", label="Numeric code", type="Code", hubField="numericCode", order=2),
    row(domain="CNTRY", name="status", label="Status", type="Text", hubField="lifecycle/status", order=3),
    row(domain="CNTRY", name="capital", label="Capital", type="Text", hubField="capital", order=4),
    row(domain="CNTRY", name="currency", label="Main currency", type="Code", hubField="primaryCurrency", order=5),
    row(domain="CUR", name="numeric", label="Numeric code", type="Code", hubField="numericCode", order=1),
    row(domain="CUR", name="symbol", label="Symbol", type="Text", hubField="symbol", order=2),
    row(domain="CUR", name="status", label="Status", type="Text", hubField="lifecycle/status", order=3),
    row(domain="GENDER", name="iso5218", label="ISO/IEC 5218 code", type="Code", required=True, order=1),
    row(domain="MARITAL", name="partnered", label="Living with a partner", type="Boolean", order=1),
    row(domain="IDDOC", name="travelDocument", label="Valid for travel", type="Boolean", order=1),
    row(domain="IDDOC", name="photo", label="Carries a photo", type="Boolean", order=2),
]
ATTR_VALUES = [row(domain="GENDER", code=c, attribute="iso5218", value=v) for c, v in
               [("male", "1"), ("female", "2"), ("unknown", "0"), ("not-applicable", "9")]]
ATTR_VALUES += [row(domain="MARITAL", code=c, attribute="partnered", value=v) for c, v in
                [("M", "true"), ("C", "true"), ("P", "true"), ("T", "true"), ("D", "false"), ("S", "false"), ("W", "false"), ("L", "false"), ("A", "false"), ("U", "false")]]
ATTR_VALUES += [row(domain="IDDOC", code=c, attribute=a, value=v) for c, a, v in
                [("PPT", "travelDocument", "true"), ("PPT", "photo", "true"), ("NID", "travelDocument", "true"), ("NID", "photo", "true"),
                 ("DL", "travelDocument", "false"), ("DL", "photo", "true"), ("RP", "travelDocument", "false"), ("RP", "photo", "true"),
                 ("BC", "travelDocument", "false"), ("BC", "photo", "false")]]

# ------------------------------------------------------------------ fictional applications
LANG = {"ContosoBilling": "fr"}
CAT = {"CNTRY": "GEO", "CUR": "FIN", "GENDER": "PERSON", "MARITAL": "PERSON", "IDDOC": "IDENT"}
APPS = {
    "NorthwindCRM": ("Northwind CRM", "NWCRM", 98, {
        "CNTRY": ("COUNTRY_ISO3", [("USA", "United States"), ("FRA", "France"), ("DEU", "Germany"), ("GBR", "United Kingdom"), ("ESP", "Spain"),
                                    ("ITA", "Italy"), ("CAN", "Canada"), ("MEX", "Mexico"), ("JPN", "Japan"), ("IND", "India")]),
        "CUR": ("CURRENCY", [("USD", "US Dollar"), ("EURO", "Euro"), ("GBP", "Pound"), ("JPY", "Yen"), ("CAD", "Canadian Dollar")]),
        "GENDER": ("GENDER", [("Male", None), ("Female", None), ("Unknown", None), ("Prefer not to say", None)]),
        "MARITAL": ("MARITAL_STATUS", [("Single", None), ("Married", None), ("Divorced", None), ("Widowed", None), ("Separated", None)]),
        "IDDOC": ("ID_TYPE", [("Passport", None), ("National ID", None), ("Driver's License", None)]),
    }),
    "TailspinERP": ("Tailspin ERP", "TSERP", 98, {
        "CNTRY": ("LAND1", [("US", "United States"), ("FR", "France"), ("DE", "Germany"), ("GB", "Great Britain"), ("ES", "Spain"), ("IT", "Italy"),
                            ("CA", "Canada"), ("CN", "China"), ("BR", "Brazil"), ("AU", "Australia")]),
        "CUR": ("WAERS_NUM", [("840", "USD"), ("978", "EUR"), ("826", "GBP"), ("392", "JPY"), ("124", "CAD")]),
    }),
    "ContosoBilling": ("Contoso Billing", "CTB", 100, {  # a French-language application: its labels are in French
        "CNTRY": ("CTRY_ID", [("C001", "États-Unis d'Amérique"), ("C002", "France"), ("C003", "Allemagne"), ("C004", "Royaume-Uni"),
                              ("C005", "Espagne"), ("C006", "Itlaie"), ("C007", "Côte d'Ivoire"), ("C008", "Hollande")]),
        "CUR": ("CCY_NAME", [("EUR-1", "Euro"), ("USD-1", "Dollar américain"), ("GBP-1", "Livre sterling"), ("JPY-1", "Yen")]),
    }),
    "FabrikamHR": ("Fabrikam HR", "FHR", 101, {
        "CNTRY": ("NATIONALITY", [("U.S.A.", None), ("FRAN", None), ("GERM", None), ("U.K.", None), ("MEX", None), ("Holland", None)]),
        "GENDER": ("SEX", [("M", "Male"), ("F", "Female"), ("X", "Non-binary"), ("U", "Undisclosed")]),
        "MARITAL": ("MAR_STAT", [("S", "Single"), ("M", "Married"), ("D", "Divorced"), ("W", "Widowed"), ("P", "Partner")]),
        "IDDOC": ("DOC_TYPE", [("PASS", "Passport"), ("ID", "Identity card"), ("DRV", "Driving permit"), ("RES", "Residence card")]),
    }),
}

CONNECTORS, MAPPINGS, APP_DOMAINS, SAMPLES, VALUES_BY_DOMAIN = [], [], [], {}, {}
for cid, (label, prefix, auto, lists) in APPS.items():
    lines = ["domain;code;label"]
    for ref, (appname, codes) in lists.items():
        dom = f"{prefix}_{ref}"
        mapping_label = f"Crosswalk: {label} codes"
        APP_DOMAINS.append(row(id=dom, label=f"{label} · {appname}", kind="Application", parentDomain=ref, application=cid,
                               applicationDomainName=appname, inboundMapping=mapping_label, matchPolicy="Standard",
                               autoApproveAt=101 if ref in ("GENDER", "MARITAL") else auto, category=CAT[ref], languages=LANG.get(cid, "en"),
                               sensitive=ref in ("GENDER", "MARITAL"), description=f"The {appname} list of {label} (demo application)."))
        VALUES_BY_DOMAIN[dom] = [{"code": c, "label": l} for c, l in codes]
        for c, l in codes:
            lines.append(f"{dom};{c};{l or ''}")
    name = label.replace(" ", "_") + "_codes"
    csv = ("\r\n".join(lines) + "\r\n").encode("utf-8")
    SAMPLES[cid] = "data:text/csv;name=" + name + ".csv;base64," + base64.b64encode(csv).decode()
    CONNECTORS.append({"id": cid, "label": label + " (demo application)", "type": "sample-file", "baseUrl": f"https://{cid.lower()}.sample-file.local/data",
                       "authType": "NONE", "connectTimeoutMs": 10000, "readTimeoutMs": 30000, "active": True, "trust": 50, "pricing": "FREE",
                       "pricingNote": "Fictional application for the Reference Data Crosswalk demo.",
                       "description": f"Fictional application {label}: the code lists it uses, as an uploaded sample file (demo data only).",
                       "secrets": {"apiKey": False, "password": False}, "properties": {}})
    rules = [("domain", "./domain", "trim", "ALWAYS"), ("code", "./sourceCode", "trim", "ALWAYS"), ("label", "./sourceLabel", "trim", "ALWAYS"),
             (None, "./firstSeen", "now", "IF_EMPTY"), (None, "./lastSeen", "now", "ALWAYS"), (None, "./status", "constant(Unmapped)", "IF_EMPTY")]
    MAPPINGS.append({"connector": cid, "operation": "read", "direction": "INBOUND", "label": mapping_label, "dataspace": "ReferenceData",
                     "dataset": "ReferenceDataHub", "tablePath": "/root/XwApplicationValue", "active": True, "deleteMissing": False,
                     "keyPredicate": "./domain='${domain}' and ./sourceCode='${code}'", "createIfMissing": True, "loadMode": "FULL",
                     "maxAttempts": 1, "retryDelayMinutes": 30, "provenance": True, "batchSize": 500, "logEveryRecord": False,
                     "inputs": {"path": name, "separator": ";"},
                     "rules": [dict({"position": 10 * (i + 1), "targetPath": t, "transformation": tr, "policy": p, "active": True},
                                    **({"sourcePath": s} if s else {})) for i, (s, t, tr, p) in enumerate(rules)], "children": []})

seed = {"format": "refhub-crosswalk", "version": 1,
        "note": "Demo data only: fictional applications. Installed by Setup › Crosswalk demo (tables, then connectors, then loads).",
        "XwCategory": CATEGORIES, "XwDomainReference": REF, "XwDomainApplication": APP_DOMAINS, "XwReferenceValue": REF_VALUES,
        "XwValueLabel": VALUE_LABELS, "XwAttribute": ATTRS, "XwAttributeValue": ATTR_VALUES,
        "connectors": {"format": "ebx-connectors-config", "version": 1, "connectors": CONNECTORS, "mappings": MAPPINGS},
        "samples": SAMPLES, "values": VALUES_BY_DOMAIN}
json.dump(seed, open(OUT, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print(f"{OUT}: {len(REF)} reference domains, {len(APP_DOMAINS)} application domains, {len(REF_VALUES)} typed values, {len(VALUE_LABELS)} French labels, {len(CONNECTORS)} applications")
