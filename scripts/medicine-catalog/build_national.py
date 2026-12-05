#!/usr/bin/env python3
"""Builds the bundled medicine lists of the national registers that allow it.

Run on a developer machine, never in the app (the app has no network):

    python3 scripts/medicine-catalog/build_national.py download <dir>
    python3 scripts/medicine-catalog/build_national.py fr <dir>/fr
    python3 scripts/medicine-catalog/build_national.py fi <dir>/fi
    python3 scripts/medicine-catalog/build_national.py se <dir>/se
    python3 scripts/medicine-catalog/build_national.py ee <dir>/ee
    python3 scripts/medicine-catalog/build_ema.py

`download` fetches what the four builders read into <dir>/fr, <dir>/fi,
<dir>/se and <dir>/ee. Each builder writes app/src/main/assets/medicines/<country>.tsv, which
is committed. Run build_ema.py after them: it leaves out of the EMA list the
countries that have a file of their own here.

A national register adds what the EMA's list lacks: the pharmaceutical form, the
strength, the ATC code and a national code. Only registers whose licence allows
passing copies on are built here. Spain's forbids it and is imported by the user
in the app, from the file they download themselves; see THIRD_PARTY_NOTICES.md for each licence and what it asks for.

  France   Base de données publique des médicaments. Licence Ouverte 1.0.
           https://base-donnees-publique.medicaments.gouv.fr/telechargement
  Finland  Fimea, Lääkevalmisteiden perusrekisteri. CC BY 4.0.
           https://fimea.fi/laakehaut_ja_luettelot/perusrekisteri
  Sweden   Läkemedelsverket, Läkemedelsfakta ("Färdig sökning med alla
           läkemedel"). CC BY 4.0.
           https://www.lakemedelsverket.se/sv/om-webbplatsen/oppna-data
  Estonia  Ravimiamet, Ravimiregister (hum_ravimid.csv). CC BY-SA 3.0, declared
           by Ravimiamet for the register's downloadable files on the national
           open data portal. The file built from it stays under that licence.
           https://andmed.eesti.ee/datasets/ravimiregister

The Estonian site sits behind a bot check that may refuse a scripted download.
When it does, download hum_ravimid.csv in a browser from
https://www.ravimiregister.ee/?pv=PublicDownloads (the Ravimid tab,
"Humaanravimite allalaadimine") into <dir>/ee, and write the day it is of, as
2026-12-05, into <dir>/ee/date.txt or after the folder on the command line.

Every value is kept as the register writes it. What is done to a register is
choosing columns, leaving out products that are no longer authorised, and
writing a product once where the register lists it once per pack or per
importer. Standard library only.
"""
import datetime
import email.utils
import pathlib
import re
import sys
import urllib.request
import zipfile
from xml.etree import ElementTree as ET

OUT = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/assets/medicines"
COLUMNS = "name\tsubstance\troute\tform\tstrength\tatc\tcode\tcountries"

FR_BASE = "https://base-donnees-publique.medicaments.gouv.fr"
FR_FILES = ["CIS_bdpm.txt", "CIS_COMPO_bdpm.txt", "CIS_MITM.txt"]
FI_BASE = "https://fimea.fi/documents/147152901/159465988/"
FI_FILES = ["pakkaus_nolla.txt", "laakeaine.txt", "saate.txt"]
SE_URL = "https://www.lakemedelsverket.se/globalassets/excel/Lakemedelsprodukter.xlsx"
EE_URL = "https://www.ravimiregister.ee/Data/XML/hum_ravimid.csv"


def clean(text):
    """One line, single spaces, no tabs: the files are tab-separated."""
    return re.sub(r"\s+", " ", text or "").strip()


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "medicine-catalog-build"})
    return urllib.request.urlopen(request).read()


