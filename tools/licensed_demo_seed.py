#!/usr/bin/env python3
"""Generates www/refhub/seed/demo-licensed.json: the licensed-list demo of the hub (fictional data only).

"Lakeshore Business Data" is an invented provider and "Lakeshore Industry Codes" an invented, licensed code list
(8 sectors, 24 groups, 120 activities). It stands in for a commercial list a customer subscribes to, so the hub can
show what a public feed cannot: a licence that lets one application receive the list and refuses another, a renewal
date, a cost owner, and the organisation's own sub-codes added to the provider's list (Hybrid).

The file holds the connector-accelerator configuration (a sample-file connector whose stored file is the list, and
the feed that loads it into the crosswalk values of domain DEMO_LAKESHORE), the rows themselves, and the registration
the demo submits. Run it again to regenerate (deterministic); the gate checks it is up to date with --check.
"""
import base64
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "ebx-reference-data", "src", "main", "webapp", "www", "refhub", "seed", "demo-licensed.json")

DOMAIN = "DEMO_LAKESHORE"
PROVIDER = "Lakeshore Business Data (fictional)"
FEED = "RefHub: Lakeshore industry codes (fictional licensed demo)"
CONNECTOR = "LakeshoreDemo"

# sector -> groups -> activities; every name is generic and invented for the demo
TREE = [
    ("Agriculture and food", [
        ("Crop farming", ["Grain growing", "Vegetable growing", "Fruit orchards", "Greenhouse crops", "Seed production"]),
        ("Livestock", ["Dairy farming", "Poultry farming", "Cattle raising", "Aquaculture", "Animal feed supply"]),
        ("Food processing", ["Bakery products", "Dairy processing", "Meat processing", "Beverage production", "Packaged foods"]),
    ]),
    ("Manufacturing", [
        ("Metals and machinery", ["Metal fabrication", "Industrial machinery", "Machine tools", "Pumps and valves", "Agricultural machinery"]),
        ("Electronics", ["Electronic components", "Circuit boards", "Sensors and controls", "Consumer electronics", "Medical devices"]),
        ("Materials", ["Paper and packaging", "Plastics", "Glass and ceramics", "Textiles", "Paints and coatings"]),
    ]),
    ("Construction and real estate", [
        ("Building construction", ["Residential building", "Commercial building", "Renovation", "Prefabricated buildings", "Building inspection"]),
        ("Civil engineering", ["Roads and bridges", "Water networks", "Energy networks", "Rail works", "Site preparation"]),
        ("Real estate", ["Property development", "Property management", "Real estate agencies", "Facility services", "Property valuation"]),
    ]),
    ("Trade and distribution", [
        ("Wholesale", ["Food wholesale", "Industrial supplies", "Electrical wholesale", "Pharmaceutical wholesale", "Building materials"]),
        ("Retail", ["Grocery stores", "Clothing stores", "Home and garden", "Online retail", "Specialty stores"]),
        ("Vehicle trade", ["New vehicle sales", "Used vehicle sales", "Vehicle parts", "Vehicle repair", "Fuel stations"]),
    ]),
    ("Transport and logistics", [
        ("Freight transport", ["Road freight", "Rail freight", "Sea freight", "Air freight", "Courier services"]),
        ("Passenger transport", ["Urban transit", "Coach services", "Taxi services", "Passenger rail", "Ferry services"]),
        ("Warehousing", ["General warehousing", "Cold storage", "Distribution centres", "Port services", "Freight forwarding"]),
    ]),
    ("Information and communication", [
        ("Software", ["Business software", "Software services", "Data hosting", "Cyber security", "Games"]),
        ("Telecommunications", ["Mobile networks", "Fixed networks", "Satellite services", "Network equipment", "Internet access"]),
        ("Media", ["Publishing", "Broadcasting", "Film and video", "Advertising", "Market research"]),
    ]),
    ("Financial and professional services", [
        ("Finance", ["Retail banking", "Corporate banking", "Insurance", "Asset management", "Payment services"]),
        ("Professional services", ["Legal services", "Accounting", "Management consulting", "Engineering services", "Architecture"]),
        ("Business support", ["Staffing services", "Cleaning services", "Security services", "Call centres", "Translation services"]),
    ]),
    ("Public services, health and education", [
        ("Health", ["Hospitals", "Clinics", "Dental practices", "Laboratories", "Home care"]),
        ("Education", ["Primary schools", "Secondary schools", "Higher education", "Vocational training", "Language schools"]),
        ("Public administration", ["Local government", "Regional government", "Public utilities", "Emergency services", "Cultural institutions"]),
    ]),
]


