#!/usr/bin/env python3
"""Inventory comparison inputs in a WPT checkout and the W3C SVG 1.1 test archive."""

import argparse
import json
import posixpath
import re
import tarfile
from collections import Counter
from html.parser import HTMLParser
from pathlib import Path, PurePosixPath
from urllib.parse import unquote, urljoin, urlsplit


SMIL_ELEMENTS = {"animate", "animatecolor", "animatemotion", "animatetransform", "discard", "set"}


class ReferenceLinks(HTMLParser):
    RCDATA_CONTENT_ELEMENTS = ()

    def __init__(self):
        super().__init__()
        self.links = []
        self.fuzzy = []
        self.dynamic = None

    def handle_starttag(self, tag, attrs):
        tag = tag.split(":")[-1]
        values = dict(attrs)
        if tag == "script" or any(name.startswith("on") and value for name, value in attrs):
            self.dynamic = "scripted"
        elif tag in SMIL_ELEMENTS and self.dynamic is None:
            self.dynamic = "smil"
        if tag == "meta" and (values.get("name") or "").lower() == "fuzzy":
            self.fuzzy.append(values.get("content") or "")
        if tag != "link":
            return
        href = values.get("href")
        if href:
            for relation in (values.get("rel") or "").lower().split():
                if relation in ("match", "mismatch"):
                    self.links.append((relation, href))


def parse_reference_document(text):
    parser = ReferenceLinks()
    parser.feed(text)
    parser.close()
    return parser


def fuzzy_ranges(metadata, path):
    names = ("maxDifference", "totalPixels")
    limits = {}
    for content in metadata:
        href, colon, value = content.rpartition(":")
        key = urljoin(f"/{path}", href.strip()) if colon else None
        named, positional = {}, []
        for item in value.split(";"):
            name, equals, bounds = item.rpartition("=")
            name = name.strip()
            interval = re.fullmatch(r"([0-9]+)(?:\s*-\s*([0-9]+))?", bounds.strip())
            if interval is None or (equals and (name not in names or name in named)):
                raise ValueError(f"{path}: invalid fuzzy metadata {content!r}")
            lo, hi = interval.groups()
            pair = (int(lo), int(hi or lo))
            if pair[0] > pair[1]:
                raise ValueError(f"{path}: reversed fuzzy range {bounds!r}")
            if equals:
                named[name] = pair
            else:
                positional.append(pair)
        if len(named) + len(positional) != 2 or key in limits:
            raise ValueError(f"{path}: invalid or duplicate fuzzy metadata {content!r}")
        limits[key] = [named[name] if name in named else positional.pop(0) for name in names]
    return limits


def wpt_cases(root):
    dynamic = {}
    for source in sorted((root / "svg").rglob("*")):
        if not source.is_file() or source.suffix not in (".svg", ".html", ".xhtml", ".xht"):
            continue
        path = source.relative_to(root).as_posix()
        parser = parse_reference_document(source.read_text(encoding="utf-8", errors="replace"))
        if source.suffix == ".svg":
            dynamic[path] = parser.dynamic
        limits = fuzzy_ranges(parser.fuzzy, path) if parser.links else {}
        for relation, href in dict.fromkeys(parser.links):
            target = urlsplit(href)
            fuzzy = limits.get(urljoin(f"/{path}", href), limits.get(None))
            if href == "about:blank" and source.suffix == ".svg":
                status = f"{parser.dynamic}-source" if parser.dynamic else "blank-pair"
                yield case("wpt", path, relation, href, status, fuzzy=fuzzy)
                continue
            if target.scheme or target.netloc:
                yield case("wpt", path, relation, href, "external-reference", fuzzy=fuzzy)
                continue
            target_path = unquote(target.path)
            if target_path.startswith("/"):
                reference = posixpath.normpath(target_path.lstrip("/"))
            elif target_path:
                reference = posixpath.normpath(posixpath.join(posixpath.dirname(path), target_path))
            else:
                reference = path
            if reference == ".." or reference.startswith("../") or not (root / reference).is_file():
                status = "missing-reference"
            elif source.suffix != ".svg":
                status = "non-svg-document"
            else:
                suffix = PurePosixPath(reference).suffix
                status = {
                    ".svg": "svg-pair", ".png": "png-pair",
                    ".html": "html-reference", ".xhtml": "html-reference", ".xht": "html-reference",
                }.get(suffix, "non-svg-document")
                if status != "non-svg-document" and parser.dynamic:
                    status = f"{parser.dynamic}-source"
                elif status in ("svg-pair", "html-reference"):
                    if reference not in dynamic:
                        text = (root / reference).read_text(encoding="utf-8", errors="replace")
                        dynamic[reference] = parse_reference_document(text).dynamic
                    if feature := dynamic[reference]:
                        status = f"{feature}-reference"
            yield case("wpt", path, relation, reference, status, target.query, target.fragment, fuzzy)


