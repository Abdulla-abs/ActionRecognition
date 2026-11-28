"""Install the versioned Maven binaries into an explicitly selected phone checkout."""
from pathlib import Path
import argparse
import hashlib
import json
import shutil

ROOT = Path(__file__).resolve().parents[1]
VERSION = "0.2.1"
parser = argparse.ArgumentParser()
parser.add_argument("--app", required=True, type=Path)
args = parser.parse_args()
app = args.app.resolve()
assert (app / "shared/build.gradle.kts").is_file(), "Select the phone App checkout"
target = app / "third_party/action-recognition"
records = []
for suffix in ("", "-android", "-jvm", "-js", "-iosarm64", "-iossimulatorarm64"):
    relative = Path("com/wpsky") / f"action-recognition{suffix}" / VERSION
    source = ROOT / "build/maven" / relative
    assert source.is_dir() and any(source.glob("*.module")), source
    for path in sorted(source.iterdir()):
        if path.is_file():
            destination = target / "maven" / relative / path.name
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, destination)
            records.append({"path": destination.relative_to(target).as_posix(), "sha256": hashlib.sha256(path.read_bytes()).hexdigest()})
target.mkdir(parents=True, exist_ok=True)
(target / ".gitattributes").write_text("# Preserve published artifact bytes and checksums across checkouts.\nmaven/** -text -whitespace\n", encoding="utf-8")
for name in ("LICENSE", "NOTICE"):
    shutil.copy2(ROOT / name, target / name)
(target / "artifacts.json").write_text(json.dumps({"coordinate": f"com.wpsky:action-recognition:{VERSION}", "files": records}, indent=2) + "\n", encoding="utf-8")
(target / "README.md").write_text(f"# 动作识别 SDK 制品\n\n固定依赖 `com.wpsky:action-recognition:{VERSION}`。本目录包含根元数据与全部 KMP 平台制品。\n\nApp 不引用相邻 SDK 工程源码。更新版本时，从 SDK 工程执行 `python tools/install_app_artifacts.py --app <手机工程路径>`，并同步版本目录。\n\n`artifacts.json` 记录每个文件的 SHA-256；许可和来源见 LICENSE、NOTICE。\n", encoding="utf-8")
print(f"Installed {len(records)} Maven files to {target}")
