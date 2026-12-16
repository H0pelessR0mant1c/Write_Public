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
token = os.environ.get("HF_TOKEN", "").strip()
repo = os.environ["HF_REPO"]

def fail(why):
    # A GitHub annotation, readable from the run's summary. Never includes the token.
    msg = str(why).replace(token, "***") if token else str(why)
    print(f"::error title=Publishing to Hugging Face failed::{msg.splitlines()[0][:400] if msg else type(why).__name__}")
    sys.exit(1)

if not token:
    fail("HF_TOKEN is empty")
api = HfApi(token=token)
try:
    who = api.whoami()
    role = (who.get("auth", {}).get("accessToken", {}) or {}).get("role", "?")
    print(f"::notice title=Hugging Face token::user {who.get('name')}, token role {role}")
except Exception as e:
    fail(f"the token was refused by Hugging Face ({type(e).__name__}); make a new one with write access")
# A version's files never change once published: a later push of the same version (a README fix, say) keeps them.
if api.file_exists(repo, f"windows/{version}/SHA256SUMS.txt"):
    print(f"::notice title=Already published::windows/{version} is on Hugging Face; kept as it is")
    sys.exit(0)
try:
    for f in files:
        api.upload_file(path_or_fileobj=f, path_in_repo=f"windows/{version}/{names[f]}", repo_id=repo,
                        commit_message=f"Windows {version}: {names[f]}")
    api.upload_file(path_or_fileobj=sums.encode(), path_in_repo=f"windows/{version}/SHA256SUMS.txt", repo_id=repo,
                    commit_message=f"Windows {version}: checksums")
except Exception as e:
    fail(f"upload to {repo} failed: {type(e).__name__}: {e}")
print(sums)
print(f"::notice title=Published to Hugging Face::https://huggingface.co/{repo}/tree/main/windows/{version}")