def download(target):
    target = pathlib.Path(target)
    for country in ("fr", "fi", "se", "ee"):
        (target / country).mkdir(parents=True, exist_ok=True)
    for name in FR_FILES:
        (target / "fr" / name).write_bytes(fetch(f"{FR_BASE}/download/file/{name}"))
    # The files do not say which day they are of; the page they are offered on does.
    page = fetch(f"{FR_BASE}/telechargement").decode("utf-8", "replace")
    day = re.search(r"Derni[èe]re mise [àa] jour le (\d{2})/(\d{2})/(\d{4})", page)
    if not day:
        sys.exit("The French download page no longer says when the data was last updated.")
    (target / "fr" / "date.txt").write_text(f"{day.group(3)}-{day.group(2)}-{day.group(1)}\n", encoding="utf-8")
    for name in FI_FILES:
        (target / "fi" / name).write_bytes(fetch(FI_BASE + name))
    (target / "se" / "Lakemedelsprodukter.xlsx").write_bytes(fetch(SE_URL))
    try:
        # The file does not say which day it is of; the server says when it last wrote it.
        with urllib.request.urlopen(urllib.request.Request(EE_URL, headers={"User-Agent": "medicine-catalog-build"})) as answer:
            written = email.utils.parsedate_to_datetime(answer.headers["Last-Modified"])
            (target / "ee" / "hum_ravimid.csv").write_bytes(answer.read())
        (target / "ee" / "date.txt").write_text(f"{written.date().isoformat()}\n", encoding="utf-8")
    except (OSError, TypeError, ValueError) as refused:
        print(f"Estonia was not downloaded ({type(refused).__name__}). Download hum_ravimid.csv in a browser; see the top of this script.")
    print(f"Downloaded to {target}")


def write(country, source, licence, date, products):
    """[products] maps a key to (name, substance, route, form, strength, atc, code). One line each, by name."""
    if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", date or ""):
        sys.exit(f"{country}: the day the data is of was not found.")
    if len(products) < 1000:
        sys.exit(f"{country}: only {len(products)} medicines were read. The files are not what this script expects.")
    lines = [f"# source: {source}", f"# licence: {licence}", f"# data: {date}", f"# columns: {COLUMNS}"]
    for fields in sorted(products.values(), key=lambda fields: (fields[0].casefold(), fields)):
        lines.append("\t".join(list(fields) + [country]))
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / f"{country}.tsv").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"{country}: {len(products)} medicines, data of {date}")


def table(path, encoding, separator, header):
    """The rows of a text file as lists of fields. No quoting: a quote in a name is part of the name."""
    with open(path, encoding=encoding, newline="") as source:
        rows = [line.rstrip("\r\n").split(separator) for line in source if line.strip()]
    return rows[1:] if header else rows


def france(folder):
    folder = pathlib.Path(folder)
    date = sys.argv[3] if len(sys.argv) > 3 else (folder / "date.txt").read_text(encoding="utf-8").strip()
    substances = {}
    for row in table(folder / "CIS_COMPO_bdpm.txt", "cp1252", "\t", header=False):
        # A substance is listed as itself (SA) and again as its therapeutic part (FT): one of the two is enough.
        if len(row) >= 7 and row[6].strip() == "SA":
            names = substances.setdefault(row[0], [])
            name = clean(row[3])
            if name and name not in names:
                names.append(name)
    atc = {row[0]: clean(row[1]) for row in table(folder / "CIS_MITM.txt", "cp1252", "\t", header=False) if len(row) >= 2}
    products = {}
    for row in table(folder / "CIS_bdpm.txt", "cp1252", "\t", header=False):
        if len(row) < 5 or clean(row[4]) != "Autorisation active":
            continue
        cis = row[0].strip()
        # "ABACAVIR ARROW 300 mg, comprimé pelliculé sécable": the name with its strength, then the form, which has a column of its own.
        name = clean(row[1].split(",", 1)[0])
        form = clean(row[2])
        if name:
            products.setdefault(
                (name, form),
                (name, ", ".join(substances.get(cis, [])), ", ".join(clean(part) for part in row[3].split(";") if clean(part)), form, "", atc.get(cis, ""), cis),
            )
    write(
        "fr",
        "Base de données publique des médicaments (base-donnees-publique.medicaments.gouv.fr), Licence Ouverte 1.0",
        "Licence Ouverte 1.0, https://base-donnees-publique.medicaments.gouv.fr/docs/telechargement/licence_bdpm.pdf",
        date,
        products,
    )


