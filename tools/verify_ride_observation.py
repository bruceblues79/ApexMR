"""Compare Swan fixed steps and verify observation probes against acceptance limits."""

import argparse
import csv
import hashlib
import json
from collections import Counter
from pathlib import Path


def read(path):
    with path.open(newline="") as stream:
        return list(csv.DictReader(stream))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def compare(actual, reference):
    a, b = read(actual), read(reference)
    assert len(a) == len(b) and a, (actual, len(a), len(b))
    ignored = {"elapsed_realtime_ns", "physics_ns"}
    assert a[0].keys() - ignored == b[0].keys() - ignored
    max_delta = 0.0
    for got, want in zip(a, b):
        for key in want.keys() - ignored:
            if got[key] == want[key]:
                continue
            try:
                error = abs(float(got[key]) - float(want[key]))
            except ValueError:
                raise AssertionError((actual.name, got["tick"], key, got[key], want[key])) from None
            assert error <= 1e-12, (actual.name, got["tick"], key, error)
            max_delta = max(max_delta, error)
    costs = sorted(int(row["physics_ns"]) for row in a)
    return {
        "steps": len(a),
        "sha256": digest(actual),
        "max_abs_delta": max_delta,
        "physics_p95_ms": costs[int((len(costs) - 1) * .95)] / 1e6,
        "events": [[r["tick"], r["event"]] for r in a if r["event"] != "NONE"],
    }


def verify_probes(path):
    rows = read(path)
    assert len(rows) == 2200
    by_probe = {r["probe"]: r for r in rows if r["probe"] != "NO_NEW_FRAME"}
    result = {}
    for label, channel, reason, direction, throttle, brake in (
        ("INJECT_RIGHT_MISSING_BRAKING", "brake", "RIGHT_MISSING", False, 0, 0),
        ("INJECT_RIGHT_MISSING_THROTTLE", "throttle", "RIGHT_MISSING", True, 0, 0),
        ("INJECT_STALE_GAS", "throttle", "STALE", False, 0, 0),
        ("INJECT_STALE_BRAKE", "brake", "STALE", False, 0, 0),
        ("INJECT_PRIOR_EPOCH_GAS", "throttle", "BEFORE_RESET", False, 0, 0),
        ("INJECT_PRE_RESET_RETAGGED_BRAKE", "brake", "BEFORE_RESET", False, 0, 0),
        ("HELD_THROUGH_RESET", "direction", "NEED_RELEASE", False, 0, 0),
        ("REGRIP_TWISTED_AFTER_RESET", "throttle", "NEED_ZERO", True, 0, 0),
        ("ZERO_AFTER_RESET", "throttle", "OK", True, 0, 0),
        ("GAS_AFTER_RESET", "throttle", "OK", True, 1, 0),
    ):
        row = by_probe[label]
        assert row[channel + "_reason"] == reason and row["direction"] == str(direction).lower(), row
        assert float(row["throttle"]) == throttle and float(row["brake"]) == brake, row
        if not direction:
            assert float(row["steer_rad"]) == float(row["lean_rad"]) == 0, row
        if reason in {"STALE", "BEFORE_RESET"}:
            assert float(row["published_" + channel]) > .1, row
        if reason == "STALE":
            assert int(row["age_ns"]) > 80_000_000, row
        result[label] = {k: row[k] for k in (
            "tick", "direction", "throttle", "brake", "direction_reason", "throttle_reason",
            "brake_reason", "age_ns", "sample_epoch", "epoch")}
    for label, previous, channel in (
        ("INJECT_RIGHT_MISSING_BRAKING", "brake_only", "brake"),
        ("INJECT_RIGHT_MISSING_THROTTLE", "GAS_BEFORE_LOSS", "throttle"),
    ):
        cut = int(by_probe[label]["tick"])
        assert float(by_probe[previous][channel]) > .1
        assert float(rows[cut - 2][channel]) > .1
        assert rows[cut - 1]["right_reason"] == "LOST"
    reset = rows[1649]
    assert reset["event"] == "RESET" and reset["throttle_reason"] == "NOT_DRIVING"
    return {"steps": len(rows), "sha256": digest(path), "probes": result}


