"""Brand logos for vault entries, from Simple Icons (CC0-1.0), packed into brands/brand-icons.json.gz.

    # Download a Simple Icons release from npm at least two weeks old, check it against the registry's sha512, then:
    python3 tools/make_brand_icons.py <extracted package folder> <version>

Each entry: [slug, title, hex colour, SVG path (24x24), [other names]]. Write matches them to a vault entry's
website on the device; nothing is fetched while Write runs. The logos remain trademarks of their owners and are shown
only to recognise your own saved logins.
"""
import gzip, json, re, sys

pkg, version = sys.argv[1], sys.argv[2]
data = json.load(open(f"{pkg}/data/simple-icons.json"))
out = []
for e in data:
    svg = open(f"{pkg}/icons/{e['slug']}.svg").read()
    m = re.search(r'<path d="([^"]+)"', svg)
    if not m:
        continue
    names = []
    for k in ("aka", "dup"):
        for a in (e.get("aliases") or {}).get(k, []) or []:
            names.append(a["title"] if isinstance(a, dict) else a)
    out.append([e["slug"], e["title"], e["hex"], m.group(1), names])
blob = json.dumps({"source": f"Simple Icons {version} (CC0-1.0), simpleicons.org", "icons": out}, separators=(",", ":")).encode()
with gzip.GzipFile("brands/brand-icons.json.gz", "wb", mtime=0) as f:
    f.write(blob)
print(len(out), "icons,", len(blob) // 1024, "KB raw")