def finland(folder):
    folder = pathlib.Path(folder)
    run = re.search(r"Ajopvm:\s*(\d{1,2})\.(\d{1,2})\.(\d{4})", (folder / "saate.txt").read_text(encoding="latin-1"))
    date = f"{run.group(3)}-{int(run.group(2)):02d}-{int(run.group(1)):02d}" if run else ""
    substances = {}
    for row in table(folder / "laakeaine.txt", "latin-1", ";", header=True):
        if len(row) >= 3:
            names = substances.setdefault(row[0], [])
            name = clean(row[2])
            if name and name not in names:
                names.append(name)
    products = {}
    # One row per pack. Columns, from 0: 0 pack id, 11 name, 12 strength, 13 form, 20 ATC, 28 the national authorisation number.
    for row in table(folder / "pakkaus_nolla.txt", "latin-1", ";", header=True):
        if len(row) < 34 or row[16] != "1" or row[33] != "5":
            continue
        name, strength, form = clean(row[11]), clean(row[12]), clean(row[13])
        if name:
            products.setdefault((name, strength, form), (name, ", ".join(substances.get(row[0], [])), "", form, strength, clean(row[20]), clean(row[28])))
    write(
        "fi",
        "Fimea, Lääkevalmisteiden perusrekisteri, CC BY 4.0",
        "CC BY 4.0, https://creativecommons.org/licenses/by/4.0/ (https://fimea.fi/tietoa_fimeasta/avoin-data)",
        date,
        products,
    )


def sweden(folder):
    archive = zipfile.ZipFile(pathlib.Path(folder) / "Lakemedelsprodukter.xlsx")
    ns = "{http://schemas.openxmlformats.org/spreadsheetml/2006/main}"
    # The first sheet is named after the day the list was drawn.
    sheet = ET.fromstring(archive.read("xl/workbook.xml")).find(f"{ns}sheets/{ns}sheet")
    date = sheet.attrib.get("name", "") if sheet is not None else ""
    products = {}
    with archive.open("xl/worksheets/sheet1.xml") as rows:
        for _, element in ET.iterparse(rows):
            if element.tag != ns + "row":
                continue
            cells = {}
            for cell in element:
                column = re.match(r"[A-Z]+", cell.attrib.get("r", "A")).group(0)
                value = cell.find(ns + "v")
                cells[column] = value.text or "" if value is not None else ""
            element.clear()
            # A name, B strength, C form, D ATC, F substances (one a line), G status, N human or veterinary, X NPL id.
            if cells.get("N") != "HUM" or cells.get("G") not in ("Godkänd", "Registrerad"):
                continue
            name, strength, form = clean(cells.get("A")), clean(cells.get("B")), clean(cells.get("C"))
            substance = ", ".join(clean(line) for line in cells.get("F", "").splitlines() if clean(line))
            if name:
                products.setdefault((name, strength, form), (name, substance, "", form, strength, clean(cells.get("D")), clean(cells.get("X"))))
    write(
        "se",
        "Läkemedelsverket, Läkemedelsfakta, CC BY 4.0",
        "CC BY 4.0, https://creativecommons.org/licenses/by/4.0/ (https://www.lakemedelsverket.se/sv/om-webbplatsen/oppna-data)",
        date,
        products,
    )


def estonia(folder):
    folder = pathlib.Path(folder)
    date = sys.argv[3] if len(sys.argv) > 3 else (folder / "date.txt").read_text(encoding="utf-8").strip()
    day = datetime.date.fromisoformat(date)
    rows = table(folder / "hum_ravimid.csv", "utf-8-sig", ";", header=False)
    if not rows or rows[0][:2] != ["Nimetus", "ATC kood"]:
        sys.exit("ee: hum_ravimid.csv does not start with the header this script expects.")
    products = {}
    for row in rows[1:]:
        # 0 name, 1 ATC, 2 substances joined by "+", 4 strength, 6 form, 10 end of the authorisation, 13 Ravimikaart id, 15 routes.
        if len(row) < 14 or not clean(row[0]):
            continue
        ended = re.fullmatch(r"(\d{2})\.(\d{2})\.(\d{4})", row[10].strip())
        if ended and datetime.date(int(ended.group(3)), int(ended.group(2)), int(ended.group(1))) < day:
            continue
        name, strength, form = clean(row[0]), clean(row[4]), clean(row[6])
        substance = ", ".join(clean(part) for part in row[2].split("+") if clean(part))
        route = clean(row[15]) if len(row) > 15 else ""
        products.setdefault((name, strength, form), (name, substance, route, form, strength, clean(row[1]), clean(row[13])))
    write(
        "ee",
        "Ravimiamet, Ravimiregister, CC BY-SA 3.0",
        "CC BY-SA 3.0, https://creativecommons.org/licenses/by-sa/3.0/ (https://andmed.eesti.ee/datasets/ravimiregister)",
        date,
        products,
    )


def main():
    builders = {"download": download, "fr": france, "fi": finland, "se": sweden, "ee": estonia}
    if len(sys.argv) < 3 or sys.argv[1] not in builders:
        sys.exit(__doc__)
    builders[sys.argv[1]](sys.argv[2])


if __name__ == "__main__":
    main()