def rows():
    out = []
    for s, (sector, groups) in enumerate(TREE, 1):
        sc = "LS-%d0" % s
        out.append({"code": sc, "name": sector, "parent": "", "level": "Sector"})
        for g, (group, activities) in enumerate(groups, 1):
            gc = "LS-%d0%d0" % (s, g)
            out.append({"code": gc, "name": group, "parent": sc, "level": "Group"})
            for a, activity in enumerate(activities, 1):
                out.append({"code": "LS-%d0%d0%02d" % (s, g, a), "name": activity, "parent": gc, "level": "Activity"})
    return out


def rule(position, target, source=None, transformation=None):
    r = {"position": position, "targetPath": target, "policy": "ALWAYS", "active": True}
    if source:
        r["sourcePath"] = source
    if transformation:
        r["transformation"] = transformation
    return r


def document():
    data = rows()
    payload = base64.b64encode(json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")).decode("ascii")
    return {
        "about": "Licensed-list demo of the Reference Data Hub. Every name, code and provider here is fictional.",
        "domain": DOMAIN,
        "provider": PROVIDER,
        "feed": FEED,
        "config": {
            "format": "ebx-connectors-config",
            "version": 1,
            "connectors": [{
                "id": CONNECTOR,
                "label": "Lakeshore Business Data (fictional demo provider)",
                "type": "sample-file",
                "baseUrl": "https://lakeshore.sample-file.local/data",
                "authType": "NONE",
                "active": True,
                "trust": 50,
                "pricing": "PAID",
                "pricingNote": "Fictional licensed provider for the hub's demo: the list is stored on the connector, nothing is called.",
                "description": "Stands in for a commercial industry code list a customer subscribes to (licence, renewal, cost owner).",
                "secrets": {"apiKey": False, "password": False},
                "properties": {"format": "json"},
            }],
            "mappings": [{
                "connector": CONNECTOR,
                "operation": "read",
                "direction": "INBOUND",
                "label": FEED,
                "dataspace": "ReferenceData",
                "dataset": "ReferenceDataHub",
                "tablePath": "/root/XwReferenceValue",
                "active": True,
                "deleteMissing": False,
                "itemsPath": "rows",
                "keyPredicate": "./domain='" + DOMAIN + "' and ./code='${code}'",
                "createIfMissing": True,
                "loadMode": "FULL",
                "maxAttempts": 3,
                "retryDelayMinutes": 30,
                "provenance": True,
                "batchSize": 500,
                "logEveryRecord": False,
                "inputs": {"path": "lakeshore-industry-codes"},
                "rules": [
                    rule(10, "./domain", transformation="constant(" + DOMAIN + ")"),
                    rule(20, "./code", "code", "trim|upper"),
                    rule(30, "./label", "name", "trim"),
                    rule(40, "./parentCode", "parent", "trim"),
                    rule(50, "./language", transformation="constant(en)"),
                    rule(60, "./origin", transformation="constant(Global)"),
                ],
                "children": [],
            }],
        },
        "sampleData": "data:application/json;name=lakeshore-industry-codes.json;base64," + payload,
        "rows": len(data),
        "registration": {
            "domainId": DOMAIN,
            "label": "Lakeshore industry codes (licensed, demo)",
            "scope": "Hybrid",
            "description": "A licensed industry classification (fictional) with the organisation's own sub-codes",
            "publisher": PROVIDER,
            "source": "Subscription",
            "feed": FEED,
            "cadence": "MONTHLY",
            "licenceTerms": "Fictional demo licence: CRM use only; renewal yearly",
            "redistribution": "Entitled",
            "entitledApplications": "Northwind",
            "costOwner": "Data office",
            "codePattern": "LAK-{000}",
            "reason": "Licensed-list demo",
        },
        "localSubCodes": [
            {"label": "Online grocery delivery", "parentCode": "LS-402004"},
            {"label": "Refurbished electronics", "parentCode": "LS-202004"},
        ],
    }


def main():
    text = json.dumps(document(), ensure_ascii=False, indent=1) + "\n"
    if "--check" in sys.argv:
        current = open(OUT, encoding="utf-8").read() if os.path.exists(OUT) else ""
        if current != text:
            print("demo-licensed.json is out of date: run tools/licensed_demo_seed.py")
            sys.exit(1)
        print("demo-licensed.json up to date")
        return
    with open(OUT, "w", encoding="utf-8") as f:
        f.write(text)
    print("%s (%d codes)" % (OUT, len(rows())))


if __name__ == "__main__":
    main()
