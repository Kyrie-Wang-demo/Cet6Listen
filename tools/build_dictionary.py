"""Build the packaged ECDICT database with Python 3.10+ and the standard library."""
import argparse
from contextlib import closing
import csv
import hashlib
import json
import shutil
import sqlite3
import unicodedata
from pathlib import Path
from urllib.request import Request, urlopen

REVISION = "39cfb9672c0906b63569e0453c2e6abfb9ab182a"
BASE_URL = f"https://raw.githubusercontent.com/skywind3000/ECDICT/{REVISION}"
ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets/dictionary"
EXPECTED_COUNTS = (770611, 5407)
SHA256 = {
    "ecdict.csv": "d1ecbdf9ee2b920afb6f430ca6b6bb9f559588cf0dff86e04bd255f9390843cc",
    "lemma.en.txt": "e255b097404e3e0052060e2ddf6e15a1414f577071d63d51d2ca0ce9dacee0fc",
    "LICENSE": "f8552dd246f61a4e064569eae6194a01c6b3d63b03bf27c6ca863593c549ed0f",
}
SCHEMA = """
CREATE TABLE entries (
    word TEXT NOT NULL PRIMARY KEY, display TEXT NOT NULL, phonetic TEXT NOT NULL,
    translation TEXT NOT NULL, pos TEXT NOT NULL, cet6 INTEGER NOT NULL,
    frequency INTEGER NOT NULL, reverseWord TEXT NOT NULL, lemma TEXT NOT NULL
);
CREATE TABLE forms (
    form TEXT NOT NULL, lemma TEXT NOT NULL, rank INTEGER NOT NULL,
    PRIMARY KEY (form, lemma)
);
"""
PUNCTUATION = str.maketrans({
    "\u2019": "'", "\u02bc": "'", "\u2010": "-", "\u2011": "-", "\u2013": "-"
})


def normalize(word):
    word = unicodedata.normalize("NFKC", word.translate(PUNCTUATION)).lower()
    return " ".join(word.split())


def file_hash(path):
    with path.open("rb") as handle:
        digest = hashlib.sha256()
        while chunk := handle.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def download(path):
    if path.is_file() and file_hash(path) == SHA256[path.name]:
        return
    temp = path.with_suffix(path.suffix + ".partial")
    try:
        request = Request(f"{BASE_URL}/{path.name}", headers={"User-Agent": "Cet6Listen-build"})
        print(f"Downloading {path.name}", flush=True)
        with urlopen(request, timeout=90) as source, temp.open("wb") as target:
            shutil.copyfileobj(source, target, length=1024 * 1024)
        if file_hash(temp) != SHA256[path.name]:
            raise ValueError(f"Downloaded ECDICT file checksum is incorrect: {path.name}")
        temp.replace(path)
    finally:
        temp.unlink(missing_ok=True)


def import_entries(connection, csv_path):
    rows = tags = 0
    with csv_path.open(encoding="utf-8-sig", newline="") as source:
        reader = csv.DictReader(source)
        for row in reader:
            rows += 1
            word = normalize(row["word"])
            cet6 = int("cet6" in row["tag"].split())
            tags += cet6
            if not word:
                continue
            exchange = []
            for item in row["exchange"].split("/"):
                kind, separator, value = item.partition(":")
                if separator and value.strip():
                    exchange.append((kind, normalize(value)))
            lemma = next((value for kind, value in exchange if kind == "0"), "")
            translation = row["translation"].replace(r"\n", "\n").strip()
            ranks = [int(row[k]) for k in ("frq", "bnc") if row[k].isdigit() and int(row[k]) > 0]
            connection.execute(
                """INSERT INTO entries VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                   ON CONFLICT(word) DO UPDATE SET
                     display=excluded.display, phonetic=excluded.phonetic,
                     translation=excluded.translation, pos=excluded.pos,
                     cet6=MAX(entries.cet6, excluded.cet6), frequency=excluded.frequency,
                     reverseWord=excluded.reverseWord, lemma=excluded.lemma
                   WHERE (excluded.translation != '' AND entries.translation = '')
                      OR (excluded.translation != '' AND excluded.cet6 > entries.cet6)
                      OR (excluded.translation = entries.translation AND excluded.cet6 > entries.cet6)""",
                (word, row["word"], row["phonetic"], translation, row["pos"], cet6,
                 min(ranks, default=2147483647), word[::-1], lemma)
            )
            if lemma and lemma != word:
                insert_form(connection, word, lemma, 0)
            for kind, form in exchange:
                if kind in {"p", "d", "i", "3", "r", "t", "s", "b", "z", "f"} and word != form:
                    insert_form(connection, form, lemma or word, 1)
    if (rows, tags) != EXPECTED_COUNTS:
        raise ValueError(f"Unexpected ECDICT counts: {rows} entries, {tags} CET-6")


