#!/usr/bin/env python3
"""Build the installable jar from the Metal mod jar, with the stale Sodium preload entries filtered out.

  tools/package.py --metal METAL.jar --out OUT.jar

The preload list came from a stack with Sodium, but fabric.mod.json declares "breaks: sodium", so those entries can
never resolve. Nothing is bundled: Sodium and the FPS counter are not part of this mod.
"""
import argparse, gzip, io, os, zipfile

PRELOAD = 'silicium/metal/preload.txt.gz'
DROPPED_PREFIXES = ('net.caffeinemc.',)


def filtered_preload(data):
    """Drop entries that cannot resolve at runtime; gzip with mtime=0 to keep the jar reproducible."""
    text = gzip.GzipFile(fileobj=io.BytesIO(data), mode='rb').read().decode('utf-8')
    kept = ''.join(line + '\n' for line in text.splitlines() if line and not line.startswith(DROPPED_PREFIXES))
    buf = io.BytesIO()
    with gzip.GzipFile(filename='', mode='wb', fileobj=buf, compresslevel=9, mtime=0) as g:
        g.write(kept.encode('utf-8'))
    return buf.getvalue()


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--metal', required=True)
    p.add_argument('--out', required=True)
    a = p.parse_args()

    with zipfile.ZipFile(a.metal) as src:
        os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
        with zipfile.ZipFile(a.out + '.part', 'w', zipfile.ZIP_DEFLATED) as out:
            for info in src.infolist():
                data = src.read(info.filename)
                if info.filename == PRELOAD:
                    data = filtered_preload(data)
                out.writestr(info, data)
    os.replace(a.out + '.part', a.out)
    print(a.out)


if __name__ == '__main__':
    main()
