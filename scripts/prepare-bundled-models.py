"""Build the offline edition from the app's pinned model catalog (no market API)."""
import argparse
import hashlib
import json
import re
import shutil
import tarfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
INCLUDED = {'ochwpro', 'paraformer-zh-en-int8', 'sensevoice-multilingual-int8',
            'speaker-campplus-zh', 'translate-zh-en', 'translate-en-zh'}  # the elder package must tell speakers apart without a download (elder-pack-spec.md)

def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()

def _eval_expr(expr, constants):
    """A catalog URL expression: string literals and constants joined with '+'.

    Constants are file-local (RELEASE) or the one cross-file constant the catalogs
    use for mirrors (DownloadMirrors.CYIME_MODELSCOPE, seeded in catalog()).
    Returns '' when a term cannot be resolved, so callers can reject the entry.
    """
    parts = []
    for term in re.split(r'\s*\+\s*', expr.strip()):
        literal = re.fullmatch(r'"([^"]*)"', term)
        if literal:
            parts.append(literal[1])
        elif term in constants:
            parts.append(constants[term])
        else:
            return ''
    return ''.join(parts)

def _mirror_urls(block, field, constants):
    """URLs inside `field = listOf(...)` in a ModelFile/ModelVersion chunk, in listed order."""
    match = re.search(field + r'\s*=\s*listOf\((.*?)\)\s*[,)]', block, re.S)
    if not match:
        return []
    return [url for url in (_eval_expr(e, constants)
                             for e in re.split(r',\s*(?=(?:[\w.]+\s*\+|"[^"]*"))', match[1].strip())) if url]

def catalog():
    models = []
    # The mirror prefix lives in DownloadMirrors.kt, not in either catalog file.
    mirrors_source = (ROOT / 'app/src/main/java/com/kingzcheung/xime/model/DownloadMirrors.kt').read_text(encoding='utf-8')
    modelscope = re.search(r'CYIME_MODELSCOPE = "([^"]+)"', mirrors_source)
    if not modelscope:
        raise ValueError('DownloadMirrors.CYIME_MODELSCOPE not found')
    for name in ('model/BuiltinModelCatalog.kt', 'speech/SpeechModelCatalog.kt'):
        source = (ROOT / 'app/src/main/java/com/kingzcheung/xime' / name).read_text(encoding='utf-8')
        constants = dict(re.findall(r'const val (\w+) = "([^"]+)"', source))
        constants['DownloadMirrors.CYIME_MODELSCOPE'] = modelscope[1]
        for block in source.split('ModelInfo(')[1:]:
            literal = re.match(r'"([^"]+)"', block)
            model_id = literal[1] if literal else constants.get(re.match(r'(\w+)', block)[1], '')
            version = re.search(r'ModelVersion\(version = "([^"]+)"', block)[1]
            block = 'ModelVersion('.join(block.split('ModelVersion(')[:2])  # files of the first (newest) version only
            title = re.match(r'(?:"[^"]+"|\w+),\s*"([^"]+)"', block)
            # The URL is a literal or a catalog constant plus a literal (RELEASE + "translate-…");
            # files may list download mirrors after the size (mirrors = listOf(...)), and a version
            # may list archiveMirrors next to archiveUrl. Both must be honoured here exactly as the
            # app honours them (ModelDownloader/DownloadMirrors): primary first, then each mirror,
            # every candidate verified against the pinned sha256 before it is accepted.
            files = []
            starts = [m.start() for m in re.finditer(r'ModelFile\(', block)]
            for i, start in enumerate(starts):
                chunk = block[start:starts[i + 1] if i + 1 < len(starts) else len(block)]
                head = re.match(r'ModelFile\("([^"]+)", ((?:[\w.]+\s*\+\s*)?"[^"]*"), "([^"]*)", (\d+)L', chunk)
                if not head:
                    continue
                files.append(dict(name=head[1], url=_eval_expr(head[2], constants), sha256=head[3],
                                  size=int(head[4]), mirrors=_mirror_urls(chunk, 'mirrors', constants)))
            archive_match = re.search(r'archiveUrl = ((?:[\w.]+\s*\+\s*)?"[^"]+"), sha256 = "([^"]+)"', block)
            archive = None
            if archive_match:
                archive = dict(url=_eval_expr(archive_match[1], constants), sha256=archive_match[2],
                               mirrors=_mirror_urls(block, 'archiveMirrors', constants))
            if model_id in INCLUDED and (not files or (not archive and any(not f['sha256'] or not f['url'] for f in files))
                                          or (archive and not archive['url'])):
                raise ValueError(f'Unsupported/incomplete pinned catalog: {model_id}')
            models.append(dict(id=model_id, name=title[1] if title else model_id, version=version, files=files,
                               archive=archive))
    # Only the explicitly included models are bundled; new catalog entries never join silently.
    ids = [m['id'] for m in models]
    if len(set(ids)) != len(ids) or not INCLUDED <= set(ids):
        raise ValueError('Catalog changed: review the offline model edition before building')
    return [m for m in models if m['id'] in INCLUDED]

