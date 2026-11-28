"""Package public source and already-built SDK artifacts; never include local config."""
from pathlib import Path
import hashlib
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = "0.2.1"
subprocess.run([sys.executable, str(ROOT / "tools/check_project.py")], cwd=ROOT, check=True)
dist = ROOT / "dist"
dist.mkdir(exist_ok=True)
artifacts = []
for source, name in [
    (ROOT / "action-recognition/build/outputs/aar/action-recognition.aar", f"action-recognition-android-{VERSION}.aar"),
    (ROOT / f"action-recognition/build/libs/action-recognition-jvm-{VERSION}.jar", f"action-recognition-jvm-{VERSION}.jar"),
]:
    assert source.is_file(), source
    target = dist / name
    shutil.copy2(source, target)
    artifacts.append(target)

allowed_roots = {".github", "action-recognition", "docs", "examples", "gradle", "kotlin-js-store", "sample", "schema", "tools"}
allowed_files = {".gitignore", ".gitattributes", "AGENTS.md", "README.md", "LICENSE", "NOTICE", "CONTRIBUTING.md",
                 "CHANGELOG.md", "settings.gradle.kts", "build.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat"}
source_files = []
for path in sorted(ROOT.rglob("*")):
    rel = path.relative_to(ROOT)
    if not path.is_file() or any(part in {".git", ".gradle", ".kotlin", "build", "dist", "__pycache__"} for part in rel.parts):
        continue
    if (len(rel.parts) == 1 and rel.name in allowed_files) or (len(rel.parts) > 1 and rel.parts[0] in allowed_roots):
        source_files.append(path)
source_zip = dist / f"ActionRecognitionSdk-{VERSION}-source.zip"
with zipfile.ZipFile(source_zip, "w", zipfile.ZIP_DEFLATED) as archive:
    for path in source_files:
        archive.write(path, Path("ActionRecognitionSdk") / path.relative_to(ROOT))
artifacts.append(source_zip)

maven = ROOT / "build/maven"
assert any(maven.rglob("*.aar")) and any(maven.rglob("*.pom")), "Publish to LocalDistribution first"
assert len(list(maven.rglob("*.klib"))) >= 3, "Publish JS and both iOS KLIBs first"
maven_zip = dist / f"ActionRecognitionSdk-{VERSION}-maven.zip"
with zipfile.ZipFile(maven_zip, "w", zipfile.ZIP_DEFLATED) as archive:
    for path in sorted(maven.rglob("*")):
        if path.is_file() and path.parent.name == VERSION:
            archive.write(path, Path("maven") / path.relative_to(maven))
artifacts.append(maven_zip)
with source_zip.open("rb"):
    with zipfile.ZipFile(source_zip) as archive:
        assert not any("local.properties" in p or p.endswith(".log") or "/.git/" in p for p in archive.namelist())
(dist / "SHA256SUMS").write_text("".join(f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n" for p in artifacts), encoding="utf-8")
for path in artifacts:
    print(f"{path.name}: {path.stat().st_size} bytes")