def verify_capture(path):
    rows = read(path)
    assert len(rows) == 2900 and all(r["mode"] == "CAPTURE" for r in rows)
    half_brake = [r for r in rows if 11_100_000_000 <= int(r["gate_now_ns"]) <= 26_300_000_000]
    levels = [float(r["brake"]) for r in half_brake]
    assert half_brake and all(r["direction"] == "true" and r["brake_reason"] == "OK" and r["throttle"] == "0.0"
                              for r in half_brake)
    assert .45 <= min(levels) <= max(levels) <= .66, (min(levels), max(levels))
    release = next(r for r in rows if int(r["gate_now_ns"]) > 26_300_000_000
                   and r["brake_reason"] == "OK" and float(r["brake"]) == 0)
    return {"steps": len(rows), "sha256": digest(path), "held_steps": len(levels),
            "held_brake_min": min(levels), "held_brake_max": max(levels), "release_tick": int(release["tick"])}


def verify_low_speed(root, baseline):
    cases = ("normal", "late", "wall", "fall")
    report = {c: compare(root / "script" / f"{c}.csv", baseline / f"{c}.csv") for c in cases}
    physical = read(root / "script" / "low-speed.csv")
    observed = read(root / "observe.csv")
    assert len(physical) == len(observed) == 12_000
    assert all(a["tick"] == b["tick"] and b["mode"] == "LIVE" for a, b in zip(physical, observed))
    assert all(float(a["speed_mps"]) == float(a["throttle"]) == float(a["brake"]) == 0
               and a["direction"] == "false" and a["event"] == "NONE" for a in physical)
    assert all(not b["received_ns"] and b["direction_reason"] == "MISSING"
               and b["used_direction"] == "false" and float(b["used_throttle"]) == float(b["used_brake"]) == 0
               for b in observed)
    assert len({(a["x_m"], a["z_m"], a["yaw_rad"]) for a in physical}) == 1
    assert (root / "recordings-before.txt").read_bytes() == (root / "recordings-after.txt").read_bytes()
    assert not (root / "swan-crash.txt").read_bytes().strip()
    apk_sha = (root / "apk-local.txt").read_text().split()[0]
    assert len(apk_sha) == 64 and apk_sha == (root / "apk-swan.txt").read_text().split()[0]
    return {"apk_sha256": apk_sha, "script_vs_baseline": report,
            "swan_live_unworn": {"steps": len(physical), "used_max_speed_mps": 0, "hand_samples": 0,
                                "physics_sha256": digest(root / "script" / "low-speed.csv"),
                                "observation_sha256": digest(root / "observe.csv")},
            "recordings_unchanged": True, "crash_buffer_empty": True}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("evidence", type=Path)
    parser.add_argument("jvm", type=Path)
    parser.add_argument("--low-speed", action="store_true",
                        help="verify unworn low-speed run; second path is the Swan baseline directory")
    args = parser.parse_args()
    root = args.evidence
    if args.low_speed:
        print(json.dumps(verify_low_speed(root, args.jvm), indent=2))
        return
    cases = ("normal", "late", "wall", "fall")
    report = {
        "baseline_vs_jvm": {c: compare(root / "baseline" / f"{c}.csv", args.jvm / f"{c}.csv") for c in cases},
        "candidate_vs_baseline": {c: compare(root / "candidate" / f"{c}.csv", root / "baseline" / f"{c}.csv")
                                  for c in cases},
        "script_with_observer": {
            mode: compare(root / f"script-{mode}.csv", root / "baseline" / f"{c}.csv")
            for mode, c in (("capture", "normal"), ("faults", "fall"), ("live", "fall"))
        },
        "faults": verify_probes(root / "observe-faults.csv"),
        "capture": verify_capture(root / "observe-capture.csv"),
    }
    live = root / "observe-live.csv"
    live_rows = read(live)
    assert len(live_rows) == 2200 and all(r["mode"] == "LIVE" for r in live_rows)
    for row in live_rows:
        if not row["received_ns"]:
            assert row["direction"] == "false" and float(row["throttle"]) == float(row["brake"]) == 0, row
    report["live"] = {"steps": len(live_rows), "sha256": digest(live),
                      "with_sample_timestamp": sum(bool(r["received_ns"]) for r in live_rows),
                      "throttle_reasons": dict(Counter(r["throttle_reason"] for r in live_rows))}
    print(json.dumps(report, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
