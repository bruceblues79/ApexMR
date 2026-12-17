"""Bake the T1 regression slice and the full circuit from one track config."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import struct

VERSION = 1
ERROR_M = .02
T1_EXIT_M = 32
COLORS = {
    "ground": (.24, .29, .27), "road": (.18, .20, .23), "shoulder": (.43, .44, .45),
    "runoff": (.21, .37, .40), "stripe": (.82, .90, .89), "runoff_mark": (.34, .56, .57),
    "barrier": (.63, .34, .14), "board": (.08, .10, .12), "digit": (.96, .94, .78),
    "gate": (.42, .70, .75),
}
DIGITS = ("abcdef", "bc", "abged", "abgcd", "fgbc", "afgcd", "afgecd", "abc", "abcdefg", "abfgcd")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def number(x):
    require(type(x) in (int, float) and math.isfinite(x), f"invalid number: {x}")
    return float(x)


def positive(x):
    v = number(x)
    require(v > 0, f"expected positive value: {x}")
    return v


def pose(origin, s, k):
    x, y, z, yaw = origin
    if k == 0:
        return x + s * math.cos(yaw), y, z + s * math.sin(yaw), yaw
    end = yaw + s * k
    return x + (math.sin(end) - math.sin(yaw)) / k, y, z + (math.cos(yaw) - math.cos(end)) / k, end


def point(p, d, h=0):
    x, y, z, a = p
    # Render coordinates: X right, Y up, -Z forward.
    return z + d * math.cos(a), y + h, -(x - d * math.sin(a))


def validate_edges(rows, wall, closed):
    paths = [[point(row[1:5], offset(row)) for row in rows] for offset in (
        lambda row: -row[5], lambda row: 0, lambda row: wall)]
    spans = [(i, j, a, b) for i, path in enumerate(paths) for j, (a, b) in enumerate(zip(path, path[1:]))]

    def turn(a, b, c):
        return (b[0]-a[0])*(c[2]-a[2]) - (b[2]-a[2])*(c[0]-a[0])

    for n, (path, index, a, b) in enumerate(spans):
        require(math.dist(a, b) > 1e-6, "zero-length edge")
        for other, segment, c, d in spans[n+1:]:
            if path == other and (abs(index-segment) <= 1 or
                                  closed and abs(index-segment) == len(rows)-2):
                continue
            if any(max(a[i], b[i]) < min(c[i], d[i]) or max(c[i], d[i]) < min(a[i], b[i]) for i in (0, 2)):
                continue
            require(not (turn(a, b, c)*turn(a, b, d) <= 0 and turn(c, d, a)*turn(c, d, b) <= 0),
                    f"crossing slice edges: {path}:{index} and {other}:{segment}")


class Mesh:
    def __init__(self):
        self.triangles = {}

    def quad(self, color, a, b, c, d):
        self.triangles.setdefault(color, []).extend((a, b, c, a, c, d))

    def strip(self, color, p, q, lo, hi, end_lo, end_hi, h=0):
        self.quad(color, point(p, lo, h), point(p, hi, h), point(q, end_hi, h), point(q, end_lo, h))

    def write(self, path):
        binary = bytearray()
        views, accessors, materials, primitives = [], [], [], []
        for color, vertices in self.triangles.items():
            i = len(views)
            views.append(dict(buffer=0, byteOffset=len(binary), byteLength=12 * len(vertices), target=34962))
            binary.extend(b"".join(struct.pack("<3f", *v) for v in vertices))
            accessors.append(dict(bufferView=i, componentType=5126, count=len(vertices), type="VEC3",
                                  min=list(map(min, zip(*vertices))), max=list(map(max, zip(*vertices)))))
            materials.append(dict(name=color, doubleSided=True, extensions={"KHR_materials_unlit": {}},
                                  pbrMetallicRoughness=dict(baseColorFactor=[*COLORS[color], 1])))
            primitives.append(dict(attributes={"POSITION": i}, material=i))
        model = dict(asset=dict(version="2.0", generator=f"ApexMR P2-C/{VERSION}"),
                     extensionsUsed=["KHR_materials_unlit"], buffers=[dict(byteLength=len(binary))],
                     bufferViews=views, accessors=accessors, materials=materials, meshes=[dict(primitives=primitives)],
                     nodes=[dict(mesh=0)], scenes=[dict(nodes=[0])], scene=0)
        data = json.dumps(model, separators=(",", ":")).encode()
        data += b" " * (-len(data) % 4)
        path.write_bytes(struct.pack("<4sII", b"glTF", 2, 28 + len(data) + len(binary)) +
                         struct.pack("<I4s", len(data), b"JSON") + data +
                         struct.pack("<I4s", len(binary), b"BIN\0") + binary)


def board(mesh, p, left, label):
    d, h = -left - 1.35, 1.65
    def rect(color, x0, y0, x1, y1, depth=0):
        q = pose(p, depth, 0)
        mesh.quad(color, point(q, d+x0, h+y0), point(q, d+x1, h+y0),
                  point(q, d+x1, h+y1), point(q, d+x0, h+y1))
    rect("barrier", -.045, -1.65, .045, -.29)
    rect("board", -.58, -.29, .58, .29)
    strokes = {"a": (0, .17, .20, .205), "b": (.17, .018, .205, .17),
               "c": (.17, -.17, .205, -.018), "d": (0, -.205, .20, -.17),
               "e": (0, -.17, .035, -.018), "f": (0, .018, .035, .17),
               "g": (0, -.018, .20, .018)}
    for i, digit in enumerate(label):
        shift = (i - (len(label)-1)/2) * .27 - .10
        for stroke in DIGITS[int(digit)]:
            x0, y0, x1, y1 = strokes[stroke]
            rect("digit", x0+shift, y0, x1+shift, y1, -.009)


def build(config, output, full=False):
    raw = config.read_bytes()
    data = json.loads(raw)
    layout = data["layout"]
    require(data["schemaVersion"] == 1 and data["trackId"] == "rejoin-loop" and layout["closedLoop"],
            "unsupported layout")
    ids = [v["id"] for v in layout["segments"] + data["runoffZones"] + data["barriers"] + data["markers"]]
    require(len(set(ids)) == len(ids), "duplicate logical ID")
    start = layout["startPose"]
    origin = tuple(map(number, (start["xM"], start["yM"], start["zM"]))) + (math.radians(number(start["yawDeg"])),)
    road = positive(layout["roadWidthM"]) / 2
    shoulder = road + positive(layout["rideableShoulderWidthMPerSide"])
    zone, = data["runoffZones"]
    wall, = data["barriers"]
    require(zone["segmentId"] == "t1-right" and zone["side"] == "left" and zone["lapEligible"] and
            zone["surfaceId"] == "runoff", "unexpected runoff contract")
    require(wall["path"] == "closed_centerline_offset" and wall["side"] == "right" and wall["blocking"]
            and wall["countsAsForbiddenBoundary"], "unexpected infield contract")
    wall_offset = positive(wall["centerlineOffsetM"])
    require(wall_offset > shoulder, "wall is inside rideable shoulder")
    extra, ramp_in, ramp_out = map(positive, (zone["extraWidthM"], zone["taperInM"], zone["taperOutM"]))
    current, station, segments = origin, 0., {}
    for segment in layout["segments"]:
        if segment["type"] == "straight":
            length, k = positive(segment["lengthM"]), 0.
        else:
            require(segment["type"] == "arc", "unsupported segment")
            sweep, radius = math.radians(number(segment["sweepDeg"])), positive(segment["radiusM"])
            require(0 < abs(sweep) <= math.pi and radius > max(shoulder+extra, wall_offset),
                    "unsupported curvature or offset")
            length, k = radius * abs(sweep), math.copysign(1/radius, sweep)
        segments[segment["id"]] = (current, station, length, k)
        current, station = pose(current, length, k), station + length
    require(math.dist(current[:3], origin[:3]) < .001 and
            abs(math.remainder(current[3]-origin[3], 2*math.pi)) < .00001, "loop does not close")
    keys = list(segments)
    require(keys[:3] == ["main-straight", "t1-right", "t1-t2-link"], "slice topology changed")
    require(segments[keys[0]][3] == segments[keys[2]][3] == 0 and segments[keys[1]][3] > 0, "T1 must turn right")
    t1_length = segments[keys[1]][2]
    z0, z1 = (number(zone[key])*t1_length for key in ("fromFraction", "toFraction"))
    require(0 <= z0 < z1 <= t1_length and ramp_in+ramp_out <= z1-z0, "invalid runoff taper")
    require(segments[keys[2]][2] >= T1_EXIT_M, "exit shorter than slice")
    spawn = data["spawn"]
    spawn_s, spawn_d = number(spawn["distanceM"]), number(spawn["lateralOffsetM"])
    require(spawn["segmentId"] == keys[0] and 0 <= spawn_s < segments[keys[0]][2] and abs(spawn_d) < road, "invalid spawn")
    markers = {}
    for mark in data["markers"]:
        s = number(mark["distanceM"])
        require(mark["segmentId"] == keys[0] and 0 <= s <= segments[keys[0]][2] and
                mark["side"] == "left" and mark["type"] == "brake_board" and
                mark["label"].isascii() and mark["label"].isdigit(), "invalid brake board")
        require(abs(segments[keys[0]][2]-s-int(mark["label"])) < .001 and s not in markers, "incorrect board distance")
        markers[s] = mark["label"]
    gates = {}
    if full:
        timing = data["timing"]
        require(timing["crossingDirection"] == "forward" and timing["gateSpan"] == "full_lap_eligible_width",
                "unsupported gate geometry")
        gates = {"SF": timing["startFinish"], **{g["id"]: g for g in timing["orderedGates"]}}
        require(list(gates) == ["SF", "G1", "G2", "G3"] and len(timing["orderedGates"]) == 3,
                "unexpected gate IDs")
        gates = [(name, gate["segmentId"], number(gate["fraction"]) * segments[gate["segmentId"]][2])
                 for name, gate in gates.items()]
        stations = [segments[key][1]+s for _, key, s in gates]
        require(spawn_s < stations[0] and all(a < b for a, b in zip(stations, stations[1:])) and
                all(.5 < s < segments[key][2]-.5 for _, key, s in gates), "invalid gate placement")
    mesh, rows = Mesh(), []
    for index, key in enumerate(keys if full else keys[:3]):
        p0, s0, length, k = segments[key]
        length = T1_EXIT_M if index == 2 and not full else length
        delta = 2.0 if k == 0 else min(2., 2/abs(k)*math.acos(1-ERROR_M/(1/abs(k)+shoulder+extra)))
        breaks = {0., length}
        if index == 0:
            breaks.update([spawn_s, *markers])
        if index == 1:
            breaks.update([z0, z0+ramp_in, z1-ramp_out, z1, t1_length/2])
        if full:
            breaks.update(s for _, segment, s in gates if segment == key)
        steps = sorted(breaks)
        distances = [a+(b-a)*i/n for a, b in zip(steps, steps[1:]) for n in [math.ceil((b-a)/delta)]
                     for i in range(n)] + [length]
        previous = None
        for s in distances:
            p = pose(p0, s, k)
            if full and key == keys[-1] and s == length:
                # Weld only after the analytic closure check above succeeds.
                p = (*origin[:3], origin[3] + 2*math.pi)
            left = shoulder + (extra * max(0., min(1., (s-z0)/ramp_in, (z1-s)/ramp_out)) if index == 1 else 0.)
            if s != 0 or index == 0:
                rows.append((s+s0, *p, left))
            if index == 0 and s in markers:
                board(mesh, p, left, markers[s])
            if full:
                for name, segment, location in gates:
                    if segment == key and s == location:
                        half = .24 if name == "SF" else .12
                        a, b = pose(p0, s-half, k), pose(p0, s+half, k)
                        mesh.strip("stripe" if name == "SF" else "gate",
                                   a, b, -left, shoulder, -left, shoulder, .016)
            if previous:
                q, old_left = previous
                mesh.strip("road", q, p, -road, road, -road, road)
                mesh.strip("shoulder", q, p, -shoulder, -road, -shoulder, -road)
                mesh.strip("shoulder", q, p, road, shoulder, road, shoulder)
                if max(old_left, left) > shoulder:
                    mesh.strip("runoff", q, p, -old_left, -shoulder, -left, -shoulder)
                    mesh.strip("runoff_mark", q, p, -old_left, -old_left+.11, -left, -left+.11, .009)
                for d in (-road, road):
                    mesh.strip("stripe", q, p, d-.07, d+.07, d-.07, d+.07, .01)
                if int((s-.01)/2) % 5 < 2:
                    mesh.strip("stripe", q, p, -.06, .06, -.06, .06, .01)
                # Rail face coincides with the collision boundary; top gives it a clear silhouette.
                mesh.quad("barrier", point(p, wall_offset, -.03), point(q, wall_offset, -.03),
                          point(q, wall_offset, .64), point(p, wall_offset, .64))
                mesh.strip("barrier", q, p, wall_offset, wall_offset+.34, wall_offset, wall_offset+.34, .64)
            previous = p, left
    xs = [v[1] for v in rows]
    zs = [v[3] for v in rows]
    pad = 45
    a, b, c, d = min(zs)-pad, max(zs)+pad, -max(xs)-pad, -min(xs)+pad
    y = origin[1] - .035
    mesh.quad("ground", (a, y, d), (b, y, d), (b, y, c), (a, y, c))
    validate_edges(rows, wall_offset, full)
    output.mkdir(parents=True, exist_ok=True)
    stem = "rejoin-loop" if full else "rejoin-p2c"
    mesh.write(output / f"{stem}.glb")
    meta = (road, shoulder, wall_offset, spawn_s, spawn_d, segments[keys[1]][1], segments[keys[2]][1])
    format_row = lambda row: "\t".join(f"{value:.10f}" for value in row)
    metadata = ""
    if full:
        metadata = ("\t".join(f"{key}:{segments[key][1]:.10f}" for key in keys) + "\n" +
                    "\t".join(f"{name}:{segments[key][1]+s:.10f}" for name, key, s in gates) + "\n")
    header = "LOOP/1" if full else f"P2C/{VERSION}"
    (output / f"{stem}.tsv").write_text(f"{header}\n" + format_row(meta) + "\n" + metadata +
                                        "\n".join(map(format_row, rows)) + "\n")
    files = (f"{stem}.glb", f"{stem}.tsv")
    manifest = dict(generatorVersion=VERSION, sourceSha256=hashlib.sha256(raw).hexdigest(),
                    loopLengthM=station, loopClosureM=math.dist(current[:3], origin[:3]),
                    sliceLengthM=rows[-1][0], t1EntryM=meta[-2], t1ExitM=meta[-1],
                    stationCount=len(rows), boardDistancesToT1M=list(map(int, markers.values())),
                    maxChordErrorM=ERROR_M, triangles=sum(len(v)//3 for v in mesh.triangles.values()),
                    sha256={f: hashlib.sha256((output / f).read_bytes()).hexdigest() for f in files})
    if full:
        manifest.update(closed=True, segmentStartM={key: segments[key][1] for key in keys},
                        gateStationM={name: segments[key][1]+s for name, key, s in gates})
    (output / ("loop-manifest.json" if full else "manifest.json")).write_text(json.dumps(manifest, indent=2) + "\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("config", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    build(args.config, args.output)
    build(args.config, args.output, full=True)
