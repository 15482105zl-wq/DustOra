"""Regenerate the optional CyIME catalog and its versioned XIPKs (requires PyYAML).

重建索引时保留旧版本条目：versions 里当前版在前，旧版按原顺序跟在后面，
旧 xipk 文件不删。以前只写当前版，重跑一次旧版条目就从索引里没了。
"""
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo
import hashlib
import yaml

ROOT = Path(__file__).resolve().parents[1]
STORE = ROOT / "store/plugins"
PUBLIC = "https://raw.githubusercontent.com/15482105zl-wq/DustOra/main/store/plugins/packages"
# 语言不是插件（12-14）：日语在「语言与方案」开关，词库在模型目录，见 settings/LanguagePacks.kt。
# ai-reply 已删（精简改版，RETIRED_PLUGIN_IDS）；contacts 是咱们预装的，保留。
PLUGINS = ("ai-rewrite", "translate", "caption", "contacts", "transcribe", "cyime-windows-sync")


def merge_versions(current, old_versions):
    """当前版条目 + 旧索引里的其他版本（同版本以新打包的为准，顺序不变）。"""
    merged = [current]
    for entry in old_versions or []:
        if str(entry.get("version")) != str(current["version"]):
            merged.append(entry)
    return merged


def old_versions_by_id():
    """现有索引里每个插件的 versions 列表（没有索引时为空）。"""
    index = STORE / "index.yaml"
    if not index.is_file():
        return {}
    catalog = yaml.safe_load(index.read_text(encoding="utf-8")) or {}
    return {plugin["id"]: plugin.get("versions") or []
            for plugin in catalog.get("plugins") or []}


def package(name, old_versions=None):
    source = ROOT / "plugins" / name
    manifest = yaml.safe_load((source / "manifest.yaml").read_text(encoding="utf-8"))
    version = manifest["version"]
    path = STORE / "packages" / f"{name}-{version}.xipk"
    with ZipFile(path, "w") as archive:
        for file in sorted(source.rglob("*")):
            if not file.is_file() or file.name.startswith("."):
                continue
            entry = ZipInfo(file.relative_to(source).as_posix())
            entry.create_system = 3
            data = file.read_bytes()
            if file.suffix in {".lua", ".yaml"}:
                data = data.replace(b"\r\n", b"\n")
            archive.writestr(entry, data, compress_type=ZIP_DEFLATED)
    return {
        "id": manifest["id"], "name": manifest["name"], "description": manifest["description"],
        "pluginType": manifest["type"], "appVersion": ">=" + manifest["minHostVersion"],
        "currentVersion": version, "versions": merge_versions({
            "version": version, "downloadUrl": [{
                "url": f"{PUBLIC}/{path.name}", "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
            }],
        }, old_versions),
    }


if __name__ == "__main__":
    (STORE / "packages").mkdir(parents=True, exist_ok=True)
    old = old_versions_by_id()
    catalog = {"index_version": 1, "plugins": [
        package(name, old.get(yaml.safe_load(
            (ROOT / "plugins" / name / "manifest.yaml").read_text(encoding="utf-8"))["id"]))
        for name in PLUGINS]}
    (STORE / "index.yaml").write_text(
        yaml.safe_dump(catalog, allow_unicode=True, sort_keys=False, width=120),
        encoding="utf-8", newline="\n",
    )
