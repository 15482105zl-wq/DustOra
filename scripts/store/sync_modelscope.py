"""把扩展商店和模型文件同步到魔搭仓库 Cyletix/cyime-model，给国内用户一条能下的线路。

在电脑上运行（Python 3.10+）。只需要一次准备：
  py -3 -m pip install -U modelscope
  在 https://modelscope.cn/my/myaccesstoken 新建访问令牌，存成用户环境变量 MODELSCOPE_API_TOKEN

用法（在仓库根目录）：
  py -3 -B scripts\\store\\sync_modelscope.py store            # 已禁用：魔搭 store/ 是上游索引，整份传会覆盖它
  py -3 -B scripts\\store\\sync_modelscope.py mirror           # 商店里引用的 GitHub 文件 → 魔搭 store/mirror/<主机>/<路径>
  py -3 -B scripts\\store\\sync_modelscope.py models <文件>...  # 模型文件（Release models 里的同名文件）→ 魔搭 models/<分类>/
      上传名和本地文件名不同时写成 本地路径=上传名，例如 ch_PP-OCRv5_det_mobile.onnx=ocr-ppocr-v5-det-mobile.onnx
      显式路径只认 models/<分类>/<文件名>（分类：sentence/speech/handwriting/ocr/translate/words），
      store/ 树和 .. 一律拒绝，不许借 models 覆盖上游索引。
  py -3 -B scripts\\store\\sync_modelscope.py app [版本]        # 已公开的 GitHub Release 安装包 → 魔搭 app/<版本>/，再写 app/releases.json
      版本默认取 app/build.gradle.kts；优先用本机 app/build/outputs 里哈希相同的包，没有再从 GitHub 下载。打包器发布后自动运行。
  py -3 -B scripts\\store\\sync_modelscope.py check            # 逐个下载副本核对 sha256：商店镜像 + 代码目录
                                                              # （Builtin/Candidate/SpeechModelCatalog）每个模型
                                                              # 非退役第一版的 mirrors/archiveMirrors，外加所有
                                                              # 非退役版本里指向魔搭本仓库的地址（主地址/镜像/
                                                              # 辅助函数里的 ModelFile，约 3.8GB，手动跑，不进 CI）；
                                                              # 报解析几条、核对几条防漏检
  加 --dry-run 只列出要传的文件，不上传。
  mirror/models/app 写的是上游仓库 Cyletix/cyime-model，不是咱们自己的：真上传必须再加
  --confirm-upstream-write Cyletix/cyime-model 强确认（原样写全仓库名），不加或写错直接停，
  免得在 fork 里顺手一跑就往上游写。--dry-run 和 check（只读）不用确认。

规则和 App 一样（StoreMirrors.kt）：只有写了 sha256 的文件才转存，App 下载后照样校验。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import sys
import tempfile
import urllib.request
from pathlib import Path

REPO_ID = "Cyletix/cyime-model"
RESOLVE = f"https://www.modelscope.cn/models/{REPO_ID}/resolve/master/"
ROOT = Path(__file__).resolve().parents[2]
STORE = ROOT / "store"
CURATED = ROOT / "app/src/main/java/com/kingzcheung/xime/settings/CuratedRimeSchemes.kt"
CATALOG = ROOT / "app/src/main/java/com/kingzcheung/xime/model/BuiltinModelCatalog.kt"
CATALOG_FILES = [
    CATALOG,
    ROOT / "app/src/main/java/com/kingzcheung/xime/model/CandidateModelCatalog.kt",
    ROOT / "app/src/main/java/com/kingzcheung/xime/speech/SpeechModelCatalog.kt",
]
MIRROR_HOSTS = {"raw.githubusercontent.com", "github.com"}
GITHUB_REPO = "Cyletix/CyIME"
# 与 AppUpdateCatalog.MODELSCOPE_PAGE / apkName 相同。
MODELSCOPE_PAGE = f"https://www.modelscope.cn/models/{REPO_ID}/files"
APP_MANIFEST = "app/releases.json"
APK_NAME = re.compile(r"^CyIME-\d+(?:\.\d+)*(-full)?-(.+)\.apk$")
ANDROID_TAG = re.compile(r"^v?(\d+\.\d+\.\d+)$")
SHA = re.compile(r"[0-9a-fA-F]{64}")


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def mirror_path(url: str) -> str | None:
    """与 StoreMirrors.mirrorPath 相同：主机名 + 原路径。"""
    if not url.startswith("https://"):
        return None
    rest = url[len("https://"):]
    host, _, path = rest.partition("/")
    path = path.split("?")[0].split("#")[0]
    if host not in MIRROR_HOSTS or not path or ".." in path:
        return None
    return f"{host}/{path}"


def external_files() -> list[tuple[str, str]]:
    """商店目录和内置方案目录里写了 sha256 的 GitHub 文件：(地址, sha256)。"""
    found: dict[str, str] = {}
    for index in STORE.glob("*/index.yaml"):
        text = index.read_text(encoding="utf-8")
        for m in re.finditer(r'url:\s*"?([^"\s]+)"?\s*\n\s*sha256:\s*"?([0-9a-fA-F]{64})', text):
            found[m.group(1)] = m.group(2).lower()
    text = CURATED.read_text(encoding="utf-8")
    for m in re.finditer(r'url\s*=\s*"([^"]+)",\s*\n\s*sha256\s*=\s*"([0-9a-fA-F]{64})"', text):
        found[m.group(1)] = m.group(2).lower()
    # 自有插件包在本仓库 store/ 下，运行时走 jsDelivr/raw 同源下载（StoreMirrors.ownStorePrefixes），
    # 不转存魔搭；上游 store/ 同理。误算进来 check 会报一串假坏（11 个自有插件）。
    own = ("https://raw.githubusercontent.com/Cyletix/CyIME/main/store/",
           "https://raw.githubusercontent.com/15482105zl-wq/DustOra/main/store/",
           "https://cdn.jsdelivr.net/gh/15482105zl-wq/DustOra@main/store/",
           "https://fastly.jsdelivr.net/gh/15482105zl-wq/DustOra@main/store/")
    return [(u, s) for u, s in sorted(found.items()) if mirror_path(u) and not u.startswith(own)]


def catalog_hash(name: str) -> str | None:
    """模型目录里登记过的 Release 文件名 → sha256（防止传错文件）。
    只认 ModelFile(...) 本体里的登记：注释先剥掉、范围按括号配对收口、哈希取参数里那串 64 位。
    以前按「到下一个 ModelFile 为止」找，声纹文件名出现在 gloss 条目后面的注释里，
    取到的是 gloss 的哈希（46ad175c…），声纹自己的 e6af4d4c… 反而对不上。"""
    text = _strip_comments("\n".join(p.read_text(encoding="utf-8") for p in CATALOG_FILES if p.is_file()))
    # 压缩包（按需下载的原生库）登记在 ModelVersion 里：archiveUrl = RELEASE + "<名字>", sha256 = "<哈希>"。
    archive = re.search(re.escape(name) + r'",\s*sha256\s*=\s*"([0-9a-fA-F]{64})"', text)
    if archive:
        return archive.group(1).lower()
    for m in re.finditer(r"ModelFile\(", text):
        body = text[m.end():_span(text, m.end() - 1) - 1]
        args = _split_top(body)
        # Release 上的名字可以只出现在备用地址里；认「<名字>"」或「/<名字>"」收尾的字符串参数。
        if not any(f'{name}"' in arg or f'/{name}"' in arg for arg in args):
            continue
        sha = next((a.strip().strip('"').lower() for a in args
                    if re.fullmatch(r'"[0-9a-fA-F]{64}"', a.strip())), None)
        if sha:
            return sha
    return None


def download(url: str, target: Path) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    req = urllib.request.Request(url, headers={"User-Agent": "cyime-store-sync"})
    with urllib.request.urlopen(req, timeout=600) as src, open(target, "wb") as dst:
        shutil.copyfileobj(src, dst)


def fetch_json(url: str, headers: dict | None = None):
    req = urllib.request.Request(url, headers={"User-Agent": "cyime-store-sync", **(headers or {})})
    with urllib.request.urlopen(req, timeout=60) as src:
        return json.load(src)


def version_key(text: str) -> tuple[int, ...]:
    m = ANDROID_TAG.match(text)
    return tuple(int(x) for x in m.group(1).split(".")) if m else ()


def app_version() -> str:
    m = re.search(r'versionName\s*=\s*"([^"]+)"', (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8-sig"))
    if not m:
        sys.exit("app/build.gradle.kts 里找不到 versionName")
    return m.group(1)


def release_apks(release: dict) -> list[dict]:
    """Release 里 App 会挑的安装包（不含 debug）；每个都必须有 GitHub 给的 sha256。"""
    apks = []
    for asset in release.get("assets", []):
        name = asset.get("name", "")
        if not APK_NAME.match(name) or "-debug-" in name:
            continue
        digest = asset.get("digest") or ""
        if not digest.startswith("sha256:"):
            sys.exit(f"GitHub 没给 {name} 的 sha256，停止")
        apks.append({"name": name, "size": int(asset["size"]), "sha256": digest[len("sha256:"):].lower(),
                     "github": asset["browser_download_url"]})
    return apks


def earlier_notes(tag: str, limit: int = 10) -> list[dict]:
    """这一版之前几个正式版的发布说明。App 更新前先给用户看这一版和中间跳过的几版改了什么，
    国内用户只连得上魔搭，说明也得放进清单。取不到时只写这一版。"""
    try:
        releases = fetch_json(f"https://api.github.com/repos/{GITHUB_REPO}/releases?per_page=30",
                              {"Accept": "application/vnd.github+json"})
    except Exception as e:  # noqa: BLE001
        print("取不到之前各版的说明，清单里只写这一版：", e)
        return []
    older = [r for r in releases if isinstance(r, dict) and not r.get("draft") and not r.get("prerelease")
             and version_key(r.get("tag_name", "")) and version_key(r["tag_name"]) < version_key(tag)
             and (r.get("body") or "").strip()]
    older.sort(key=lambda r: version_key(r["tag_name"]), reverse=True)
    return older[:limit]


def app_manifest(release: dict, apks: list[dict], earlier: list[dict] | None = None) -> list[dict]:
    """格式和 GitHub 发布列表相同，App 用同一个解析器。安装包只放这一版；
    之前几版只带说明（body）不带安装包，App 照样挑版本号最大的这一版。"""
    tag = release["tag_name"]
    entries = [{
        "tag_name": tag, "name": release.get("name") or f"CyIME {tag}", "draft": False, "prerelease": False,
        "published_at": release.get("published_at"), "html_url": MODELSCOPE_PAGE,
        "github_url": release.get("html_url"), "body": release.get("body") or "",
        "assets": [{"name": a["name"], "size": a["size"], "digest": "sha256:" + a["sha256"],
                    "browser_download_url": f"{RESOLVE}app/{tag}/{a['name']}"} for a in apks],
    }]
    for r in earlier or []:
        entries.append({
            "tag_name": r["tag_name"], "name": r.get("name") or f"CyIME {r['tag_name']}", "draft": False,
            "prerelease": False, "published_at": r.get("published_at"), "html_url": MODELSCOPE_PAGE,
            "github_url": r.get("html_url"), "body": r["body"], "assets": [],
        })
    return entries


def local_apk(name: str, digest: str) -> Path | None:
    for path in sorted((ROOT / "app/build/outputs/apk").rglob(name)):
        if path.is_file() and sha256(path) == digest:
            return path
    return None


def place(src: Path, target: Path) -> None:
    """暂存目录和构建输出在同一个盘时用硬链接，不多占空间（只读，不改原文件）。"""
    target.parent.mkdir(parents=True, exist_ok=True)
    try:
        os.link(src, target)
    except OSError:
        shutil.copy2(src, target)


def require_upstream_write_confirmation(args) -> None:
    """mirror/models/app 写的是上游仓库 REPO_ID，不是咱们自己的。
    真上传必须带 --confirm-upstream-write 并原样写全仓库名；--dry-run 只列文件，不用确认。"""
    if getattr(args, "dry_run", False):
        return
    if getattr(args, "confirm_upstream_write", None) != REPO_ID:
        sys.exit(f"拒绝上传：这条命令写的是上游仓库 {REPO_ID}，不是咱们自己的。"
                 f"确实要写上游时加 --confirm-upstream-write {REPO_ID}（原样写全）；"
                 "只想看要传什么加 --dry-run")


def upload(staging: Path, message: str, dry_run: bool, confirm_upstream_write: str | None = None) -> None:
    files = [p for p in staging.rglob("*") if p.is_file()]
    for p in files:
        print("  ", p.relative_to(staging).as_posix(), f"{p.stat().st_size:,} B")
    if dry_run:
        print(f"--dry-run：{len(files)} 个文件未上传")
        return
    # 最后一道闸：调用方忘了先确认，这里也拦住，不许真往上游写。
    if confirm_upstream_write != REPO_ID:
        sys.exit(f"拒绝上传：写上游仓库 {REPO_ID} 必须带 --confirm-upstream-write {REPO_ID}")
    token = os.environ.get("MODELSCOPE_API_TOKEN", "").strip()
    if not token:
        sys.exit("缺少环境变量 MODELSCOPE_API_TOKEN（魔搭 → 账号设置 → 访问令牌）")
    from modelscope.hub.api import HubApi
    api = HubApi()
    api.login(token)
    api.upload_folder(repo_id=REPO_ID, folder_path=str(staging), path_in_repo="",
                      commit_message=message, repo_type="model")
    print(f"已上传 {len(files)} 个文件到 {REPO_ID}")


def cmd_store(args) -> None:
    # 禁用：魔搭上的 store/ 是上游 CyIME 的商店索引，运行时模型目录也跟上游读；
    # 把本仓库 store/ 整份传上去会覆盖上游索引。自有插件包走本仓库 jsDelivr/raw，不靠魔搭。
    sys.exit("store 已禁用：魔搭 store/ 是上游索引，整份同步会覆盖它；自有插件走本仓库 jsDelivr/raw")


def cmd_mirror(args) -> None:
    require_upstream_write_confirmation(args)
    with tempfile.TemporaryDirectory() as tmp:
        staging = Path(tmp)
        for url, digest in external_files():
            target = staging / "store/mirror" / mirror_path(url)
            download(url, target)
            actual = sha256(target)
            if actual != digest:
                sys.exit(f"sha256 不一致，停止：{url}\n  目录 {digest}\n  实际 {actual}")
            print("ok", url)
        upload(staging, "mirror store files from GitHub", args.dry_run, args.confirm_upstream_write)


MODEL_CATEGORIES = ("sentence", "speech", "handwriting", "ocr", "translate", "words")


def model_subpath(name: str) -> str:
    """按文件名前缀映射到魔搭 models/<分类>/<文件名>（与上游 sync_modelscope.py 同口径）。
    显式路径只认 models/<分类>/<文件名> 三段：store/ 树、..、多层目录一律拒绝，
    不许写成 models/../store/... 借 models 命令覆盖上游商店索引。"""
    if "/" in name or "\\" in name:
        parts = name.split("/")
        if (len(parts) != 3 or parts[0] != "models" or parts[1] not in MODEL_CATEGORIES
                or not parts[2] or parts[2] in (".", "..") or "\\" in parts[2]):
            sys.exit(f"显式模型路径只认 models/<分类>/<文件名>"
                     f"（分类：{'/'.join(MODEL_CATEGORIES)}），拒绝：{name}")
        return name
    if name.startswith(("t9_ngram", "t9_rerank", "t9_second", "sentence-model")):
        return f"models/sentence/{name}"
    if name.startswith(("sensevoice-", "paraformer-", "zipformer-", "sherpa-onnx-", "3dspeaker_", "whisper-", "qwen3-asr-", "silero_vad", "speech-engine-")):
        return f"models/speech/{name}"
    if name.startswith(("ochwpro-", "cyink-zh-", "handwriting-", "japanese-handwriting-", "formula-handwriting-")):
        return f"models/handwriting/{name}"
    if name.startswith("ocr-"):
        return f"models/ocr/{name}"
    if name.startswith(("translate-", "libcytranslate-")):
        return f"models/translate/{name}"
    if name.startswith(("cyime-words-", "cyime_gloss-", "japanese-dictionary-", "japanese-engine-", "azookey-", "libCyAzooKey-")):
        return f"models/words/{name}"
    sys.exit(f"无法按前缀识别模型分类：{name}")


def cmd_models(args) -> None:
    require_upstream_write_confirmation(args)
    with tempfile.TemporaryDirectory() as tmp:
        staging = Path(tmp)
        for arg in args.files:
            local, _, remote = arg.partition("=")
            src = Path(local)
            name = remote or src.name
            rel = model_subpath(name)  # 先验路径：store/ 树、.. 在读文件之前就拒绝
            base = Path(name).name
            expected = catalog_hash(base)
            if expected is None:
                sys.exit(f"模型目录里没有登记 {base}，先改 BuiltinModelCatalog.kt 或 CandidateModelCatalog.kt")
            if sha256(src) != expected:
                sys.exit(f"sha256 和模型目录不一致：{src}")
            dst = staging / rel
            if staging.resolve() not in dst.resolve().parents:
                sys.exit(f"模型路径逃出暂存目录，拒绝：{name}")
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(src, dst)
            print("ok", rel)
        upload(staging, "add model files", args.dry_run, args.confirm_upstream_write)


def cmd_app(args) -> None:
    require_upstream_write_confirmation(args)
    tag = args.version or app_version()
    if not version_key(tag):
        sys.exit(f"不是 Android 版本号：{tag}")
    release = fetch_json(f"https://api.github.com/repos/{GITHUB_REPO}/releases/tags/{tag}",
                         {"Accept": "application/vnd.github+json"})
    if release.get("draft") or release.get("prerelease"):
        sys.exit(f"GitHub 上的 {tag} 还是草稿或预发布，公开后再传魔搭")
    apks = release_apks(release)
    if not apks:
        sys.exit(f"GitHub Release {tag} 里没有安装包")
    try:
        current = fetch_json(RESOLVE + APP_MANIFEST)
        newest = max((r.get("tag_name", "") for r in current if isinstance(r, dict)), key=version_key, default="")
    except Exception:  # noqa: BLE001  还没有清单或暂时下不了：照常上传
        newest = ""
    if version_key(newest) > version_key(tag) and not args.force:
        sys.exit(f"魔搭上已经是更新的 {newest}，不会退回 {tag}（确实要退回加 --force）")
    work = ROOT / "app/build"
    work.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="modelscope-app-", dir=work) as tmp:
        staging = Path(tmp) / "apks"
        for apk in apks:
            target = staging / "app" / tag / apk["name"]
            src = local_apk(apk["name"], apk["sha256"])
            if src:
                place(src, target)
                print("本机", src)
            elif args.dry_run:
                print("要从 GitHub 下载", apk["github"])
                continue
            else:
                download(apk["github"], target)
                print("GitHub", apk["github"])
            if not args.dry_run and (target.stat().st_size != apk["size"] or sha256(target) != apk["sha256"]):
                sys.exit(f"{apk['name']} 和 GitHub Release 不一致，停止")
        upload(staging, f"CyIME {tag} 安装包", args.dry_run, args.confirm_upstream_write)
        # 安装包传完再写清单，App 不会先看到新版本却下不到文件。
        meta = Path(tmp) / "manifest"
        (meta / "app").mkdir(parents=True)
        (meta / APP_MANIFEST).write_text(json.dumps(app_manifest(release, apks, earlier_notes(tag)), ensure_ascii=False, indent=1) + "\n",
                                         encoding="utf-8")
        upload(meta, f"CyIME {tag} 版本清单", args.dry_run, args.confirm_upstream_write)
    if not args.dry_run:
        print(f"国内下载页：{MODELSCOPE_PAGE}（app/{tag}/）")


# ---- 代码目录 mirrors 解析（check 用）----
# 目录是 Kotlin 代码：ModelInfo(versions = listOf(ModelVersion(files = listOf(
# ModelFile(名, 地址, sha256, 大小, mirrors = listOf(...))), archiveMirrors = ...)))。
# 只查每个模型非退役的第一版（when (NativeAbi) 分支都是第一版的 ABI 变体，全查）；
# 解析不出的表达式直接报错停下，不许悄悄漏检。

def _strip_comments(text: str) -> str:
    out, i, in_str = [], 0, False
    while i < len(text):
        c = text[i]
        if in_str:
            out.append(c)
            if c == "\\" and i + 1 < len(text):
                out.append(text[i + 1]); i += 2; continue
            if c == '"':
                in_str = False
            i += 1; continue
        if c == '"':
            in_str = True; out.append(c); i += 1; continue
        if text.startswith("//", i):
            j = text.find("\n", i); i = len(text) if j < 0 else j; continue
        if text.startswith("/*", i):
            j = text.find("*/", i); i = len(text) if j < 0 else j + 2; continue
        out.append(c); i += 1
    return "".join(out)


def _span(text: str, start: int) -> int:
    """text[start] 是 '('，返回配对 ')' 的下一个下标。"""
    depth, in_str, i = 0, False, start
    while i < len(text):
        c = text[i]
        if in_str:
            if c == "\\":
                i += 2; continue
            if c == '"':
                in_str = False
        elif c == '"':
            in_str = True
        elif c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    raise ValueError("括号不配对，目录解析失败")


def _split_top(text: str, sep: str = ",") -> list[str]:
    # 字符串里的转义成对消费（下标跳 2）：\" 不是字符串结束，\\ 后面的 " 才是。
    # 不能用「前一字符是反斜杠」判断——那分不清 \" 和 \\" 。转义对原样保留，不反转义。
    parts, depth, in_str, cur, i = [], 0, False, "", 0
    while i < len(text):
        c = text[i]
        if in_str:
            if c == "\\" and i + 1 < len(text):
                cur += text[i:i + 2]; i += 2; continue
            cur += c
            if c == '"':
                in_str = False
            i += 1
            continue
        if c == '"':
            in_str = True; cur += c; i += 1; continue
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        if c == sep and depth == 0:
            parts.append(cur); cur = ""; i += 1; continue
        cur += c
        i += 1
    if cur.strip():
        parts.append(cur)
    return parts


def _eval_expr(expr: str, consts: dict) -> str:
    """目录里的地址表达式：字符串字面量、常量 + 字面量、$常量 模板。认不出就报错。"""
    expr = expr.strip()
    out = ""
    for part in _split_top(expr, "+"):
        part = part.strip()
        if part.startswith('"') and part.endswith('"') and len(part) >= 2:
            body = part[1:-1]
            def repl(m):
                if m.group(1) not in consts:
                    raise ValueError(f"目录里有认不出的模板变量 ${m.group(1)}")
                return consts[m.group(1)]
            out += re.sub(r"\$([A-Za-z_][A-Za-z0-9_]*)", repl, body)
        elif part in consts:
            out += consts[part]
        else:
            raise ValueError(f"目录里有认不出的表达式：{part!r}（在 {expr!r} 里）")
    return out


def parse_catalog_mirrors(text: str, consts: dict) -> list[dict]:
    """一份目录代码 → 要核对的地址 [{model, version, name, url, sha256}]。

    主口径不变：每个模型非退役第一版（when 分支全查）的 mirrors/archiveMirrors。
    另补所有非退役版本里指向魔搭本仓库（CYIME_MODELSCOPE 前缀）的地址，去重后只加没收过的：
    主地址就是魔搭、mirrors 只挂 GitHub 的（ochwpro v1.2/v1.1），第二版才有的
    （t9_rerank-r6-pro），和辅助函数 rerankVocab() 里定义的 ModelFile（t9_rerank-v1.vocab）
    以前都漏检——check 报 ok 也不代表这 4 条魔搭线路是活的。"""
    text = _strip_comments(text)
    consts = dict(consts)
    for m in re.finditer(r'(?:private\s+)?(?:const\s+)?val\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*"([^"]*)"', text):
        consts[m.group(1)] = m.group(2)
    ms_prefix = consts.get("DownloadMirrors.CYIME_MODELSCOPE", RESOLVE)
    # 辅助函数里定义的 ModelFile：private fun rerankVocab() = ModelFile(...)
    helpers = {}
    for hm in re.finditer(r"fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\([^)]*\)\s*=\s*ModelFile\(", text):
        helpers[hm.group(1)] = text[hm.end():_span(text, hm.end() - 1) - 1]
    found = []
    seen = set()

    def add(model, version, name, url, sha, dedup=False):
        if dedup and (url, sha) in seen:
            return
        seen.add((url, sha))
        found.append({"model": model, "version": version, "name": name, "url": url, "sha256": sha})

    def file_bodies(v):
        bodies = [v[fm.end():_span(v, fm.end() - 1) - 1] for fm in re.finditer(r"ModelFile\(", v)]
        bodies += [body for helper, body in helpers.items()
                   if re.search(r"(?<![A-Za-z0-9_])" + re.escape(helper) + r"\s*\(\s*\)", v)]
        return bodies

    def file_entry(fbody):
        args = _split_top(fbody)
        name = _eval_expr(args[0], consts) if args else "?"
        sha = next((a.strip().strip('"').lower() for a in args
                    if re.fullmatch(r'"[0-9a-fA-F]{64}"', a.strip())), None)
        mm = re.search(r"mirrors\s*=\s*listOf\(", fbody)
        mirrors = _split_top(fbody[mm.end():_span(fbody, mm.end() - 1) - 1]) if mm else []
        return name, sha, (args[1] if len(args) > 1 else None), mirrors

    for m in re.finditer(r"ModelInfo\(", text):
        body = text[m.end():_span(text, m.end() - 1) - 1]
        first = _split_top(body)[0].strip()
        model = consts.get(first, first.strip('"'))
        versions = [body[vm.end():_span(body, vm.end() - 1) - 1]
                    for vm in re.finditer(r"ModelVersion\(", body)]
        has_when = "when (" in body or "when(" in body
        live = [v for v in versions if not re.search(r"retired\s*=\s*true", v)]
        chosen = live if has_when else live[:1]
        for v in chosen:
            vm = re.search(r'version\s*=\s*"([^"]*)"', v)
            version = vm.group(1) if vm else "?"
            am = re.search(r"archiveMirrors\s*=\s*listOf\(", v)
            if am:
                sha = re.search(r'sha256\s*=\s*"([0-9a-fA-F]{64})"', v)
                if not sha:
                    raise ValueError(f"{model} {version} 有 archiveMirrors 但没登记 sha256")
                for e in _split_top(v[am.end():_span(v, am.end() - 1) - 1]):
                    add(model, version, "(archive)", _eval_expr(e, consts), sha.group(1).lower())
            for fbody in file_bodies(v):
                name, sha, _primary, mirrors = file_entry(fbody)
                if not mirrors:
                    continue
                if not sha:
                    raise ValueError(f"{model} {version} {name} 有 mirrors 但没登记 sha256")
                for e in mirrors:
                    add(model, version, name, _eval_expr(e, consts), sha)
        # 补漏：所有非退役版本里指向魔搭本仓库的地址（主地址 + 镜像 + 归档），已收过的不重复加。
        for v in live:
            vm = re.search(r'version\s*=\s*"([^"]*)"', v)
            version = vm.group(1) if vm else "?"
            sha_m = re.search(r'sha256\s*=\s*"([0-9a-fA-F]{64})"', v)
            archive_exprs = []
            au = re.search(r"archiveUrl\s*=\s*([^,\n]+)", v)
            if au:
                archive_exprs.append(au.group(1))
            am = re.search(r"archiveMirrors\s*=\s*listOf\(", v)
            if am:
                archive_exprs += _split_top(v[am.end():_span(v, am.end() - 1) - 1])
            for e in archive_exprs:
                if "CYIME_MODELSCOPE" in e or "cyime-model/resolve" in e:
                    if not sha_m:
                        raise ValueError(f"{model} {version} 有魔搭归档地址但没登记 sha256")
                    add(model, version, "(archive)", _eval_expr(e, consts),
                        sha_m.group(1).lower(), dedup=True)
            for fbody in file_bodies(v):
                name, sha, primary, mirrors = file_entry(fbody)
                for e in ([primary] if primary else []) + mirrors:
                    if "CYIME_MODELSCOPE" not in e and "cyime-model/resolve" not in e:
                        continue
                    if not sha:
                        raise ValueError(f"{model} {version} {name} 有魔搭地址但没登记 sha256")
                    url = _eval_expr(e, consts)
                    if url.startswith(ms_prefix):
                        add(model, version, name, url, sha, dedup=True)
    return found

def catalog_mirrors() -> list[dict]:
    """三份代码目录的镜像全集。DownloadMirrors.CYIME_MODELSCOPE 从源码读，不写死。"""
    mirrors_src = (ROOT / "app/src/main/java/com/kingzcheung/xime/model/DownloadMirrors.kt").read_text(encoding="utf-8")
    m = re.search(r'CYIME_MODELSCOPE\s*=\s*"([^"]*)"', mirrors_src)
    if not m:
        sys.exit("DownloadMirrors.kt 里找不到 CYIME_MODELSCOPE")
    consts = {"DownloadMirrors.CYIME_MODELSCOPE": m.group(1)}
    found = []
    for path in CATALOG_FILES:
        if path.is_file():
            found += parse_catalog_mirrors(path.read_text(encoding="utf-8"), consts)
    return found


def download_sha256(url: str) -> str:
    """边下边算 sha256，不落盘（镜像对账要下几 GB）。"""
    req = urllib.request.Request(url, headers={"User-Agent": "cyime-store-sync"})
    h = hashlib.sha256()
    with urllib.request.urlopen(req, timeout=600) as src:
        for chunk in iter(lambda: src.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def cmd_check(args) -> None:
    bad = 0
    pairs = [(RESOLVE + "store/mirror/" + mirror_path(u), s) for u, s in external_files()]
    # 不拿魔搭 store/*/index.yaml 跟本仓库比：那是上游索引，本仓库三份 index 与它本就不同，
    # 运行时商店索引读本仓库、模型目录跟上游，比了只会报三条假坏。
    # 安装包很大，只看清单里的每个文件能不能开始下载；内容在上传前已核对过 sha256。
    try:
        for release in fetch_json(RESOLVE + APP_MANIFEST):
            for asset in release.get("assets", []):
                url = asset["browser_download_url"]
                try:
                    req = urllib.request.Request(url, headers={"User-Agent": "cyime-store-sync", "Range": "bytes=0-0"})
                    with urllib.request.urlopen(req, timeout=60) as src:
                        ok = src.status in (200, 206)
                except Exception as e:  # noqa: BLE001
                    print("下载失败", url, e)
                    ok = False
                print("ok " if ok else "BAD", url)
                bad += 0 if ok else 1
    except Exception as e:  # noqa: BLE001
        print("没有安装包清单", RESOLVE + APP_MANIFEST, e)
    with tempfile.TemporaryDirectory() as tmp:
        for url, digest in pairs:
            target = Path(tmp) / "f"
            try:
                download(url, target)
                ok = sha256(target) == digest
            except Exception as e:  # noqa: BLE001
                print("下载失败", url, e)
                ok = False
            print("ok " if ok else "BAD", url)
            bad += 0 if ok else 1
    # 代码目录每个模型非退役第一版的 mirrors/archiveMirrors 逐条下载核对 sha256。
    # 解析条数和实际核对条数都报出来：解析漏了或去重吞了，一眼能看出来。
    try:
        mirrors = catalog_mirrors()
    except ValueError as e:
        sys.exit(f"代码目录解析失败，停止对账：{e}")
    unique = {(m["url"], m["sha256"]): m for m in mirrors}
    print(f"代码目录镜像：解析 {len(mirrors)} 条，去重后核对 {len(unique)} 条")
    for m in unique.values():
        try:
            ok = download_sha256(m["url"]) == m["sha256"]
        except Exception as e:  # noqa: BLE001
            print("下载失败", m["model"], m["version"], m["name"], m["url"], e)
            ok = False
        print("ok " if ok else "BAD", m["model"], m["version"], m["name"], m["url"])
        bad += 0 if ok else 1
    print(f"对账完成：坏 {bad} 条")
    sys.exit(1 if bad else 0)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dry-run", action="store_true")
    sub = parser.add_subparsers(dest="cmd", required=True)
    sub.add_parser("store").set_defaults(fn=cmd_store)
    confirm_help = f"强确认：原样写全上游仓库名 {REPO_ID} 才许真上传（写的是上游，不是咱们自己的）"
    mirror = sub.add_parser("mirror")
    mirror.add_argument("--confirm-upstream-write", metavar="REPO", help=confirm_help)
    mirror.set_defaults(fn=cmd_mirror)
    m = sub.add_parser("models")
    m.add_argument("files", nargs="+")
    m.add_argument("--confirm-upstream-write", metavar="REPO", help=confirm_help)
    m.set_defaults(fn=cmd_models)
    a = sub.add_parser("app")
    a.add_argument("version", nargs="?")
    a.add_argument("--force", action="store_true", help="魔搭上已有更新的版本时仍写这一版的清单")
    a.add_argument("--confirm-upstream-write", metavar="REPO", help=confirm_help)
    a.set_defaults(fn=cmd_app)
    sub.add_parser("check").set_defaults(fn=cmd_check)
    args = parser.parse_args()
    args.fn(args)


if __name__ == "__main__":
    main()
