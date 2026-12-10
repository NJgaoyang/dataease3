#!/usr/bin/env python3
"""Compare sanitized dashboard network timings from two browser HAR recordings.

This tool reads local files only. It never prints URLs, headers, request payloads,
query results, tokens or credentials. HAR files themselves can contain secrets.
Network completion is not a chart-render or browser-paint measurement.
"""
import argparse
import base64
import datetime
import json
import math
import re
from pathlib import Path


def percentile(values, p):
    if not values:
        return None
    ordered = sorted(values)
    return round(ordered[max(0, math.ceil(len(ordered) * p) - 1)], 1)


def response_json(entry):
    content = entry.get("response", {}).get("content", {})
    body = content.get("text")
    if not isinstance(body, str):
        return None
    try:
        if content.get("encoding") == "base64":
            body = base64.b64decode(body, validate=True).decode("utf-8")
        value = json.loads(body)
        return value if isinstance(value, dict) else None
    except (ValueError, UnicodeError):
        return None


def summarize(entries, query_pattern, dataease=False):
    valid = []
    for entry in entries:
        try:
            start = datetime.datetime.fromisoformat(entry["startedDateTime"].replace("Z", "+00:00")).timestamp() * 1000
            duration = float(entry["time"])
            if not math.isfinite(duration) or duration < 0:
                continue
            valid.append((entry, start, duration))
        except (KeyError, TypeError, ValueError, OverflowError):
            continue
    if not valid:
        raise ValueError("HAR contains no valid request timings")
    origin = min(start for _, start, _ in valid)
    matches = [(entry, start, duration) for entry, start, duration in valid
               if query_pattern.search(entry.get("request", {}).get("url", ""))]
    if not matches:
        raise ValueError("No query requests matched; verify the endpoint pattern")
    successful_ends = []
    unknown_bodies = 0
    failures = 0
    empty_polls = 0
    completed_items = 0
    waits = []
    durations = []
    for entry, start, duration in matches:
        durations.append(duration)
        wait = entry.get("timings", {}).get("wait")
        if isinstance(wait, (int, float)) and math.isfinite(wait) and wait >= 0:
            waits.append(wait)
        status = entry.get("response", {}).get("status", 0)
        if not isinstance(status, int) or not 200 <= status < 300:
            failures += 1
            continue
        body = response_json(entry)
        if dataease and body is not None and "code" in body and body["code"] != 0:
            failures += 1
            continue
        if dataease and re.search(r"/batch(?:/(?:start|poll))?(?:\?|$)", entry["request"]["url"]):
            if body is None or not isinstance(body.get("data"), dict):
                unknown_bodies += 1
                continue
            result = body["data"]
            if result.get("available") is False:
                continue
            items = result.get("items")
            if not isinstance(items, list):
                unknown_bodies += 1
                continue
            successes = sum(isinstance(item, dict) and item.get("code") == 0 for item in items)
            completed_items += successes
            failures += len(items) - successes
            if not items:
                empty_polls += 1
            if successes:
                successful_ends.append(start + duration - origin)
        else:
            # Datart deployments may use a different application-level code convention.
            # Do not assume that their response envelope uses DataEase code=0.
            if body is None:
                unknown_bodies += 1
            # HTTP-level completion only for non-batch requests without bodies.
            completed_items += 1
            successful_ends.append(start + duration - origin)
    return {
        "query_http_requests": len(matches),
        "http_or_detected_item_errors": failures,
        "responses_without_inspectable_json": unknown_bodies,
        "empty_batch_responses": empty_polls,
        "completed_query_items_or_http_responses": completed_items,
        "request_duration_p50_ms": percentile(durations, .5),
        "request_duration_p95_ms": percentile(durations, .95),
        "browser_wait_p50_ms": percentile(waits, .5),
        "browser_wait_p95_ms": percentile(waits, .95),
        "first_observed_result_ms_from_first_har_request": round(min(successful_ends), 1) if successful_ends else None,
        "last_observed_result_ms_from_first_har_request": round(max(successful_ends), 1) if successful_ends else None,
    }


def load(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))["log"]["entries"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataease", required=True, help="DataEase HAR file")
    parser.add_argument("--datart", required=True, help="Datart HAR file")
    parser.add_argument("--datart-query-pattern", required=True, help="Regex matching Datart query endpoints")
    parser.add_argument("--dataease-query-pattern", default=r"/chartData/getData(?:/batch(?:/(?:start|poll))?)?(?:\?|$)")
    args = parser.parse_args()
    try:
        result = {
            "dataease": summarize(load(args.dataease), re.compile(args.dataease_query_pattern), True),
            "datart": summarize(load(args.datart), re.compile(args.datart_query_pattern)),
            "limitations": "Network timings only; use equivalent dashboards, identity, SQL, cache state and capture windows. Missing response bodies prevent exact progressive-result timing.",
        }
    except (OSError, KeyError, TypeError, ValueError, re.error):
        parser.exit(2, "Invalid HAR, endpoint pattern, or missing matching requests.\n")
    print(json.dumps(result, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
