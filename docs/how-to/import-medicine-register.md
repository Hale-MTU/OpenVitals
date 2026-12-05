# Import A Medicine Register

OpenVitals offers medicine names as you type one in the medication editor. The names come from registers the app carries: the EMA's list for most of Europe, and the national registers of France, Finland and Sweden. See [Medications](../features/medications.md).

Two national registers cannot be carried by the app, because their agencies do not allow copies to be passed on, or allow it only under terms the app does not take on. You can download either one yourself and give the file to OpenVitals. The app has no network access, so the download happens in your browser.

| Country | Agency | File | Where |
| --- | --- | --- | --- |
| Spain | Agencia Española de Medicamentos y Productos Sanitarios (AEMPS) | `prescripcion.zip`, about 16 MB | https://cima.aemps.es/cima/publico/nomenclator.html, the Nomenclátor de prescripción |
| Estonia | Ravimiamet | `hum_ravimid.csv`, about 2.5 MB | https://www.ravimiregister.ee/?pv=PublicDownloads, the Ravimid tab, "Humaanravimite allalaadimine" |

## Steps

1. Download the file on the phone, or copy it to the phone. Do not unzip the Spanish file.
2. Open **Medications**, from the Log grid, the dashboard tile or Settings.
3. Scroll to **Medicine names** and tap **Import a register file**.
4. Pick the file in the system's file picker. OpenVitals asks for no storage permission: it reads the one file you pick.
5. The button reads "Reading the file…" for a few seconds. The Spanish file is about 200 MB once unpacked and is read as a stream; nothing is unpacked to storage.
6. The register then shows in the card with its country and the day its data is of.

The next time you type a name in the medication editor, that register's medicines are offered with their form, strength and ATC code. They come before other countries' when the phone's country is that one, and are found from any phone.

## What Is Kept

OpenVitals keeps a small file of its own with each medicine's name, active substances, form, strength, ATC code and a code of the register, under the app's private storage. The agency's file is not kept, and the file you downloaded is not changed or deleted.

- Spain: authorised medicines only, each once, with the national code of its first pack. The name is as AEMPS writes it. The editor shows "Agencia Española de Medicamentos y Productos Sanitarios www.aemps.gob.es" and the date of the data under the names, as AEMPS asks.
- Estonia: a medicine whose authorisation ended before the day of the import is left out. The file has no date, so the day of the import stands for it.

**Remove** in the card deletes the app's copy. Importing a newer file replaces the older one. A register is as current as the day you downloaded it: download and import again to refresh it.

## If The File Is Refused

"That file is not the Spanish register (prescripcion.zip) or the Estonian one (hum_ravimid.csv), or it could not be read" means the file was not one of those two, or was cut short. Common causes:

- The Spanish zip was unpacked and one of its XML files was picked. Pick the zip.
- The Estonian package list (`pakendid.csv`) or the veterinary list was downloaded in place of the human medicines list.
- The download did not finish.

Nothing of the file's contents is logged or reported.