def svg11_cases(archive):
    sources = {}
    images = set()
    with tarfile.open(archive, "r:*") as suite:
        for member in suite:
            if not member.isfile():
                continue
            path = member.name.removeprefix("./")
            entry = PurePosixPath(path)
            if entry.parent == PurePosixPath("svg") and entry.suffix == ".svg":
                with suite.extractfile(member) as content:
                    text = content.read().decode("utf-8", errors="replace")
                sources[path] = parse_reference_document(text).dynamic
            elif entry.parent == PurePosixPath("png") and entry.suffix == ".png":
                images.add(path)
    for path, dynamic in sorted(sources.items()):
        reference = f"png/{PurePosixPath(path).stem}.png"
        if reference not in images:
            status = "missing-reference"
        else:
            status = f"{dynamic}-source" if dynamic else "png-pair"
        yield case("svg11", path, "match", reference, status)


def case(suite, source, relation, reference, status, query="", fragment="", fuzzy=None):
    return {
        "suite": suite,
        "source": source,
        "relation": relation,
        "reference": reference,
        "reference_query": query,
        "reference_fragment": fragment,
        "fuzzy": fuzzy,
        "status": status,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--wpt-root", type=Path, help="local WPT checkout containing svg/")
    parser.add_argument("--svg11-archive", type=Path, help="original W3C SVG 1.1 test-suite archive")
    parser.add_argument("--plan", action="store_true", help="emit a TSV comparison plan for one suite instead of JSON")
    args = parser.parse_args()
    if args.wpt_root is None and args.svg11_archive is None:
        parser.error("provide --wpt-root, --svg11-archive, or both")
    if args.plan and args.wpt_root is not None and args.svg11_archive is not None:
        parser.error("--plan accepts one suite at a time")
    if args.wpt_root is not None and not (args.wpt_root / "svg").is_dir():
        parser.error("--wpt-root must contain svg/")

    cases = []
    if args.wpt_root is not None:
        cases.extend(wpt_cases(args.wpt_root))
    if args.svg11_archive is not None:
        cases.extend(svg11_cases(args.svg11_archive))
    if args.plan:
        columns = ("source", "relation", "reference", "status", "reference_query", "reference_fragment", "fuzzy")
        print("\t".join(columns))
        for row in cases:
            fuzzy = row["fuzzy"] or ()
            fields = [row[column] for column in columns[:-1]] + [",".join(str(bound) for pair in fuzzy for bound in pair)]
            if any(any(char in field for char in "\t\r\n") for field in fields):
                parser.error("comparison plans cannot represent tabs or newlines in paths or URI components")
            print("\t".join(fields))
        return
    suites = sorted({row["suite"] for row in cases})
    summary = {}
    for suite in suites:
        rows = [row for row in cases if row["suite"] == suite]
        summary[suite] = {
            "sources": len({row["source"] for row in rows}),
            "comparisons": len(rows),
            "by_status": dict(Counter(row["status"] for row in rows)),
        }
    print(json.dumps({"summary": summary, "cases": cases}, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
