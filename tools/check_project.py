"""Check the standalone SDK boundary, schema mirror and test report."""
from pathlib import Path
import json
import re
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
src = ROOT / "action-recognition/src/commonMain/kotlin"
for path in src.rglob("*.kt"):
    text = path.read_text(encoding="utf-8")
    imports = re.findall(r"^import (.+)", text, flags=re.M)
    assert all(i.startswith(("kotlin.", "kotlinx.serialization.", "com.wpsky.action.")) for i in imports), (path, imports)
    assert "com.wpsky.androidapp" not in text, path

compiler = (src / "com/wpsky/action/internal/ActionBundleCompiler.kt").read_text(encoding="utf-8")
embedded = re.search(r'private const val SCHEMA_TEXT = """(.*?)"""', compiler, re.S).group(1)
embedded = embedded.replace("${'$'}", "$")
assert json.loads(embedded) == json.loads((ROOT / "schema/action-bundle-v1.schema.json").read_text(encoding="utf-8"))

manifest_path = ROOT / "action-recognition/build/outputs/aar/action-recognition.aar"
with zipfile.ZipFile(manifest_path) as aar:
    names = aar.namelist()
    assert not any(p.startswith(("assets/", "jni/")) for p in names), names
    manifest = aar.read("AndroidManifest.xml").decode("utf-8")
    assert "uses-permission" not in manifest, manifest

pom_namespace = {"m": "http://maven.apache.org/POM/4.0.0"}
maven = ROOT / "build/maven"
for pom in maven.rglob("*.pom"):
    for dep in ET.parse(pom).getroot().findall("m:dependencies/m:dependency", pom_namespace):
        group = dep.findtext("m:groupId", namespaces=pom_namespace)
        assert group in {"com.wpsky", "org.jetbrains.kotlin", "org.jetbrains.kotlinx"}, (pom, group)

root_module = maven / "com/wpsky/action-recognition/0.2.1/action-recognition-0.2.1.module"
metadata = json.loads(root_module.read_text(encoding="utf-8"))
published_targets = {v["available-at"]["module"] for v in metadata["variants"] if "available-at" in v}
assert published_targets == {f"action-recognition-{t}" for t in ("android", "jvm", "js", "iosarm64", "iossimulatorarm64")}, published_targets
for module in maven.rglob("*.module"):
    for variant in json.loads(module.read_text(encoding="utf-8"))["variants"]:
        if "available-at" in variant:
            assert (module.parent / variant["available-at"]["url"]).is_file(), (module, variant)
        for artifact in variant.get("files", []):
            assert (module.parent / artifact["url"]).is_file(), (module, artifact)

by_target = {}
for target in ("jvmTest", "jsNodeTest"):
    reports = list((ROOT / "action-recognition/build/test-results" / target).glob("TEST-*.xml"))
    assert reports, f"Run {target} first"
    summary = {key: sum(int(ET.parse(p).getroot().get(key, "0")) for p in reports)
               for key in ("tests", "failures", "errors", "skipped")}
    assert summary["failures"] == summary["errors"] == summary["skipped"] == 0, summary
    by_target[target] = summary
assert by_target["jvmTest"]["tests"] == by_target["jsNodeTest"]["tests"], by_target
print(json.dumps({"boundary": "passed", "schemaMirror": "passed", "aarContents": "passed",
                  "kmpPublication": "passed", "testsByTarget": by_target}, indent=2))
