#!/usr/bin/env python3
"""Load benchmark of the Reference Data Hub REST API and MCP server (read paths only; nothing is written).

Usage:  EBX_AUTH=user:password python3 tools/bench.py <base-url> [--levels 1,8,32] [--seconds 20] [--json out.json]

For every concurrency level it runs a weighted mix of the calls an integration makes (lookups, validations, searches,
pages, hierarchy, currency conversion, GS1 parsing, MCP tool calls) for --seconds, then prints, per call and overall:
requests, errors, throughput (req/s) and latency p50 / p95 / p99 / max in milliseconds. Standard library only.
The credentials are read from EBX_AUTH and never printed.
"""
import argparse
import base64
import json
import os
import random
import statistics
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

MIX = [
    # (name, weight, method, path, body)
    ("lookup country", 20, "GET", "/v1/lookup/country/{country}", None),
    ("lookup currency", 10, "GET", "/v1/lookup/currency/{currency}", None),
    ("lookup icd10", 10, "GET", "/v1/lookup/icd10/{icd}", None),
    ("validate gtin", 10, "GET", "/v1/validate/gtin?value=00300744341194", None),
    ("validate lei", 5, "GET", "/v1/validate/lei?value=5493001KJTIIGC8Y1R12", None),
    ("search icd10", 10, "GET", "/v1/tables/Icd10Cm/records?q={term}&limit=20", None),
    ("page countries", 5, "GET", "/v1/tables/Country/records?limit=200", None),
    ("record country", 5, "GET", "/v1/tables/Country/records/{country2}", None),
    ("hierarchy icd10", 5, "GET", "/v1/hierarchy/Icd10Cm/E11", None),
    ("fx convert", 10, "GET", "/v1/fx/convert?from=USD&to={currency}&amount=100", None),
    ("gs1 parse", 5, "GET", "/v1/gs1/parse?data=" + urllib.parse.quote("(01)00300744341194(17)281231(10)LOT1"), None),
    ("sources", 2, "GET", "/v1/sources", None),
    ("mcp lookup", 8, "POST", "/mcp", {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                                       "params": {"name": "refdata_lookup", "arguments": {"type": "country", "code": "{country}"}}}),
]
COUNTRIES = ["FR", "DE", "US", "JP", "BR", "IN", "ZA", "CA", "GB", "IT", "ES", "MX", "CN", "AU", "NG"]
ALPHA3 = ["FRA", "DEU", "USA", "JPN", "BRA", "IND", "ZAF", "CAN", "GBR", "ITA", "ESP", "MEX", "CHN", "AUS", "NGA"]
CURRENCIES = ["EUR", "JPY", "GBP", "CHF", "CAD", "AUD", "CNY", "INR", "BRL", "ZAR"]
ICD = ["E11.9", "I10", "J45.909", "E08", "A00", "C50", "F32.9", "M54.5"]
TERMS = ["diabetes", "asthma", "fracture", "hypertension", "infection", "neoplasm"]


def fill(text, rnd):
    return (text.replace("{country}", rnd.choice(ALPHA3 + COUNTRIES)).replace("{country2}", rnd.choice(COUNTRIES))
            .replace("{currency}", rnd.choice(CURRENCIES)).replace("{icd}", rnd.choice(ICD)).replace("{term}", rnd.choice(TERMS)))


def percentile(values, p):
    if not values:
        return 0.0
    values = sorted(values)
    k = (len(values) - 1) * p
    f = int(k)
    c = min(f + 1, len(values) - 1)
    return values[f] + (values[c] - values[f]) * (k - f)


