"""Uploads the Windows installer and portable zip to windows/<version>/ in the Hugging Face releases repo,
with a SHA-256 checksum file. Run by CI after the Windows build; needs HF_TOKEN and HF_REPO in the environment."""
import glob, hashlib, os, re, sys
from huggingface_hub import HfApi

version = re.search(r'packageVersion\s*=\s*"([^"]+)"', open("desktopApp/build.gradle.kts", encoding="utf-8").read()).group(1)
files = glob.glob("desktopApp/build/installer/*-setup.exe") + ["Write-portable-windows.zip"]
files = [f for f in files if os.path.isfile(f)]
if len(files) < 2:
    sys.exit(f"expected the installer and the portable zip, found {files}")

def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()

names = {f: f"Write-{version}-" + {".exe": "setup.exe", ".zip": "portable-windows.zip"}[os.path.splitext(f)[1]] for f in files}
sums = "".join(f"{sha256(f)}  {names[f]}\n" for f in files)
api = HfApi(token=os.environ["HF_TOKEN"])
repo = os.environ["HF_REPO"]
for f in files:
    api.upload_file(path_or_fileobj=f, path_in_repo=f"windows/{version}/{names[f]}", repo_id=repo,
                    commit_message=f"Windows {version}: {names[f]}")
api.upload_file(path_or_fileobj=sums.encode(), path_in_repo=f"windows/{version}/SHA256SUMS.txt", repo_id=repo,
                commit_message=f"Windows {version}: checksums")
print(sums)
