# Third Party Notices

## Bundled Bell Sounds

Bundled mindfulness timer bell sounds are included for offline timer playback.

- `bowl_struck.ogg`: `SingingBowl1.ogg` by BambooBeast, Wikimedia Commons, public domain. Source: https://commons.wikimedia.org/wiki/File:SingingBowl1.ogg
- `bowl_rubbed.ogg`: `SingingBowl2.ogg` by BambooBeast, Wikimedia Commons, public domain. Source: https://commons.wikimedia.org/wiki/File:SingingBowl2.ogg
- `bowl_bright.ogg`: `singing bowl strike sound` by inoshirodesign, Freesound, Creative Commons 0. Source: https://freesound.org/people/inoshirodesign/sounds/271370/
- `bowl_temple.ogg`: `temple bowl` by midge-f, Freesound, Creative Commons 0. Source: https://freesound.org/people/midge-f/sounds/810426/
- `bowl_harmony.ogg`: `Stereo Harmony Bells` by newagesoup, Freesound, Creative Commons 0. Source: https://freesound.org/people/newagesoup/sounds/400809/

## Bundled Background Sounds

Bundled mindfulness timer background sounds are included for offline timer playback.

- `ambient_meditation.ogg`: 20-second excerpt from `MindRapMeditation.mp3` by mellowarrior, Freesound, Creative Commons 0. Source: https://freesound.org/people/mellowarrior/sounds/169530/
- `ambient_chimes.ogg`: 20-second excerpt from `wind chimes birds squirrel.wav` by nixonvote, Freesound, Creative Commons 0. Source: https://freesound.org/people/nixonvote/sounds/516561/
- `ambient_dreamscape.ogg`: 1-minute excerpt from `DreamScape` by Bigvegie, Freesound, Creative Commons 0. Source: https://freesound.org/people/Bigvegie/sounds/591378/

## Bundled Medicine Names

The lists the medication editor offers names from, under `app/src/main/assets/medicines`, are built by the scripts in `scripts/medicine-catalog`. The first is the EMA's, built by `build_ema.py`.

- Source: European Medicines Agency, public data from the Article 57 database. https://www.ema.europa.eu/en/human-regulatory-overview/post-authorisation/data-medicines-iso-idmp-standards-post-authorisation/public-data-article-57-database
- Terms: the EMA's legal notice allows reuse, for commercial and non-commercial purposes, provided EMA is always acknowledged as the source. https://www.ema.europa.eu/en/about-us/about-website/legal-notice
- What is kept: each product's name, its active substance, its routes of administration and the countries it is authorised in. The licence holders and their contact details, which the same file lists, are left out.
- The day the data is of is written at the top of the file and shown in the editor, under the names it offers.
- The lists are a convenience for typing a name. OpenVitals changes none of the names and concludes nothing from them, and the EMA does not endorse OpenVitals.
- The EMA's list is `ema.tsv`. It leaves out France, Finland, Sweden and Estonia, whose own registers are bundled beside it and described below.

Four national registers are bundled too, built by `scripts/medicine-catalog/build_national.py`. Each adds the pharmaceutical form, the strength, the ATC code and a national code. Every value is kept as the register writes it. What is done to a register is choosing columns, leaving out products that are no longer authorised, and writing a product once where the register lists it once per pack or per importer. None of the four publishers endorses OpenVitals. The day each file's data is of is written at its top and shown in the editor with the publisher's name, under the names it offers.

**France: Base de données publique des médicaments** (`fr.tsv`)

- Source: base de données publique des médicaments, http://base-donnees-publique.medicaments.gouv.fr, published by the ANSM, the HAS and the UNCAM. Files `CIS_bdpm.txt`, `CIS_COMPO_bdpm.txt`, `CIS_MITM.txt`.
- Licence: Licence Ouverte 1.0 (Etalab). https://base-donnees-publique.medicaments.gouv.fr/docs/telechargement/licence_bdpm.pdf. It allows reproducing, redistributing and including the data in an application, on condition that the source and the date of its last update are stated, that its meaning is not distorted, and that no official status or endorsement is suggested.
- What is kept: for each speciality with an active authorisation, its name as far as the first comma (the register writes the strength into the name), its form, its routes, its active substances, its ATC code where the register gives one, and its CIS code.
- The register is updated every month and may change between updates. The copy in the app is as old as the date it shows. The ANSM, the HAS and the CNAM accept no liability for the use of a copy that is not current.

**Finland: Fimea, Lääkevalmisteiden perusrekisteri** (`fi.tsv`)

- Source: Finnish Medicines Agency Fimea (Lääkealan turvallisuus- ja kehittämiskeskus Fimea), Basic register for medicinal products. https://fimea.fi/laakehaut_ja_luettelot/perusrekisteri. Files `pakkaus_nolla.txt`, `laakeaine.txt`, `saate.txt`.
- Licence: CC BY 4.0. https://creativecommons.org/licenses/by/4.0/. Stated at https://fimea.fi/tietoa_fimeasta/avoin-data, which asks for the licensor's name, the name of the material and the date Fimea released it.
- What is kept: for each human medicine with a granted authorisation, its name, strength, form, active substances, ATC code and national authorisation number. Changes made: the register has one row per pack, and the app's file has one per name, strength and form.
- Fimea is not liable for any loss arising from the use of its open data.

**Sweden: Läkemedelsverket, Läkemedelsfakta** (`se.tsv`)

- Source: Läkemedelsverket (Swedish Medical Products Agency), the list of all medicines in Sök läkemedelsfakta (`Lakemedelsprodukter.xlsx`). https://www.lakemedelsverket.se/sv/om-webbplatsen/oppna-data
- Licence: CC BY 4.0. https://creativecommons.org/licenses/by/4.0/. Declared for this dataset in Läkemedelsverket's data catalogue, https://www.dataportal.se/datasets/140_5467.
- What is kept: for each human medicine that is approved or registered, its name, strength, form, active substances, ATC code and NPL id. Changes made: deregistered and veterinary products are left out, and a medicine listed once per parallel importer is written once.

**Estonia: Ravimiamet, Ravimiregister** (`ee.tsv`)

- Source: Ravimiamet (State Agency of Medicines of Estonia), Ravimiregister (Register of Medicinal Products), the human medicines file `hum_ravimid.csv`. https://www.ravimiregister.ee/?pv=PublicDownloads
- Licence: CC BY-SA 3.0. https://creativecommons.org/licenses/by-sa/3.0/. Declared by Ravimiamet on the national open data portal, https://andmed.eesti.ee/datasets/ravimiregister, for the register's downloadable files. The register's own site states no licence.
- `ee.tsv` is an adaptation of that file and is itself under CC BY-SA 3.0, not under the licence of the app's code. Whoever passes it on, changed or not, keeps this credit and that licence. The app only reads the file beside its own code; nothing of it is compiled into the app.
- What is kept: for each human medicine whose authorisation has not ended, its name, strength, form, active substances, routes, ATC code and the register's id of the medicine. Changes made: the other columns are left out, substances the register joins with "+" are separated by commas, a medicine listed more than once under one name, strength and form is written once, and a medicine whose authorisation ended before the day of the data is left out.
- The file carries no date. The day shown is the day the register's server last wrote the file that was downloaded.

One register is not bundled. Spain's (AEMPS, Nomenclátor de prescripción) allows private copies only "siempre que los elementos reproducidos no sean cedidos posteriormente a terceros", so the app cannot carry it; a user imports the file they downloaded themselves.