def run_level(api, auth, level, seconds, seed):
    weights = [m[1] for m in MIX]
    lock = threading.Lock()
    results = {m[0]: {"lat": [], "err": 0} for m in MIX}
    stop = time.monotonic() + seconds
    opener = urllib.request.build_opener(urllib.request.HTTPHandler(), urllib.request.HTTPSHandler())

    def worker(i):
        rnd = random.Random(seed * 1000 + i)
        while time.monotonic() < stop:
            name, _, method, path, body = rnd.choices(MIX, weights)[0]
            data = None
            headers = {"Authorization": auth, "Accept": "application/json"}
            if body is not None:
                data = fill(json.dumps(body), rnd).encode()
                headers["Content-Type"] = "application/json"
            req = urllib.request.Request(api + fill(path, rnd), data=data, method=method, headers=headers)
            t0 = time.perf_counter()
            ok = True
            try:
                with opener.open(req, timeout=30) as r:
                    payload = r.read()
                    if body is not None and b'"isError":true' in payload:
                        ok = False
            except urllib.error.HTTPError as e:
                ok = e.code < 500 and e.code != 429
                e.read()
            except Exception:
                ok = False
            ms = (time.perf_counter() - t0) * 1000
            with lock:
                results[name]["lat"].append(ms)
                if not ok:
                    results[name]["err"] += 1

    threads = [threading.Thread(target=worker, args=(i,), daemon=True) for i in range(level)]
    t_start = time.monotonic()
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    elapsed = time.monotonic() - t_start
    return results, elapsed


def summarize(results, elapsed):
    rows = []
    every = []
    errors = 0
    for name, r in results.items():
        lat = r["lat"]
        every += lat
        errors += r["err"]
        if lat:
            rows.append({"call": name, "requests": len(lat), "errors": r["err"], "p50": percentile(lat, .5),
                         "p95": percentile(lat, .95), "p99": percentile(lat, .99), "max": max(lat)})
    total = {"call": "ALL", "requests": len(every), "errors": errors, "rps": len(every) / elapsed if elapsed else 0,
             "p50": percentile(every, .5), "p95": percentile(every, .95), "p99": percentile(every, .99),
             "max": max(every) if every else 0, "mean": statistics.mean(every) if every else 0}
    return rows, total


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("base")
    ap.add_argument("--levels", default="1,8,32")
    ap.add_argument("--seconds", type=float, default=20)
    ap.add_argument("--warmup", type=float, default=5)
    ap.add_argument("--json")
    a = ap.parse_args()
    creds = os.environ.get("EBX_AUTH", "")
    if ":" not in creds:
        sys.exit("set EBX_AUTH=user:password (read from the environment, never printed)")
    auth = "Basic " + base64.b64encode(creds.encode()).decode()
    api = a.base.rstrip("/") + "/ebx-reference-data/rest"
    print(f"warm-up {a.warmup:.0f} s ...", flush=True)
    run_level(api, auth, 4, a.warmup, 0)
    report = {"base": a.base, "seconds": a.seconds, "levels": []}
    for level in [int(x) for x in a.levels.split(",") if x.strip()]:
        results, elapsed = run_level(api, auth, level, a.seconds, level)
        rows, total = summarize(results, elapsed)
        report["levels"].append({"concurrency": level, "total": total, "calls": rows})
        print(f"\nconcurrency {level}: {total['requests']} requests in {elapsed:.1f} s = {total['rps']:.0f} req/s, "
              f"{total['errors']} errors, p50 {total['p50']:.1f} ms, p95 {total['p95']:.1f} ms, p99 {total['p99']:.1f} ms, max {total['max']:.0f} ms")
        print(f"  {'call':18} {'req':>7} {'err':>5} {'p50':>8} {'p95':>8} {'p99':>8} {'max':>8}")
        for r in sorted(rows, key=lambda r: -r["p95"]):
            print(f"  {r['call']:18} {r['requests']:7d} {r['errors']:5d} {r['p50']:8.1f} {r['p95']:8.1f} {r['p99']:8.1f} {r['max']:8.0f}")
    if a.json:
        with open(a.json, "w") as f:
            json.dump(report, f, indent=1)
        print(f"\nwritten {a.json}")
    worst = max((lv["total"]["errors"] for lv in report["levels"]), default=0)
    sys.exit(1 if worst else 0)


if __name__ == "__main__":
    main()
