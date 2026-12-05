#!/usr/bin/env python3
"""Builds the bundled medicine name lists from the EMA's public Article 57 data.

Run on a developer machine, never in the app (the app has no network):

    python3 scripts/medicine-catalog/build_ema.py [article-57-product-data_en.xlsx]

Without a path it downloads the current file. It writes
app/src/main/assets/medicines/ema.tsv, which is committed, so every build of a
commit ships the same list.

A country whose own register is bundled (a <country>.tsv beside ema.tsv, built by
build_national.py) is left out here: its register says the same medicines with
their form, strength and codes, and the app would offer each twice. Run this
after build_national.py. The medicines authorised for the whole EU stay.

The app searches every country at once, so a medicine is one line however many
countries authorise it: its name, its active substance, its routes and the
codes of those countries. The spreadsheet also names each licence holder and a
contact for safety reports; those are left out.

Source and terms: https://www.ema.europa.eu/en/about-us/about-website/legal-notice
(reuse is allowed, for any purpose, when EMA is acknowledged as the source).
Standard library only.
"""
import pathlib
import re
import sys
import tempfile
import urllib.request
import zipfile
from xml.etree import ElementTree as ET

URL = "https://www.ema.europa.eu/en/documents/other/article-57-product-data_en.xlsx"
OUT = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/assets/medicines"
NS = "{http://schemas.openxmlformats.org/spreadsheetml/2006/main}"

# The country names the spreadsheet uses, as ISO 3166 codes. "European Union" is a
# medicine authorised for every member state at once; the app counts it as each one's.
COUNTRIES = {
    "Austria": "at", "Belgium": "be", "Bulgaria": "bg", "Croatia": "hr", "Cyprus": "cy",
    "Czechia": "cz", "Czech Republic": "cz", "Denmark": "dk", "Estonia": "ee", "Finland": "fi",
    "France": "fr", "Germany": "de", "Greece": "gr", "Hungary": "hu", "Iceland": "is",
    "Ireland": "ie", "Italy": "it", "Latvia": "lv", "Liechtenstein": "li", "Lithuania": "lt",
    "Luxembourg": "lu", "Malta": "mt", "Netherlands": "nl", "Norway": "no", "Poland": "pl",
    "Portugal": "pt", "Romania": "ro", "Slovakia": "sk", "Slovenia": "si", "Spain": "es",
    "Sweden": "se", "United Kingdom (Northern Ireland)": "xi", "European Union": "eu",
}


def rows(xlsx):
    """Each row of the first sheet as a list of cell texts, by column."""
    archive = zipfile.ZipFile(xlsx)
    shared = [
        "".join(t.text or "" for t in si.iter(NS + "t"))
        for si in ET.fromstring(archive.read("xl/sharedStrings.xml")).findall(NS + "si")
    ]
    with archive.open("xl/worksheets/sheet1.xml") as sheet:
        for _, element in ET.iterparse(sheet):
            if element.tag != NS + "row":
                continue
            cells = {}
            for cell in element:
                column = re.match(r"[A-Z]+", cell.attrib.get("r", "A")).group(0)
                value = cell.find(NS + "v")
                if value is None or value.text is None:
                    continue
                cells[column] = shared[int(value.text)] if cell.attrib.get("t") == "s" else value.text
            yield [cells.get(column, "") for column in "ABCD"]
            element.clear()


def clean(text):
    """One line, no tabs: the files are tab-separated."""
    return re.sub(r"\s+", " ", text).strip()


def main():
    if len(sys.argv) > 1:
        xlsx = pathlib.Path(sys.argv[1])
    else:
        xlsx = pathlib.Path(tempfile.mkdtemp()) / "article57.xlsx"
        request = urllib.request.Request(URL, headers={"User-Agent": "medicine-catalog-build"})
        xlsx.write_bytes(urllib.request.urlopen(request).read())

    # The countries with a register of their own in the folder: any list there that is not this script's.
    national = {
        path.stem for path in OUT.glob("*.tsv")
        if not path.read_text(encoding="utf-8").startswith("# source: European Medicines Agency")
    }
    stamp, revision, header_seen = "", "", False
    medicines = {}
    unknown = set()
    for row in rows(xlsx):
        first = clean(row[0])
        if not header_seen:
            date = re.search(r"(\d{2})/(\d{2})/(\d{4})", first)
            if date:
                stamp = f"{date.group(3)}-{date.group(2)}-{date.group(1)}"
            if first.startswith("EMA/"):
                revision = first
            header_seen = first.startswith("Product name")
            continue
        name, substance, route, country = (clean(cell) for cell in row)
        if not name:
            continue
        code = COUNTRIES.get(country)
        if code is None:
            unknown.add(country)
            continue
        if code in national:
            continue
        # One line per name and substance; the routes it is given by and the countries it is in are joined.
        routes, countries = medicines.setdefault((name, substance), ([], set()))
        countries.add(code)
        for part in route.split(","):
            part = clean(part)
            if part and part not in routes:
                routes.append(part)

    if not stamp or not medicines:
        sys.exit("The spreadsheet did not have the expected header and rows.")
    if unknown:
        sys.exit(f"Countries with no code yet: {sorted(unknown)}")

    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob("*.tsv"):
        if old.read_text(encoding="utf-8").startswith("# source: European Medicines Agency"):
            old.unlink()
    lines = [
        "# source: European Medicines Agency, Article 57 database",
        "# licence: reuse allowed when EMA is acknowledged as the source",
        f"# data: {stamp}",
        f"# revision: {revision}",
        "# columns: name\tsubstance\troute\tcountries",
    ]
    for (name, substance), (routes, countries) in sorted(medicines.items(), key=lambda item: (item[0][0].casefold(), item[0][1].casefold(), item[0])):
        lines.append("\t".join([name, substance, ", ".join(routes), " ".join(sorted(countries))]))
    (OUT / "ema.tsv").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"{len(medicines)} medicines in {len({code for _, countries in medicines.values() for code in countries})} lists; left to their own registers: {sorted(national)}")


if __name__ == "__main__":
    main()
