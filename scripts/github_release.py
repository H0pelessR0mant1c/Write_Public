#!/usr/bin/env python3
"""
Publishes a release on the public repository's GitHub Releases page, with the same files as Hugging Face: the signed
Android APKs, the Windows installer and portable zip, and one SHA256SUMS.txt for all of them. Every file is fetched
from the Hugging Face release folders and checked against their SHA256SUMS.txt first, so GitHub carries exactly the
files Hugging Face does.

    python3 scripts/github_release.py <version> <commit in Write_Public> <notes.md>

Run by Write_Public's own "Release" workflow after each successful build, with that repository's token (GH_TOKEN).
"""
import hashlib, json, os, subprocess, sys, tempfile

REPO = "H0pelessR0mant1c/Write_Public"
HF = "H0pelessR0mant1c/write-releases"

def fail(why):
    # A GitHub annotation, readable from the run's summary.
    print(f"::error title=GitHub release failed::{' '.join(str(why).split())[:600]}")
    sys.exit(1)

def gh(*args, input=None):
    r = subprocess.run(["gh", "api", *args], input=input, capture_output=True)
    if r.returncode != 0: fail(f"gh api {args[0].split('?')[0]} {' '.join(a for a in args[1:3])}: {r.stdout.decode()[:300]} {r.stderr.decode()[:300]}")
    return json.loads(r.stdout or b"null")

def main(version, commit, notes):
    os.environ.setdefault("HF_HUB_DISABLE_XET", "1")
    from huggingface_hub import HfApi, hf_hub_download
    api = HfApi(token=os.environ.get("HF_READ_TOKEN") or None)   # the release folders are public
    files, sums = [], []
    for folder in (f"android/{version}", f"windows/{version}"):
        listed = {}
        for line in open(hf_hub_download(HF, f"{folder}/SHA256SUMS.txt", token=api.token), encoding="utf-8"):
            if line.strip(): h, n = line.split(); listed[n.lstrip("*")] = h
        for name, want in sorted(listed.items()):
            path = hf_hub_download(HF, f"{folder}/{name}", token=api.token)
            got = hashlib.sha256(open(path, "rb").read()).hexdigest()
            if got != want: fail(f"{name}: checksum doesn't match Hugging Face's list")
            files.append((name, path)); sums.append(f"{want}  {name}\n")
    tmp = os.path.join(tempfile.mkdtemp(), "SHA256SUMS.txt")
    open(tmp, "w").write("".join(sums)); files.append(("SHA256SUMS.txt", tmp))

    tag = f"v{version}"
    existing = [r for r in gh(f"repos/{REPO}/releases") if r["tag_name"] == tag]
    rel = existing[0] if existing else gh(f"repos/{REPO}/releases", "-X", "POST", "-f", f"tag_name={tag}", "-f", f"target_commitish={commit}",
                                          "-f", f"name=Write {version}", "-F", f"body=@{notes}", "-F", "prerelease=true")
    have = {a["name"] for a in rel.get("assets", [])}
    for name, path in files:
        if name in have: continue
        ctype = {".apk": "application/vnd.android.package-archive", ".exe": "application/vnd.microsoft.portable-executable",
                 ".zip": "application/zip", ".txt": "text/plain"}[os.path.splitext(name)[1]]
        gh(f"https://uploads.github.com/repos/{REPO}/releases/{rel['id']}/assets?name={name}", "-X", "POST",
           "-H", f"Content-Type: {ctype}", "--input", path)
        print("uploaded", name)
    print(rel["html_url"])

if __name__ == "__main__":
    try:
        main(*sys.argv[1:4])
    except SystemExit:
        raise
    except Exception as e:
        fail(f"{type(e).__name__}: {e}")