def insert_form(connection, form, lemma, rank):
    if form and lemma and form != lemma:
        connection.execute(
            """INSERT INTO forms VALUES (?, ?, ?)
               ON CONFLICT(form, lemma) DO UPDATE SET rank=MIN(forms.rank, excluded.rank)""",
            (form, lemma, rank)
        )


def import_form_list(connection, path):
    with path.open(encoding="utf-8-sig") as source:
        for line in source:
            head, separator, forms = line.partition(" -> ")
            if separator:
                lemma = normalize(head.partition("/")[0])
                for form in forms.split(","):
                    insert_form(connection, normalize(form), lemma, 2)


def build(paths, destination):
    destination.mkdir(parents=True, exist_ok=True)
    pending = destination / "ecdict.pending"
    pending.unlink(missing_ok=True)
    try:
        with closing(sqlite3.connect(pending)) as connection, connection:
            connection.executescript(SCHEMA)
            import_entries(connection, paths["ecdict.csv"])
            import_form_list(connection, paths["lemma.en.txt"])
            connection.execute("DELETE FROM forms WHERE NOT EXISTS (SELECT 1 FROM entries WHERE word=forms.lemma)")
            connection.execute("CREATE INDEX index_entries_reverseWord ON entries(reverseWord)")
            connection.execute("PRAGMA user_version = 1")
            counts = {
                "entries": connection.execute("SELECT count(*) FROM entries").fetchone()[0],
                "cet6": connection.execute("SELECT count(*) FROM entries WHERE cet6=1").fetchone()[0],
                "forms": connection.execute("SELECT count(*) FROM forms").fetchone()[0],
            }
            assert connection.execute("PRAGMA quick_check").fetchone() == ("ok",)
            assert connection.execute("SELECT cet6 FROM entries WHERE word='adapt'").fetchone() == (1,)
            assert connection.execute("SELECT lemma FROM forms WHERE form='children'").fetchone() == ("child",)
        pending.replace(destination / "ecdict.db")
    finally:
        pending.unlink(missing_ok=True)
    shutil.copyfile(paths["LICENSE"], destination / "ECDICT-LICENSE.txt")
    provenance = {
        "revision": REVISION,
        "repository": "https://github.com/skywind3000/ECDICT",
        "counts": counts,
        "sha256": SHA256,
    }
    (destination / "source.json").write_text(json.dumps(provenance, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(counts), flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-dir", type=Path, help="Folder containing the three pinned ECDICT files")
    parser.add_argument("--output", type=Path, default=ASSETS)
    options = parser.parse_args()
    cache = options.source_dir or ROOT / "tools/cache"
    cache.mkdir(parents=True, exist_ok=True)
    sources = {name: cache / name for name in SHA256}
    for path in sources.values():
        if options.source_dir is None:
            download(path)
        elif not path.is_file():
            parser.error(f"Missing source file: {path}")
        if file_hash(path) != SHA256[path.name]:
            parser.error(f"ECDICT checksum differs from the pinned version: {path}")
    build(sources, options.output)