def candidates(url, mirrors=()):
    """Download routes in order: primary, catalog mirrors, then the hf-mirror prefix
    route the app derives for HuggingFace URLs (DownloadMirrors.prefixMirrors)."""
    urls = [url, *mirrors]
    urls += ['https://hf-mirror.com/' + u[len('https://huggingface.co/'):]
             for u in list(urls) if u.startswith('https://huggingface.co/')]
    return list(dict.fromkeys(u for u in urls if u))

def download(url, target, sha, mirrors=()):
    if target.is_file() and digest(target) == sha:
        return
    target.parent.mkdir(parents=True, exist_ok=True)
    temporary = target.with_suffix(target.suffix + '.part')
    failures = []
    for route in candidates(url, mirrors):
        print(f'Downloading {target.name} from {route}', flush=True)
        try:
            with urllib.request.urlopen(route, timeout=180) as src, temporary.open('wb') as dst:
                shutil.copyfileobj(src, dst)
            if digest(temporary) != sha:
                raise ValueError(f'Checksum mismatch: {target.name}')
        except Exception as error:  # network error or wrong bytes: try the next route, never accept unverified
            failures.append(f'{route}: {error}')
            print(f'  failed ({error}), trying next route', flush=True)
            temporary.unlink(missing_ok=True)
            continue
        temporary.replace(target)
        return
    raise RuntimeError(f'All download routes failed for {target.name}:\n  ' + '\n  '.join(failures))

def prepare(output, cache, selected=None):
    payload = output / 'bundled-models'
    payload.mkdir(parents=True, exist_ok=True)
    models = [m for m in catalog() if not selected or m['id'] in selected]
    if selected and {m['id'] for m in models} != set(selected):
        raise ValueError('Unknown bundled model id: ' + ', '.join(sorted(set(selected) - {m['id'] for m in models})))
    # Remove model folders left by a previous edition with a different selection.
    for stale in payload.iterdir():
        if stale.is_dir() and stale.name not in {m['id'] for m in models}:
            if stale.resolve().parent != payload.resolve():
                raise ValueError('Unsafe generated model path')
            shutil.rmtree(stale)
    # The generated folder can contain a previous six-model edition. Never ship stale models.
    for obsolete in ('zipformer-zh-int8',):
        target = (payload / obsolete).resolve()
        if target.parent != payload.resolve():
            raise ValueError('Unsafe generated model path')
        if target.is_dir():
            shutil.rmtree(target)
    manifest = []
    for model in models:
        directory = payload / model['id']
        directory.mkdir(exist_ok=True)
        archive = None
        if model['archive']:
            archive = cache / (model['id'] + '.tar.bz2')
            download(model['archive']['url'], archive, model['archive']['sha256'],
                     model['archive']['mirrors'])
        for info in model['files']:
            target = directory / info['name']
            if archive:
                # Extract only explicitly catalogued regular files, never archive paths/links.
                with tarfile.open(archive) as tar:
                    matches = [m for m in tar.getmembers() if m.isfile() and Path(m.name).name == info['name']]
                    if len(matches) != 1:
                        raise ValueError(f'Archive member missing/ambiguous: {info["name"]}')
                    with tar.extractfile(matches[0]) as src, target.open('wb') as dst:
                        shutil.copyfileobj(src, dst)
            else:
                cached = cache / model['id'] / info['name']
                download(info['url'], cached, info['sha256'], info['mirrors'])
                if not target.is_file() or digest(target) != info['sha256']:
                    shutil.copyfile(cached, target)
            if not target.stat().st_size or info['size'] and target.stat().st_size != info['size']:
                raise ValueError(f'Invalid model size: {target}')
            info['sha256'] = digest(target)
            info['size'] = target.stat().st_size
        # The manifest format is unchanged: mirrors are a build-time download route, not payload.
        manifest.append(dict(id=model['id'], version=model['version'],
                             files=[dict(name=f['name'], url=f['url'], sha256=f['sha256'], size=f['size'])
                                    for f in model['files']]))
    (payload / 'manifest.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding='utf-8')
    print(f'Bundled {len(manifest)} models: {sum(f["size"] for m in manifest for f in m["files"]):,} bytes', flush=True)

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--output', type=Path, default=ROOT / 'app/build/generated/bundled-model-assets')
    parser.add_argument('--cache', type=Path, default=ROOT / '.gradle/bundled-model-cache')
    parser.add_argument('--models', default='', help='Comma-separated model ids; empty means all offline models')
    args = parser.parse_args()
    prepare(args.output, args.cache, [m for m in args.models.split(',') if m])
